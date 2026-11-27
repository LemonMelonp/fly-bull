package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.hutool.crypto.digest.DigestUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageDownloadStatusRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageDownloadService.DownloadPlan;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.TaskService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedOutputStream;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.NODE_PAGE_DOWNLOAD_INVALID;

/** 单机下载缓存：磁盘只保存完整 ZIP，权限始终由实时清单校验，不依赖下载任务表。 */
@Service
@Slf4j
public class ClothingNodePageDownloadPackageServiceImpl implements ClothingNodePageDownloadPackageService {
    @Resource private ClothingNodePageDownloadService downloadService;
    @Resource private ClothingTaskMapper packageBusinessMapper;
    @Resource private HistoryService historyService;
    @Resource private RepositoryService repositoryService;
    @Resource private TaskService flowableTaskService;

    @Value("${clothing.download-package.directory:${java.io.tmpdir}}")
    private String directory;
    @Value("${clothing.download-package.ttl:P30D}")
    private Duration ttl;
    @Value("${clothing.download-package.fallback-concurrency:2}")
    private int fallbackConcurrency;

    // 只在元数据和文件打开/发布/清理期间持锁；图片读取及响应传输不占用此锁。
    private final Object guard = new Object();
    private final Map<String, Entry> entries = new HashMap<>();
    private final ThreadPoolExecutor packageExecutor = pool(2, 32, "clothing-zip");
    private final ThreadPoolExecutor prebuildExecutor = pool(1, 32, "clothing-zip-prebuild");
    private final ScheduledExecutorService cleaner = Executors.newSingleThreadScheduledExecutor(
            factory("clothing-zip-cleanup"));
    private Semaphore fallbackSlots;
    private Path cacheDirectory;
    private FileChannel ownershipChannel;
    private FileLock ownershipLock;
    private boolean diskEnabled;
    private volatile boolean stopping;

    private static final class Entry {
        private String status = "PENDING";
        private String failure;
        private long touched = System.currentTimeMillis();
        private int readers;
        private boolean fallback;
        private boolean active() {
            return readers > 0 || fallback || "PENDING".equals(status) || "RUNNING".equals(status);
        }
    }

