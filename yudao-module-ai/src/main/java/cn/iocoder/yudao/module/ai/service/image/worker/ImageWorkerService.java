package cn.iocoder.yudao.module.ai.service.image.worker;

import cn.hutool.crypto.digest.DigestUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.*;
import cn.iocoder.yudao.module.ai.dal.mysql.image.*;
import cn.iocoder.yudao.module.ai.service.billing.AiBillingService;
import cn.iocoder.yudao.module.infra.api.file.FileApi;
import cn.iocoder.yudao.module.ai.dal.mysql.video.AiVideoMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.LocalDateTime;
import java.security.SecureRandom;
import java.util.*;
import java.util.function.Function;
import java.io.ByteArrayInputStream;
import javax.imageio.ImageIO;

@Service
@RequiredArgsConstructor
public class ImageWorkerService {
    private final ImageWorkerMapper workerMapper;
    private final AiImageGenerationTaskMapper tasks;
    private final AiImageGenerationItemMapper items;
    private final AiImageGenerationAssetMapper assets;
    private final AiImageMapper images;
    private final AiVideoMapper videos;
    private final AiBillingService billing;
    private final FileApi files;
    private final ImageWorkerGate gate;
    private final ImageWorkerProperties properties;
    private final TransactionTemplate transaction;

    public record Event(long itemId, int attemptNo, String leaseToken) {
        @Override public String toString() { return "租约子项=" + itemId; }
    }
    public record Claim(long itemId, int attemptNo, String leaseToken, String route, String request, String inputImages, String taskType) {
        @Override public String toString() { return "领取子项=" + itemId; }
    }
    public record Completion(Event event, List<String> hashes) { }
    public record ConnectionResolve(Event event, ImageWorkerConnections.Snapshot snapshot) {
        @Override public String toString() { return "任务连接解析[租约已隐藏]"; }
    }

    public Claim claim(String worker, Set<String> references) {
        return claim(worker, references, null);
    }

    public Claim claim(String worker, Set<String> references, ImageWorkerGate.Metadata metadata) {
        gate.ready(worker, references, metadata);
        boolean database = gate.databaseMode();
        List<AiImageGenerationItemDO> candidates;
        if (gate.databaseAuthorization()) {
            if (!database && (references == null || references.isEmpty())) return null;
            candidates = workerMapper.authorizedCandidates(worker, database, references == null ? Set.of() : references);
        } else {
        ImageWorkerProperties.Identity identity = properties.getIdentities().get(worker);
        Set<Long> tenants = new HashSet<>(identity.getTenants());
        tenants.retainAll(properties.getTenants());
        if (tenants.isEmpty() || identity.getModels().isEmpty() || (!database && references.isEmpty())) return null;
        if (database && identity.getModels().stream().noneMatch(model -> tenants.stream()
            .anyMatch(tenant -> gate.supportsDatabase(worker, tenant, model)))) return null;
        candidates = database
            ? workerMapper.databaseCandidates(tenants, identity.getModels())
            : workerMapper.candidates(tenants, identity.getModels(), references);
        }
        for (AiImageGenerationItemDO candidate : candidates) {
            Claim result = TenantUtils.execute(candidate.getTenantId(), () -> transaction.execute(status -> {
                AiImageGenerationTaskDO task = workerMapper.lockTask(candidate.getTaskId());
                if (task == null || !gate.supportsSnapshot(worker, candidate.getTenantId(), task.getModelId(), task.getRouteSnapshot())) return null;
                if (database && (!"WORKER".equals(task.getExecutorType())
                    || !Objects.equals(candidate.getTenantId(), task.getTenantId()))) return null;
                AiImageGenerationItemDO current = workerMapper.lockItem(candidate.getId());
                if (current == null || !Objects.equals(current.getTaskId(), task.getId())
                    || !Objects.equals(current.getTenantId(), candidate.getTenantId())) return null;
                expire(current);
                if (!"WAITING".equals(current.getExecutionStatus())) return null;
                byte[] random = new byte[32];
                new SecureRandom().nextBytes(random);
                String token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
                if (workerMapper.claim(current.getId(), current.getVersion(), worker, DigestUtil.sha256Hex(token), leaseSeconds()) != 1) return null;
                return new Claim(current.getId(), current.getAttemptNo() + 1, token,
                    task.getRouteSnapshot(), task.getRequestSnapshot(), current.getInputImages(), task.getTaskType());
            }));
            if (result != null) return result;
        }
        return null;
    }

