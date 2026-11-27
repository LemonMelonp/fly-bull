package cn.iocoder.yudao.imageworker;

import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class WorkerLoop {
    private static final Logger LOG = LoggerFactory.getLogger(WorkerLoop.class);
    private final WorkerProperties properties;
    private final PlatformClient platform;
    private final ProviderRegistry providers;
    private final ReportRetry reports;
    private final ResultSpool spool;
    private final ScheduledExecutorService heartbeats = Executors.newScheduledThreadPool(2, r -> {
        Thread thread = new Thread(r, "image-worker-heartbeat"); thread.setDaemon(true); return thread;
    });
    private final ThreadPoolExecutor imageExecutor;
    private final ThreadPoolExecutor videoExecutor;
    private final Semaphore taskSlots;
    private final java.util.concurrent.atomic.AtomicInteger executing = new java.util.concurrent.atomic.AtomicInteger();
    private final String instanceId = UUID.randomUUID().toString();
    private volatile PlatformClient.ErrorCode errorCode = PlatformClient.ErrorCode.NONE;
    PlatformClient.Metadata metadata() {
        return new PlatformClient.Metadata("1", instanceId,
            properties.getImageConcurrency() + properties.getVideoConcurrency(), executing.get(), providers.providers(),
                providers.protocols(), providers.schemaVersions(), providers.endpointReferences(properties), errorCode);
    }
    private volatile boolean stopping;
    public WorkerLoop(WorkerProperties properties, PlatformClient platform, ProviderRegistry providers) {
        this.properties = properties; this.platform = platform; this.providers = providers;
        this.reports = new ReportRetry(properties.getReportAttempts(), Thread::sleep);
        this.spool = new ResultSpool(properties);
        this.imageExecutor = new ThreadPoolExecutor(properties.getImageConcurrency(), properties.getImageConcurrency(),
            0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(properties.getImageConcurrency()),
            namedFactory("image-worker-image"), new ThreadPoolExecutor.AbortPolicy());
        this.videoExecutor = new ThreadPoolExecutor(properties.getVideoConcurrency(), properties.getVideoConcurrency(),
            0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(properties.getImageConcurrency() + properties.getVideoConcurrency()),
            namedFactory("image-worker-video"), new ThreadPoolExecutor.AbortPolicy());
        this.taskSlots = new Semaphore(properties.getImageConcurrency() + properties.getVideoConcurrency());
    }
    private static ThreadFactory namedFactory(String prefix) {
        return runnable -> {
            Thread thread = new Thread(runnable, prefix);
            thread.setDaemon(true);
            return thread;
        };
    }
    @PostConstruct public void validate() throws java.io.IOException {
        properties.validate();
        if (properties.isEnabled()) {
            spool.open();
            heartbeats.scheduleWithFixedDelay(this::refreshReady, 0, 15, TimeUnit.SECONDS);
        }
    }
    // 与领取和租约心跳独立；忙时只续期能力，不领取第二项。
    void refreshReady() {
        if (stopping || !properties.isEnabled()) return;
        try { platform.post("ready", new PlatformClient.Capabilities(providers.availableReferences(), metadata())); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        catch (Exception error) { logPlatformFailure("能力续期失败", error); }
    }
    @PreDestroy public void close() {
        stopping = true;
        heartbeats.shutdownNow();
        imageExecutor.shutdownNow();
        videoExecutor.shutdownNow();
        spool.close();
    }

    @Scheduled(fixedDelayString = "${worker.poll-ms:5000}")
    public void poll() {
        if (!properties.isEnabled() || stopping) return;
        try {
            // 未确认结果优先处理；任一失败都会停止本轮领取，绝不重调模型。
            for (ResultSpool.Entry entry : spool.entries()) recover(entry);
            if (properties.isEnabled()) spool.checkCapacity();
            while (!stopping && taskSlots.tryAcquire()) {
                boolean slotAcquired = true;
                try {
                    PlatformClient.Claim claim = platform.claim(providers.availableReferences(), metadata());
                    if (claim == null) {
                        taskSlots.release();
                        break;
                    }
                    submit(claim);
                    slotAcquired = false;
                } catch (Exception error) {
                    if (slotAcquired) taskSlots.release();
                    throw error;
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception error) {
            errorCode = PlatformClient.ErrorCode.OTHER;
            if (error instanceof PlatformClient.PlatformHttpException http) {
                LOG.warn("领取失败，平台 HTTP 状态={}", http.status());
            } else if (error instanceof PlatformClient.PlatformBusinessException business) {
                LOG.warn("领取失败，平台业务码={}", business.code());
            } else {
                logPlatformFailure("领取失败", error);
            }
        }
    }

    private void submit(PlatformClient.Claim claim) {
        ThreadPoolExecutor executor = "VIDEO".equalsIgnoreCase(claim.taskType()) ? videoExecutor : imageExecutor;
        executing.incrementAndGet();
        try {
            executor.submit(() -> {
                try { execute(claim); }
                finally { executing.decrementAndGet(); taskSlots.release(); }
            });
            LOG.info("子项 {} 已提交到{}线程池", claim.itemId(),
                    executor == videoExecutor ? "视频" : "图片");
        } catch (RejectedExecutionException rejected) {
            executing.decrementAndGet();
            taskSlots.release();
            LOG.warn("子项 {} 无法提交到线程池，等待平台租约处理", claim.itemId());
        }
    }

    private static void logPlatformFailure(String action, Exception error) {
        LOG.warn("{}，异常类型={}，摘要={}", action, error.getClass().getSimpleName(), safeSummary(error));
    }

    public void execute(PlatformClient.Claim claim) {
        boolean startedAttempted = false;
        boolean generated = false;
        var event = claim.event();
        AtomicBoolean leaseLost = new AtomicBoolean();
        ScheduledFuture<?> heartbeat = null;
        try {
            if (properties.isEnabled()) spool.checkCapacity();
            heartbeat = heartbeats.scheduleWithFixedDelay(() -> {
                try { platform.post("heartbeat", event); }
                catch (InterruptedException interrupted) { leaseLost.set(true); Thread.currentThread().interrupt(); }
                catch (Exception error) { leaseLost.set(true); LOG.warn("子项 {} 心跳失联，将禁止新的模型调用", claim.itemId()); }
            }, 5, 10, TimeUnit.SECONDS);
            ReportRetry.checkInterrupted();
            ProviderAdapter.PreparedGeneration prepared = providers.prepare(claim);
            if (leaseLost.get()) throw new IllegalStateException("准备阶段租约失联");
            // started 响应丢失可以重报；没有确认绝不调用。此后任何异常保守 UNKNOWN。
            startedAttempted = true;
            reports.run(() -> platform.post("started", event));
            if (leaseLost.get()) throw new IllegalStateException("开始前租约失联");
            ReportRetry.checkInterrupted();
            List<GeneratedAsset> pictures = prepared.generate(() -> {
                if (stopping || leaseLost.get()) throw new IllegalStateException("停止或租约失联，禁止新的模型调用");
            });
            generated = true;
            if (properties.isEnabled()) {
                ResultSpool.Entry saved = spool.save(event, pictures);
                deliver(saved);
            } else {
                List<String> hashes = new ArrayList<>();
                for (int index = 0; index < pictures.size(); index++) {
                    final int number = index;
                    hashes.add(reports.run(() -> platform.upload(event, number, pictures.get(number))));
                }
                reports.run(() -> platform.post("complete", Map.of("event", event, "hashes", hashes)));
            }
            errorCode = PlatformClient.ErrorCode.NONE;
            LOG.info("子项 {} 已确认完成，资产数={}", claim.itemId(), pictures.size());
        } catch (InterruptedException interrupted) {
            errorCode = startedAttempted ? PlatformClient.ErrorCode.CALL_RESULT_UNCERTAIN : PlatformClient.ErrorCode.BEFORE_CALL;
            Thread.currentThread().interrupt();
            LOG.warn("子项 {} 已中断，等待平台租约扫描；禁止重生成", claim.itemId());
        } catch (Exception error) {
            errorCode = startedAttempted ? PlatformClient.ErrorCode.CALL_RESULT_UNCERTAIN : PlatformClient.ErrorCode.BEFORE_CALL;
            LOG.warn("子项 {} 未确认完成，进入平台核查路径，异常类型={}，根因类型={}，根因摘要={}",
                    claim.itemId(), error.getClass().getSimpleName(), rootCause(error).getClass().getSimpleName(),
                    safeSummary(rootCause(error)));
            // 已生成的图片保留并重报；不能主动 fail 把可续传租约变成 UNKNOWN。
            if (generated) return;
            try { reports.run(() -> platform.post("fail", event)); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            catch (Exception ignored) { LOG.warn("子项 {} 回报失败，等待平台租约扫描；禁止重生成", claim.itemId()); }
        } finally {
            if (heartbeat != null) heartbeat.cancel(false);
        }
    }

    /** 仅输出异常类型和截断后的通用摘要，禁止输出 URL、响应正文、请求体或密钥。 */
    private static Throwable rootCause(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) current = current.getCause();
        return current;
    }

    private static String safeSummary(Throwable error) {
        String message = error.getMessage();
        if (message == null || message.isBlank()) return "无摘要";
        String sanitized = message.replaceAll("https?://\\S+", "<地址>")
                .replaceAll("(?i)(api[-_ ]?key|token|authorization)\\s*[=:]\\s*\\S+", "$1=<已隐藏>")
            .replaceAll("[\\r\\n\\t]+", " ");
        return sanitized.substring(0, Math.min(sanitized.length(), 160));
    }

    private void deliver(ResultSpool.Entry entry) throws Exception {
        List<String> hashes = new ArrayList<>();
        for (int index = 0; index < entry.pictures().size(); index++) {
            final int number = index;
            hashes.add(reports.run(() -> platform.upload(entry.event(), number, entry.pictures().get(number))));
        }
        reports.run(() -> {
            var confirmed = platform.post("complete", Map.of("event", entry.event(), "hashes", hashes));
            if (confirmed == null || !confirmed.isBoolean() || !confirmed.booleanValue())
                throw new java.io.IOException("平台未确认完成");
            return confirmed;
        });
        spool.remove(entry);
    }

    private boolean confirmExisting(ResultSpool.Entry entry) throws Exception {
        List<String> hashes = new ArrayList<>();
        for (GeneratedAsset picture : entry.pictures()) {
            hashes.add(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(picture.bytes())));
        }
        var confirmed = platform.post("complete", Map.of("event", entry.event(), "hashes", hashes));
        return confirmed != null && confirmed.isBoolean() && confirmed.booleanValue();
    }

    private void recover(ResultSpool.Entry entry) throws Exception {
        executing.incrementAndGet();
        ScheduledFuture<?> heartbeat = null;
        try {
            // complete 已提交但响应丢失时，平台不再允许 upload；先用原字节摘要确认。
            boolean confirmed = false;
            try { confirmed = confirmExisting(entry); }
            catch (InterruptedException interrupted) { throw interrupted; }
            catch (Exception ignored) { /* 可能尚未上传；继续按原 attempt 补传，由平台复验。 */ }
            if (confirmed) {
                spool.remove(entry);
                errorCode = PlatformClient.ErrorCode.NONE;
                return;
            }
            heartbeat = heartbeats.scheduleWithFixedDelay(() -> {
                try { platform.post("heartbeat", entry.event()); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                catch (Exception ignored) { /* 最终由上传/完成接口验证租约，不绕过过期限制。 */ }
            }, 0, 10, TimeUnit.SECONDS);
            deliver(entry);
            errorCode = PlatformClient.ErrorCode.NONE;
            LOG.info("子项 {} 临时结果已确认完成并清理", entry.event().itemId());
        } finally {
            if (heartbeat != null) heartbeat.cancel(false);
            executing.decrementAndGet();
        }
    }
}