    private static ThreadFactory factory(String name) {
        return runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        };
    }

    private static ThreadPoolExecutor pool(int workers, int capacity, String name) {
        // 禁止 CallerRunsPolicy，队列满时绝不能把图片打包转移到审批线程。
        return new ThreadPoolExecutor(workers, workers, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(capacity), factory(name), new ThreadPoolExecutor.AbortPolicy());
    }

    @PostConstruct
    void initialize() {
        if (ttl == null || ttl.isNegative() || ttl.isZero() || fallbackConcurrency < 1) {
            throw new IllegalArgumentException("下载缓存 TTL 和兜底并发数必须大于零");
        }
        fallbackSlots = new Semaphore(fallbackConcurrency);
        try {
            // 配置的是父目录；只管理固定专用子目录，绝不递归清理父目录。
            cacheDirectory = Path.of(directory).toAbsolutePath().normalize().resolve("clothing-node-download-cache");
            Files.createDirectories(cacheDirectory);
            if (Files.isSymbolicLink(cacheDirectory)) throw new IllegalStateException("缓存目录不能是符号链接");
            ownershipChannel = FileChannel.open(cacheDirectory.resolve(".owner.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
            ownershipLock = ownershipChannel.tryLock();
            if (ownershipLock == null) throw new IllegalStateException("缓存目录已被其他进程使用");
            diskEnabled = true;
        } catch (Exception ex) {
            log.warn("[initialize][磁盘缓存不可用，将使用受限并发的内存兜底]", ex);
            releaseOwnership();
        }
        // 每30天清理一次，仅删除超过保留期限且未在使用的缓存。
        cleaner.scheduleWithFixedDelay(this::cleanup, 30, 30, TimeUnit.DAYS);
    }

    private String packageKey(DownloadPlan plan) {
        return DigestUtil.sha256Hex(JsonUtils.toJsonString(Arrays.asList(
            "full-style-upload-name-optional-sequence-v6", plan.layout(), plan.styleNo(),
                TenantContextHolder.getRequiredTenantId(), plan.businessId(), plan.instanceId(), plan.nodeKey(),
                plan.scope(), plan.sourceNodeKey(), plan.sourceTaskId(), plan.manifestHash(), plan.roundVersion())));
    }

    private Path zipPath(String key) {
        // key 只从服务端清单计算，绝不把请求 packageId 作为磁盘路径。
        return cacheDirectory.resolve(key + ".zip");
    }

    private boolean cached(String key) {
        if (!diskEnabled) return false;
        try {
            Path path = zipPath(key);
            return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                    && Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis()
                    > System.currentTimeMillis() - ttl.toMillis();
        } catch (Exception ex) {
            return false;
        }
    }

    @Override
    public ClothingNodePageDownloadStatusRespVO prepare(Long userId, String modelId, String pageCode, Long id)
            throws Exception {
        DownloadPlan plan = downloadService.plan(userId, modelId, pageCode, id);
        return enqueue(plan);
    }

    private ClothingNodePageDownloadStatusRespVO enqueue(DownloadPlan plan) {
        String key = packageKey(plan);
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        synchronized (guard) {
            Entry entry = entries.get(key);
            if (entry != null && entry.active()) return status(key, plan, entry);
            if (cached(key)) {
                if (entry == null) entry = new Entry();
                entry.status = "SUCCESS";
                entries.put(key, entry);
                return status(key, plan, entry);
            }
            // 失败保持到 TTL 清理，避免每次点击无限重试磁盘故障而无法进入内存兜底。
            if (entry != null && "FAILED".equals(entry.status)) return status(key, plan, entry);
            Entry created = new Entry();
            entries.put(key, created);
            if (!diskEnabled || stopping) {
                fail(created, "磁盘缓存不可用，请直接下载（内存兜底）");
            } else {
                try {
                    packageExecutor.execute(() -> build(key, plan, created, tenantId));
                } catch (RejectedExecutionException ex) {
                    fail(created, "打包队列繁忙，可使用内存兜底下载");
                }
            }
            return status(key, plan, created);
        }
    }

    @Override
    public ClothingNodePageDownloadStatusRespVO getStatus(Long userId, String modelId, String pageCode,
                                                         String packageId, Long businessId) throws Exception {
        DownloadPlan plan = downloadService.plan(userId, modelId, pageCode, businessId);
        String key = packageKey(plan);
        synchronized (guard) {
            if (!key.equals(packageId)) return status(key, plan, null);
            Entry entry = entries.get(key);
            if (entry == null && cached(key)) {
                entry = new Entry();
                entry.status = "SUCCESS";
                entries.put(key, entry);
            }
            return status(key, plan, entry);
        }
    }

    private ClothingNodePageDownloadStatusRespVO status(String key, DownloadPlan plan, Entry entry) {
        ClothingNodePageDownloadStatusRespVO result = new ClothingNodePageDownloadStatusRespVO();
        result.setPackageId(key);
        result.setFileName(plan.fileName());
        result.setImageCount(plan.images().size());
        boolean ready = entry != null && "SUCCESS".equals(entry.status) && cached(key);
        result.setReady(ready);
        result.setStatus(entry == null || ("SUCCESS".equals(entry.status) && !ready) ? "NONE" : entry.status);
        if (entry != null) result.setFailReason(entry.failure);
        if (ready) {
            try { result.setFileSize(Files.size(zipPath(key))); } catch (Exception ignored) { }
        }
        return result;
    }

    private static void fail(Entry entry, String reason) {
        entry.status = "FAILED";
        entry.failure = reason;
        entry.touched = System.currentTimeMillis();
    }

    private void build(String key, DownloadPlan plan, Entry entry, Long tenantId) {
        Path temp = null;
        try {
            TenantContextHolder.setTenantId(tenantId);
            synchronized (guard) { entry.status = "RUNNING"; }
            temp = Files.createTempFile(cacheDirectory, key + "-", ".part");
            try (var out = new BufferedOutputStream(Files.newOutputStream(temp))) {
                downloadService.writeZip(out, plan);
            }
            synchronized (guard) {
                // 同目录原子发布；不支持原子移动时视为失败，不能暴露半包。
                Files.move(temp, zipPath(key), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                entry.status = "SUCCESS";
                entry.touched = System.currentTimeMillis();
            }
        } catch (Exception ex) {
            log.warn("[build][下载缓存打包失败 key={}]", key, ex);
            synchronized (guard) { fail(entry, "后台打包失败，可直接下载（内存兜底）"); }
        } finally {
            if (temp != null) {
                try { Files.deleteIfExists(temp); } catch (Exception ex) { log.debug("[build][临时文件留待清理]", ex); }
            }
            TenantContextHolder.clear();
        }
    }

    @Override
    public void download(Long userId, String modelId, String pageCode, Long businessId, String packageId,
                         HttpServletResponse response) throws Exception {
        DownloadPlan plan = downloadService.plan(userId, modelId, pageCode, businessId);
        String key = packageKey(plan);
        if (packageId != null && !key.equals(packageId)) {
            throw exception(NODE_PAGE_DOWNLOAD_INVALID, "下载清单已变化，请重新准备下载");
        }
        InputStream input = null;
        long size = 0;
        Entry entry;
        synchronized (guard) {
            entry = entries.computeIfAbsent(key, ignored -> {
                Entry created = new Entry();
                created.status = "NONE";
                return created;
            });
            if (cached(key)) {
                try {
                    size = Files.size(zipPath(key));
                    input = Files.newInputStream(zipPath(key), LinkOption.NOFOLLOW_LINKS);
                    entry.status = "SUCCESS";
                    entry.failure = null;
                    entry.readers++;
                } catch (Exception ex) {
                    fail(entry, "缓存读取失败，使用内存兜底");
                }
            }
            if (input == null) {
                if (entry.active() || stopping || !fallbackSlots.tryAcquire()) {
                    throw exception(NODE_PAGE_DOWNLOAD_INVALID, "下载正在准备或兜底繁忙，请稍后重试");
                }
                entry.fallback = true;
            }
        }
        if (input != null) {
            try (InputStream stream = input) {
                headers(response, plan.fileName(), size);
                stream.transferTo(response.getOutputStream());
            } finally {
                synchronized (guard) { entry.readers--; entry.touched = System.currentTimeMillis(); }
            }
            return;
        }
        try {
            // 不设图片张数/大小阈值，不检查磁盘空间；仅限制同时占用内存的下载数。
            byte[] bytes = downloadService.zip(plan);
            // 兜底可能耗时较长，在响应提交前再次检查权限和清单版本。
            if (!key.equals(packageKey(downloadService.plan(userId, modelId, pageCode, businessId)))) {
                throw exception(NODE_PAGE_DOWNLOAD_INVALID, "下载清单已变化，请重新准备下载");
            }
            headers(response, plan.fileName(), bytes.length);
            response.getOutputStream().write(bytes);
        } finally {
            synchronized (guard) { entry.fallback = false; entry.touched = System.currentTimeMillis(); }
            fallbackSlots.release();
        }
    }

    private static void headers(HttpServletResponse response, String name, long size) {
        response.setContentType("application/zip");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''"
                + URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20"));
        response.setContentLengthLong(size);
    }

    @Override
    public void prebuild(String processInstanceId, String completedNodeKey, Long userId) {
        if (processInstanceId == null || completedNodeKey == null || stopping) return;
        Long tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null) return;
        try {
            prebuildExecutor.execute(() -> {
                try {
                    TenantContextHolder.setTenantId(tenantId);
                    doPrebuild(processInstanceId, completedNodeKey, userId, tenantId);
                } catch (Exception ex) {
                    log.warn("[prebuild][预热失败 instance={}]", processInstanceId, ex);
                } finally {
                    TenantContextHolder.clear();
                }
            });
        } catch (RejectedExecutionException ignored) {
            // 预热队列满不影响已提交的审批，点击下载仍可正常准备。
        }
    }

    private void doPrebuild(String instanceId, String completedNodeKey, Long userId, Long tenantId) {
        var instance = historyService.createHistoricProcessInstanceQuery()
                .processInstanceTenantId(tenantId.toString()).processInstanceId(instanceId).singleResult();
        if (instance == null) return;
        var business = packageBusinessMapper.selectOne(new LambdaQueryWrapper<ClothingTaskDO>()
                .eq(ClothingTaskDO::getProcessInstanceId, instanceId).last("LIMIT 1"));
        if (business == null) return;
        // 内部预热不借用审批人的任务可见权限；真正 prepare/status/download 必须重新授权。
        ClothingTaskRespVO task = new ClothingTaskRespVO();
        task.setId(business.getId());
        task.setProcessInstanceId(instanceId);
        task.setStyleNo(business.getStyleNo());
        var active = flowableTaskService.createTaskQuery().taskTenantId(tenantId.toString())
                .processInstanceId(instanceId).list();
        for (var page : ClothingNodePageConfig.read(repositoryService.getBpmnModel(instance.getProcessDefinitionId()))) {
            if (!Boolean.TRUE.equals(page.config().getShowDownload())) continue;
            // 下游新任务出现时也重试预热，覆盖下载来源与刚完成节点之间存在中间节点的情况。
            if (!completedNodeKey.equals(page.config().getDownloadNodeKey())
                    && active.stream().noneMatch(item -> page.nodeKey().equals(item.getTaskDefinitionKey()))) continue;
            Set<Long> users = new LinkedHashSet<>();
            for (var target : active) {
                if (!page.nodeKey().equals(target.getTaskDefinitionKey()) || target.getAssignee() == null) continue;
                try { users.add(Long.valueOf(target.getAssignee())); } catch (NumberFormatException ignored) { }
            }
            if (!"MINE".equals(page.config().getDownloadScope()) && users.isEmpty() && userId != null) users.add(userId);
            for (Long downstreamUser : users) {
                try {
                    enqueue(downloadService.planInternal(downstreamUser, page.nodeKey(), page.config(),
                            page.config().getPageCode(), task, business.getId()));
                } catch (Exception ex) {
                    log.debug("[prebuild][页面 {} 用户 {} 暂不能预热：{}]",
                            page.config().getPageCode(), downstreamUser, ex.getMessage());
                }
            }
        }
    }

    private void cleanup() {
        try {
            synchronized (guard) {
                long before = System.currentTimeMillis() - ttl.toMillis();
                if (diskEnabled) {
                    try (DirectoryStream<Path> files = Files.newDirectoryStream(cacheDirectory)) {
                        for (Path path : files) {
                            String name = path.getFileName().toString();
                            if (!name.matches("[0-9a-f]{64}(\\.zip|-[0-9]+\\.part)")) continue;
                            Entry entry = entries.get(name.substring(0, 64));
                            if (entry != null && entry.active()) continue;
                            try {
                                if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                                        && Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis() < before) {
                                    Files.deleteIfExists(path);
                                }
                            } catch (Exception ex) { log.debug("[cleanup][缓存文件清理失败 {}]", path, ex); }
                        }
                    }
                }
                entries.entrySet().removeIf(item -> !item.getValue().active() && item.getValue().touched < before);
            }
        } catch (Exception ex) {
            log.warn("[cleanup][下载缓存清理失败，下周期重试]", ex);
        }
    }

    private void releaseOwnership() {
        try { if (ownershipLock != null) ownershipLock.release(); } catch (Exception ignored) { }
        try { if (ownershipChannel != null) ownershipChannel.close(); } catch (Exception ignored) { }
    }

    @PreDestroy
    void shutdown() {
        stopping = true;
        cleaner.shutdownNow();
        prebuildExecutor.shutdownNow();
        packageExecutor.shutdownNow();
        // 若仍有活动 IO，保留目录锁到进程退出，避免另一实例清理仍在写入的临时文件。
        try {
            if (packageExecutor.awaitTermination(5, TimeUnit.SECONDS)
                    && prebuildExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                synchronized (guard) {
                    if (entries.values().stream().noneMatch(Entry::active)) releaseOwnership();
                }
            }
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
    }
}