    private int leaseSeconds() { return Math.max(30, Math.min(600, properties.getLeaseSeconds())); }

    /** 客户端只提供子项身份；租户、订单始终从受信数据库读取。 */
    private <T> T event(String worker, Event event, boolean completedRetry,
                        Function<AiImageGenerationItemDO, T> action) {
        if (event == null || event.leaseToken() == null) throw new IllegalArgumentException("缺少租约");
        AiImageGenerationItemDO located = workerMapper.locate(event.itemId());
        if (located == null) throw new IllegalArgumentException("任务不存在");
        return TenantUtils.execute(located.getTenantId(), () -> transaction.execute(status -> {
            AiImageGenerationTaskDO task = workerMapper.lockTask(located.getTaskId());
            AiImageGenerationItemDO item = workerMapper.lockItem(event.itemId());
            if (task == null || item == null || !Objects.equals(item.getTaskId(), task.getId())
                    || !Objects.equals(item.getTenantId(), located.getTenantId())
                    || gate.databaseMode() && (!"WORKER".equals(task.getExecutorType())
                    || !Objects.equals(item.getTenantId(), task.getTenantId())))
                throw new IllegalArgumentException("租约任务关系无效");
            boolean same = Objects.equals(worker, item.getWorkerId()) && event.attemptNo() == item.getAttemptNo()
                    && Objects.equals(DigestUtil.sha256Hex(event.leaseToken()), item.getTokenHash());
                if (!same || !gate.granted(worker, item.getTenantId(), task.getModelId()))
                throw new IllegalArgumentException("租约身份不匹配");
            if (!(completedRetry && Set.of("SUCCEEDED", "FAILED", "UNKNOWN").contains(item.getExecutionStatus()))
                    && (item.getLeaseUntil() == null || !item.getLeaseUntil().isAfter(workerMapper.databaseNow())
                    || !Set.of("CLAIMED", "CALLING").contains(item.getExecutionStatus())))
                throw new IllegalArgumentException("租约已失效，请核查而非重新生成");
            return action.apply(item);
        }));
    }

    public void started(String worker, Event event) {
        event(worker, event, false, item -> {
            if ("CLAIMED".equals(item.getExecutionStatus())) {
                AiImageGenerationTaskDO task = workerMapper.lockTask(item.getTaskId());
                if (gate.databaseMode()) gate.resolveConnection(worker, item.getTenantId(), task.getModelId(),
                        JsonUtils.parseObject(task.getRouteSnapshot(), ImageWorkerConnections.Snapshot.class));
                item.setExecutionStatus("CALLING").setCallingTime(workerMapper.databaseNow());
                items.updateById(item);
            }
            return null;
        });
    }

    public ImageWorkerConnections.Resolved resolveConnection(String worker, ConnectionResolve request) {
        if (request == null || request.snapshot() == null) throw new IllegalArgumentException("缺少连接快照");
        return event(worker, request.event(), false, item -> {
            AiImageGenerationTaskDO task = workerMapper.lockTask(item.getTaskId());
            ImageWorkerConnections.Snapshot saved = JsonUtils.parseObject(task.getRouteSnapshot(), ImageWorkerConnections.Snapshot.class);
            if (!"CLAIMED".equals(item.getExecutionStatus()) || !"WORKER".equals(task.getExecutorType())
                    || !Objects.equals(item.getTenantId(), task.getTenantId()) || !request.snapshot().equals(saved))
                throw new IllegalArgumentException("连接解析状态或任务快照不匹配");
            return gate.resolveConnection(worker, item.getTenantId(), task.getModelId(), saved);
        });
    }

    public void heartbeat(String worker, Event event) {
        event(worker, event, false, item -> {
            LocalDateTime now = workerMapper.databaseNow();
            item.setHeartbeatTime(now).setLeaseUntil(now.plusSeconds(leaseSeconds()));
            items.updateById(item);
            return null;
        });
    }

    public String upload(String worker, Event event, int number, byte[] bytes, String mime) {
        if (number < 0 || number >= 16 || bytes.length == 0 || bytes.length > properties.getMaxAssetBytes())
            throw new IllegalArgumentException("资产序号或大小无效");
        return event(worker, event, false, item -> {
            AiImageGenerationTaskDO task = tasks.selectById(item.getTaskId());
            if ("VIDEO".equals(task.getTaskType())) validateVideo(bytes, mime); else validateImage(bytes, mime);
            String hash = DigestUtil.sha256Hex(bytes);
            if (!"CALLING".equals(item.getExecutionStatus())) throw new IllegalArgumentException("尚未开始调用");
            AiImageGenerationAssetDO existing = assets.selectOne(new LambdaQueryWrapper<AiImageGenerationAssetDO>()
                    .eq(AiImageGenerationAssetDO::getItemId, item.getId()).eq(AiImageGenerationAssetDO::getImageNo, number));
            if (existing != null) {
                if (!hash.equals(existing.getContentHash())) throw new IllegalArgumentException("同序号资产内容冲突");
                return hash;
            }
            // 对象存储不参与数据库事务；崩溃或回滚可能留下孤立文件，不宣称原子上传。
            // 统一按日期归档，独立文件名避免不同资产共用对象时相互影响删除。
            String fileName = hash + "_" + UUID.randomUUID().toString().replace("-", "");
            var file = files.createFileWithInfo(bytes, fileName, "ai-worker", mime);
                AiImageGenerationAssetDO asset = new AiImageGenerationAssetDO().setTaskId(item.getTaskId()).setItemId(item.getId())
                    .setAssetType("VIDEO".equals(task.getTaskType()) ? "VIDEO" : "IMAGE")
                    .setImageNo(number).setFileId(file.getId()).setUrl(file.getUrl()).setContentHash(hash).setSizeBytes((long) bytes.length).setMimeType(mime);
            asset.setTenantId(item.getTenantId());
            assets.insert(asset);
            return hash;
        });
    }

    public static void validateImage(byte[] bytes, String mime) {
        String actual = bytes.length >= 8 && bytes[0] == (byte) 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4e && bytes[3] == 0x47
                ? "image/png" : bytes.length >= 3 && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8 && bytes[2] == (byte) 0xff
                ? "image/jpeg" : "";
        if (!actual.equals(mime) || actual.isEmpty()) throw new IllegalArgumentException("仅允许真实 PNG/JPEG 图片");
        try (var stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new IllegalArgumentException("图片内容无效");
            var reader = readers.next();
            try {
                reader.setInput(stream);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > 40000000L) throw new IllegalArgumentException("图片像素过大");
            } finally { reader.dispose(); }
        } catch (java.io.IOException error) { throw new IllegalArgumentException("图片内容无效"); }
    }

    public static void validateVideo(byte[] bytes, String mime) {
        boolean mp4 = bytes.length >= 12 && bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p';
        if (!mp4 || !"video/mp4".equalsIgnoreCase(mime)) throw new IllegalArgumentException("仅允许真实 MP4 视频");
    }

    public void complete(String worker, Completion completion) {
        if (completion.hashes() == null || completion.hashes().isEmpty() || completion.hashes().size() > 16)
            throw new IllegalArgumentException("必须提供完整资产清单");
        String digest = DigestUtil.sha256Hex(JsonUtils.toJsonString(completion.hashes()));
        event(worker, completion.event(), true, item -> {
            if ("SUCCEEDED".equals(item.getExecutionStatus())) {
                if (!digest.equals(item.getCompletionHash())) throw new IllegalArgumentException("完成凭证冲突");
                return null;
            }
            if (!"CALLING".equals(item.getExecutionStatus())) throw new IllegalArgumentException("尚未开始调用");
            List<String> hashes = itemAssets(item.getId()).stream().map(AiImageGenerationAssetDO::getContentHash).toList();
            if (!hashes.equals(completion.hashes())) throw new IllegalArgumentException("完整资产清单不匹配");
            AiImageGenerationTaskDO task = tasks.selectById(item.getTaskId());
            billing.settleItem(task.getBillingOrderId(), item.getItemNo());
            item.setExecutionStatus("SUCCEEDED").setBillingStatus("SETTLED").setCompletionHash(digest);
            items.updateById(item);
            aggregate(task);
            return null;
        });
    }

    /** CALLING 后的任何错误都保守 UNKNOWN，客户端不能以自报明确失败骗取释放。 */
    public void fail(String worker, Event event) {
        event(worker, event, true, item -> {
            if (Set.of("UNKNOWN", "FAILED", "SUCCEEDED").contains(item.getExecutionStatus())) return null;
            AiImageGenerationTaskDO task = tasks.selectById(item.getTaskId());
            if ("CLAIMED".equals(item.getExecutionStatus())) {
                billing.releaseItem(task.getBillingOrderId(), item.getItemNo());
                item.setExecutionStatus("FAILED").setBillingStatus("RELEASED").setErrorCode("BEFORE_CALL");
            } else item.setExecutionStatus("UNKNOWN").setErrorCode("CALL_RESULT_UNCERTAIN");
            items.updateById(item);
            aggregate(task);
            return null;
        });
    }

    private List<AiImageGenerationAssetDO> itemAssets(long item) {
        return assets.selectList(new LambdaQueryWrapper<AiImageGenerationAssetDO>()
                .eq(AiImageGenerationAssetDO::getItemId, item).orderByAsc(AiImageGenerationAssetDO::getImageNo));
    }

    private void aggregate(AiImageGenerationTaskDO task) {
        List<AiImageGenerationItemDO> all = items.selectList(new LambdaQueryWrapper<AiImageGenerationItemDO>()
                .eq(AiImageGenerationItemDO::getTaskId, task.getId()).orderByAsc(AiImageGenerationItemDO::getItemNo));
        List<String> urls = all.stream().filter(i -> "SUCCEEDED".equals(i.getExecutionStatus()))
                .flatMap(i -> itemAssets(i.getId()).stream()).map(AiImageGenerationAssetDO::getUrl).toList();
        boolean unknown = all.stream().anyMatch(i -> "UNKNOWN".equals(i.getExecutionStatus()));
        boolean done = all.stream().allMatch(i -> Set.of("SUCCEEDED", "FAILED").contains(i.getExecutionStatus()));
        task.setStatus(unknown ? "REQUIRES_REVIEW" : done ? "FINISHED" : "RUNNING");
        tasks.updateById(task);
        if ("VIDEO".equals(task.getTaskType())) {
            videos.updateById(new cn.iocoder.yudao.module.ai.dal.dataobject.video.AiVideoDO().setId(task.getVideoId())
                .setStatus(done ? urls.isEmpty() ? "FAILED" : "SUCCEEDED" : "RUNNING")
                .setVideoUrl(urls.isEmpty() ? null : urls.get(0))
                .setErrorMessage(unknown ? "存在结果未知子项，请人工核查" : "")
                .setFinishTime(done ? LocalDateTime.now() : null));
            return;
        }
        AiImageDO image = new AiImageDO().setId(task.getImageId()).setPicUrls(urls)
                .setStatus(done ? urls.isEmpty() ? 30 : 20 : 10)
                .setErrorMessage(unknown ? "存在结果未知子项，请管理员核查；禁止重新生成" :
                        all.stream().anyMatch(i -> "FAILED".equals(i.getExecutionStatus())) ? "存在失败子项" : "");
        if (!urls.isEmpty()) image.setPicUrl(urls.get(0));
        if (done) image.setFinishTime(LocalDateTime.now());
        images.updateById(image);
    }

    private void expire(AiImageGenerationItemDO item) {
        if (item.getLeaseUntil() == null || item.getLeaseUntil().isAfter(workerMapper.databaseNow())) return;
        if ("CALLING".equals(item.getExecutionStatus())) {
            item.setExecutionStatus("UNKNOWN").setErrorCode("LEASE_EXPIRED_CALLING");
        } else if ("CLAIMED".equals(item.getExecutionStatus())) {
            item.setExecutionStatus("WAITING").setTokenHash("").setWorkerId("");
        } else return;
        items.updateById(item);
        aggregate(tasks.selectById(item.getTaskId()));
    }

    @Scheduled(fixedDelayString = "${yudao.ai.image-worker.scan-delay-ms:15000}")
    public void scan() {
        if (!properties.isEnabled()) return;
        for (AiImageGenerationItemDO item : workerMapper.expired()) {
            if ("WAITING".equals(item.getExecutionStatus())) continue;
            TenantUtils.execute(item.getTenantId(), () -> transaction.executeWithoutResult(status -> {
                workerMapper.lockTask(item.getTaskId());
                expire(workerMapper.lockItem(item.getId()));
            }));
        }
    }

    /**
     * UNKNOWN 长时间无人核查时自动处理：
     * 已有上传结果按成功结算，没有结果按失败释放点数，避免预占点数一直挂着。
     * 阈值可配置，0 表示关闭；人工先处理则这里会因状态已变更而跳过。
     */
    @Scheduled(fixedDelayString = "${yudao.ai.image-worker.unknown-resolve-delay-ms:60000}")
    public void autoResolveUnknown() {
        if (!properties.isEnabled()) return;
        int minutes = properties.getUnknownAutoResolveMinutes();
        if (minutes <= 0) return;
        for (AiImageGenerationItemDO candidate : workerMapper.unknownBefore(minutes)) {
            TenantUtils.execute(candidate.getTenantId(), () -> transaction.executeWithoutResult(status -> {
                AiImageGenerationTaskDO task = workerMapper.lockTask(candidate.getTaskId());
                AiImageGenerationItemDO item = workerMapper.lockItem(candidate.getId());
                if (item == null || !"UNKNOWN".equals(item.getExecutionStatus())) return;
                boolean hasAssets = !itemAssets(item.getId()).isEmpty();
                if (hasAssets) {
                    billing.settleItem(task.getBillingOrderId(), item.getItemNo());
                    item.setExecutionStatus("SUCCEEDED").setBillingStatus("SETTLED");
                } else {
                    billing.releaseItem(task.getBillingOrderId(), item.getItemNo());
                    item.setExecutionStatus("FAILED").setBillingStatus("RELEASED");
                }
                item.setReviewNote("自动核查：超过 " + minutes + " 分钟未确认，"
                        + (hasAssets ? "已有上传结果按成功结算" : "无上传结果按失败释放"));
                items.updateById(item);
                aggregate(task);
            }));
        }
    }

    /** 当前管理员租户内核查，不提供跨租户/自动重生成。审计证据与操作人持久化。 */
    public void resolve(long id, boolean acceptAssets, String note, Long operator) {
        if (note == null || note.isBlank() || note.length() > 800) throw new IllegalArgumentException("必须填写核查依据，最长800字");
        transaction.executeWithoutResult(status -> {
            AiImageGenerationItemDO initial = items.selectById(id);
            if (initial == null) throw new IllegalArgumentException("任务不存在");
            AiImageGenerationTaskDO task = workerMapper.lockTask(initial.getTaskId());
            AiImageGenerationItemDO item = workerMapper.lockItem(id);
            if (!"UNKNOWN".equals(item.getExecutionStatus())) throw new IllegalArgumentException("只允许核查 UNKNOWN");
            if (acceptAssets) {
                if (itemAssets(id).isEmpty()) throw new IllegalArgumentException("无已上传结果，不能确认成功");
                billing.settleItem(task.getBillingOrderId(), item.getItemNo());
                item.setExecutionStatus("SUCCEEDED").setBillingStatus("SETTLED");
            } else {
                billing.releaseItem(task.getBillingOrderId(), item.getItemNo());
                item.setExecutionStatus("FAILED").setBillingStatus("RELEASED");
            }
            item.setReviewNote("操作人=" + operator + ";依据=" + note);
            items.updateById(item);
            aggregate(task);
        });
    }
}