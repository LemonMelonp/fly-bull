package cn.iocoder.yudao.imageworker;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** 本地结果保险箱；不依赖容器，不记录凭据，也不自动丢弃未确认的结果。 */
public final class ResultSpool implements AutoCloseable {
    private static final int MANIFEST_LIMIT = 64 * 1024;
    private static final int MAX_FILES = 100_000;
    private static final String MANIFEST = "manifest.json";
    private static final String UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final Set<PosixFilePermission> DIR_MODE = PosixFilePermissions.fromString("rwx------");
    private static final Set<PosixFilePermission> FILE_MODE = PosixFilePermissions.fromString("rw-------");
    private final WorkerProperties properties;
        private final ObjectMapper json = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private Path root;
    private FileChannel lockChannel;
    private FileLock lock;
    private String workerId;
    private String platformBinding;
    private long quota;
    private long imageLimit;
    private long batchLimit;

    /** 路径与所属队列不对外暴露，禁止默认输出事件或图片内容。 */
    public static final class Entry {
        private final ResultSpool owner;
        private final Path directory;
        private final PlatformClient.Event event;
        private final List<GeneratedAsset> pictures;

        private Entry(ResultSpool owner, Path directory, PlatformClient.Event event, List<GeneratedAsset> pictures) {
            this.owner = owner;
            this.directory = directory;
            this.event = event;
            this.pictures = List.copyOf(pictures);
        }

        public PlatformClient.Event event() { return event; }
        public List<GeneratedAsset> pictures() { return pictures; }
        @Override public String toString() { return "本地结果[内容已隐藏]"; }
    }

    public ResultSpool(WorkerProperties properties) {
        this.properties = Objects.requireNonNull(properties);
    }

    /** 即使 Worker 未启用，恢复和清理也需要显式打开队列。 */
    public synchronized void open() throws IOException {
        try {
            if (lock != null) {
                if (!lock.isValid()) throw invalid();
                checkAncestors(root);
                secure(root, true);
                return;
            }
            root = Path.of(properties.getSpoolDirectory()).toAbsolutePath().normalize();
            quota = properties.getSpoolMaxBytes();
            imageLimit = properties.getMaxImageBytes();
            batchLimit = properties.getMaxResponseBytes();
            workerId = properties.getId();
            if (workerId == null || workerId.isBlank() || workerId.length() > 256
                    || quota < 1 || imageLimit < 1 || batchLimit < 1
                    || imageLimit > 64L * 1024 * 1024 || batchLimit > 64L * 1024 * 1024) throw invalid();
            // 地址仅保留摘要；拒绝携带用户信息、查询或片段的绑定地址。
            URI uri = URI.create(properties.getPlatformUrl()).normalize();
            if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || !("https".equalsIgnoreCase(uri.getScheme())
                    || "http".equalsIgnoreCase(uri.getScheme()))) throw invalid();
            platformBinding = hash(uri.toASCIIString().replaceAll("/+$", "")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            createDirectories(root);
            setOwnerOnlyAcl(root);
            secure(root, true);
            Path lockPath = root.resolve(".lock");
            if (!Files.exists(lockPath, NOFOLLOW_LINKS)) {
                try (FileChannel created = FileChannel.open(lockPath, Set.of(CREATE_NEW, WRITE, NOFOLLOW_LINKS),
                        attributes(root, false))) { created.force(true); }
                setOwnerOnlyAcl(lockPath);
            }
            setOwnerOnlyAcl(lockPath);
            secure(lockPath, false);
            lockChannel = FileChannel.open(lockPath, WRITE, NOFOLLOW_LINKS);
            lock = lockChannel.tryLock();
            if (lock == null) throw invalid();
            // 只有已确认目录可以在启动时清理；不触碰 partial 和损坏 ready。
            for (Path path : children(root)) {
                String name = path.getFileName().toString();
                if (name.matches(UUID_PATTERN + "\\.done")) deleteDone(path);
                else if (!name.equals(".lock") && !name.matches(UUID_PATTERN + "\\.(ready|partial)")) throw invalid();
            }
        } catch (IOException | RuntimeException failure) {
            close();
            throw invalid();
        }
    }

    @Override public synchronized void close() {
        // 不传播系统异常原文，避免意外包含路径或凭据。
        try { if (lock != null) lock.release(); } catch (IOException ignored) { }
        try { if (lockChannel != null) lockChannel.close(); } catch (IOException ignored) { }
        lock = null;
        lockChannel = null;
    }

    /** 校验全部待回报结果，并至少预留整批最大响应与清单空间。 */
    public synchronized void checkCapacity() throws IOException {
        try {
            open();
            long used = usage();
            boolean partial = false;
            for (Path path : children(root)) {
                String name = path.getFileName().toString();
                if (name.endsWith(".partial")) partial = true;
                if (name.endsWith(".ready")) readEntry(path);
            }
            if (partial) throw new IOException("本地结果队列存在未完成写入，需人工核查");
            long reserve = batchLimit + MANIFEST_LIMIT;
            if (used > quota || reserve > quota - used || Files.getFileStore(root).getUsableSpace() < reserve)
                throw new IOException("本地结果队列配额或可用空间不足");
        } catch (IOException failure) {
            // 仅转发本类固定文案，底层异常永不附带。
            if ("本地结果队列存在未完成写入，需人工核查".equals(failure.getMessage())
                    || "本地结果队列配额或可用空间不足".equals(failure.getMessage())) throw failure;
                throw invalid();
            } catch (RuntimeException failure) { throw invalid(); }
    }

    public synchronized Entry save(PlatformClient.Event event, List<GeneratedAsset> assets) throws IOException {
        try {
            checkCapacity();
            validateEvent(event);
            if (assets == null || assets.isEmpty() || assets.size() > 16) throw invalid();
            // 复制调用者数组，避免校验和写入之间被异步修改。
            List<GeneratedAsset> copies = new ArrayList<>();
            long total = 0;
            for (GeneratedAsset asset : assets) {
                if (asset == null || !validMime(asset.mime()) || asset.bytes() == null
                        || asset.bytes().length < 1 || asset.bytes().length > imageLimit) throw invalid();
                total += asset.bytes().length;
                if (total > batchLimit) throw invalid();
                copies.add(new GeneratedAsset(asset.mime(), asset.bytes().clone()));
            }
            ObjectNode manifest = json.createObjectNode();
            manifest.put("version", 1);
            manifest.put("workerId", workerId);
            manifest.put("platformBinding", platformBinding);
            ObjectNode lease = manifest.putObject("event");
            lease.put("itemId", event.itemId());
            lease.put("attemptNo", event.attemptNo());
            lease.put("leaseToken", event.leaseToken());
            ArrayNode pictures = manifest.putArray("pictures");
            for (int i = 0; i < copies.size(); i++) {
                GeneratedAsset asset = copies.get(i);
                ObjectNode picture = pictures.addObject();
                picture.put("file", "image-" + i + ".bin");
                picture.put("mime", asset.mime());
                picture.put("size", asset.bytes().length);
                picture.put("sha256", hash(asset.bytes()));
            }
            byte[] metadata = json.writeValueAsBytes(manifest);
            if (metadata.length > MANIFEST_LIMIT) throw invalid();
            String id = UUID.randomUUID().toString();
            Path partial = root.resolve(id + ".partial");
            Files.createDirectory(partial, attributes(root, true));
            setOwnerOnlyAcl(partial);
            secure(partial, true);
            for (int i = 0; i < copies.size(); i++) writeForced(partial.resolve("image-" + i + ".bin"), copies.get(i).bytes());
            // 清单是最后写入的文件；任何失败均保留 partial，禁止后续领取。
            writeForced(partial.resolve(MANIFEST), metadata);
            forceDirectory(partial);
            Path ready = root.resolve(id + ".ready");
            Files.move(partial, ready, StandardCopyOption.ATOMIC_MOVE);
            forceDirectory(root);
            return new Entry(this, ready, event, copies);
        } catch (IOException | RuntimeException failure) { throw invalid(); }
    }

    public synchronized List<Entry> entries() throws IOException {
        try {
            open();
            usage();
            List<Entry> entries = new ArrayList<>();
            for (Path path : children(root)) {
                if (path.getFileName().toString().endsWith(".ready")) entries.add(readEntry(path));
            }
            return List.copyOf(entries);
        } catch (IOException | RuntimeException failure) { throw invalid(); }
    }

    /** 调用方仅能在平台确认完成后调用；先持久化确认状态，再幂等删除。 */
    public synchronized void remove(Entry entry) throws IOException {
        try {
            open();
            if (entry == null || entry.owner != this || !root.equals(entry.directory.getParent())) throw invalid();
            Path ready = entry.directory;
            Path done = root.resolve(ready.getFileName().toString().replaceFirst("\\.ready$", ".done"));
            if (Files.exists(ready, NOFOLLOW_LINKS)) {
                readEntry(ready);
                if (Files.exists(done, NOFOLLOW_LINKS)) throw invalid();
                Files.move(ready, done, StandardCopyOption.ATOMIC_MOVE);
                forceDirectory(root);
            }
            if (Files.exists(done, NOFOLLOW_LINKS)) deleteDone(done);
        } catch (IOException | RuntimeException failure) { throw invalid(); }
    }

    private Entry readEntry(Path directory) throws IOException {
        secure(directory, true);
        JsonNode manifest = json.readTree(readBounded(directory.resolve(MANIFEST), MANIFEST_LIMIT));
        fields(manifest, Set.of("version", "workerId", "platformBinding", "event", "pictures"));
        if (!manifest.path("version").isIntegralNumber() || !manifest.path("version").canConvertToInt()
                || manifest.path("version").intValue() != 1
                || !workerId.equals(text(manifest, "workerId"))
                || !platformBinding.equals(text(manifest, "platformBinding"))) throw invalid();
        JsonNode event = manifest.path("event");
        fields(event, Set.of("itemId", "attemptNo", "leaseToken"));
        if (!event.path("itemId").isIntegralNumber() || !event.path("itemId").canConvertToLong()
                || !event.path("attemptNo").isIntegralNumber() || !event.path("attemptNo").canConvertToInt()) throw invalid();
        PlatformClient.Event lease = new PlatformClient.Event(event.path("itemId").longValue(),
                event.path("attemptNo").intValue(), text(event, "leaseToken"));
        validateEvent(lease);
        JsonNode pictures = manifest.path("pictures");
        if (!pictures.isArray() || pictures.isEmpty() || pictures.size() > 16) throw invalid();
        Set<String> expected = new HashSet<>(Set.of(MANIFEST));
        List<GeneratedAsset> result = new ArrayList<>();
        long total = 0;
        for (int i = 0; i < pictures.size(); i++) {
            JsonNode picture = pictures.get(i);
            fields(picture, Set.of("file", "mime", "size", "sha256"));
            String filename = "image-" + i + ".bin";
            String mime = text(picture, "mime");
            if (!filename.equals(text(picture, "file")) || !validMime(mime)
                    || !picture.path("size").isIntegralNumber() || !picture.path("size").canConvertToLong()) throw invalid();
            long size = picture.path("size").longValue();
            if (size < 1 || size > imageLimit || size > batchLimit - total) throw invalid();
            total += size;
            String digest = text(picture, "sha256");
            if (!digest.matches("[0-9a-f]{64}")) throw invalid();
            byte[] bytes = readBounded(directory.resolve(filename), size);
            if (bytes.length != size || !MessageDigest.isEqual(hash(bytes).getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                    digest.getBytes(java.nio.charset.StandardCharsets.US_ASCII))) throw invalid();
            result.add(new GeneratedAsset(mime, bytes));
            expected.add(filename);
        }
        List<Path> actual = children(directory);
        if (actual.size() != expected.size()) throw invalid();
        for (Path file : actual) if (!expected.contains(file.getFileName().toString())) throw invalid();
        return new Entry(this, directory, lease, result);
    }

    /** 浅层有界遍历；所有状态均计入配额，意外目录/链接一律失败关闭。 */
    private long usage() throws IOException {
        long total = 0;
        int count = 0;
        for (Path path : children(root)) {
            String name = path.getFileName().toString();
            if (name.equals(".lock")) {
                secure(path, false);
                total = addSize(total, Files.size(path));
                continue;
            }
            if (!name.matches(UUID_PATTERN + "\\.(ready|partial|done)")) throw invalid();
            secure(path, true);
            for (Path file : children(path)) {
                if (++count > MAX_FILES) throw invalid();
                secure(file, false);
                total = addSize(total, Files.size(file));
            }
        }
        return total;
    }

    private long addSize(long total, long size) throws IOException {
        if (size < 0 || total > quota || size > quota - total) throw invalid();
        return total + size;
    }

    private List<Path> children(Path directory) throws IOException {
        checkAncestors(directory);
        List<Path> result = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory)) {
            for (Path path : stream) {
                if (result.size() >= MAX_FILES) throw invalid();
                result.add(path);
            }
        }
        result.sort(Comparator.comparing(path -> path.getFileName().toString()));
        return result;
    }

    private void deleteDone(Path directory) throws IOException {
        if (!directory.getFileName().toString().matches(UUID_PATTERN + "\\.done")) throw invalid();
        secure(directory, true);
        List<Path> files = children(directory);
        // 先检查全部对象，避免发现链接前已删除部分内容。
        for (Path file : files) secure(file, false);
        for (Path file : files) Files.delete(file);
        Files.delete(directory);
        forceDirectory(root);
    }

    private byte[] readBounded(Path file, long limit) throws IOException {
        secure(file, false);
        long size = Files.size(file);
        if (size < 1 || size > limit || size > Integer.MAX_VALUE - 8) throw invalid();
        try (FileChannel channel = FileChannel.open(file, READ, NOFOLLOW_LINKS)) {
            ByteBuffer buffer = ByteBuffer.allocate((int) size);
            while (buffer.hasRemaining()) if (channel.read(buffer) < 0) throw invalid();
            if (channel.read(ByteBuffer.allocate(1)) != -1) throw invalid();
            return buffer.array();
        }
    }

    private void writeForced(Path file, byte[] bytes) throws IOException {
        checkAncestors(file.getParent());
        try (FileChannel channel = FileChannel.open(file, Set.of(CREATE_NEW, WRITE, NOFOLLOW_LINKS),
                attributes(file.getParent(), false))) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) channel.write(buffer);
            channel.force(true);
        }
        setOwnerOnlyAcl(file);
            secure(file, false);
    }

    private static void createDirectories(Path path) throws IOException {
        Path current = path.getRoot();
        for (Path component : path) {
            current = current.resolve(component);
            if (!Files.exists(current, NOFOLLOW_LINKS))
                Files.createDirectory(current, attributes(current.getParent(), true));
            checkAncestors(current);
        }
    }

    /** 祖先也禁止符号链接/重解析点，不跟随目录跳转。 */
    private static void checkAncestors(Path path) throws IOException {
        for (Path current = path; current != null; current = current.getParent()) {
            BasicFileAttributes basic = Files.readAttributes(current, BasicFileAttributes.class, NOFOLLOW_LINKS);
            if (basic.isSymbolicLink() || basic.isOther() || !basic.isDirectory()) throw invalid();
        }
    }

    private static FileAttribute<?>[] attributes(Path parent, boolean directory) throws IOException {
        if (Files.getFileAttributeView(parent, PosixFileAttributeView.class, NOFOLLOW_LINKS) != null)
            return new FileAttribute<?>[]{PosixFilePermissions.asFileAttribute(directory ? DIR_MODE : FILE_MODE)};
        AclFileAttributeView view = Files.getFileAttributeView(parent, AclFileAttributeView.class, NOFOLLOW_LINKS);
        if (view == null) throw invalid();
        // 使用当前进程用户，不继承父目录可能宽松的 ACL。
        UserPrincipal owner = parent.getFileSystem().getUserPrincipalLookupService()
                .lookupPrincipalByName(System.getProperty("user.name"));
        List<AclEntry> acl = ownerAcl(owner);
        return new FileAttribute<?>[]{new FileAttribute<List<AclEntry>>() {
            @Override public String name() { return "acl:acl"; }
            @Override public List<AclEntry> value() { return acl; }
        }};
    }

    private static List<AclEntry> ownerAcl(UserPrincipal owner) {
        return List.of(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(owner)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class)).build());
    }

    private static void setOwnerOnlyAcl(Path path) throws IOException {
        if (Files.getFileAttributeView(path, PosixFileAttributeView.class, NOFOLLOW_LINKS) != null) return;
        AclFileAttributeView acl = Files.getFileAttributeView(path, AclFileAttributeView.class, NOFOLLOW_LINKS);
        if (acl == null) throw invalid();
        acl.setAcl(ownerAcl(Files.getOwner(path, NOFOLLOW_LINKS)));
    }

    /** 已存在的对象只校验，不擅自收紧共享目录权限或修复可疑文件。 */
    private static void secure(Path path, boolean directory) throws IOException {
        checkAncestors(path.getParent());
        BasicFileAttributes basic = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
        if (basic.isSymbolicLink() || basic.isOther() || (directory ? !basic.isDirectory() : !basic.isRegularFile())) throw invalid();
        UserPrincipal owner = Files.getOwner(path, NOFOLLOW_LINKS);
        PosixFileAttributeView posix = Files.getFileAttributeView(path, PosixFileAttributeView.class, NOFOLLOW_LINKS);
        if (posix != null) {
            if (!posix.readAttributes().permissions().equals(directory ? DIR_MODE : FILE_MODE)) throw invalid();
            // 硬链接同样可能把私密图片指向目录之外。
            Object links = Files.getAttribute(path, "unix:nlink", NOFOLLOW_LINKS);
            if (!directory && ((Number) links).longValue() != 1) throw invalid();
        } else {
            AclFileAttributeView acl = Files.getFileAttributeView(path, AclFileAttributeView.class, NOFOLLOW_LINKS);
            if (acl == null) throw invalid();
            boolean ownerAllowed = false;
            for (AclEntry entry : acl.getAcl()) {
                if (entry.type() != AclEntryType.ALLOW || !entry.principal().equals(owner)
                        || !entry.permissions().containsAll(EnumSet.allOf(AclEntryPermission.class))) throw invalid();
                ownerAllowed = true;
            }
            if (!ownerAllowed) throw invalid();
        }
    }

    private static void forceDirectory(Path path) throws IOException {
        // Windows 不支持通过 Java 打开目录句柄；文件 force 和原子改名仍为强制要求。
        if (Files.getFileAttributeView(path, PosixFileAttributeView.class, NOFOLLOW_LINKS) != null) {
            try (FileChannel channel = FileChannel.open(path, READ, NOFOLLOW_LINKS)) { channel.force(true); }
        }
    }

    private static void validateEvent(PlatformClient.Event event) throws IOException {
        if (event == null || event.itemId() < 1 || event.attemptNo() < 1 || event.leaseToken() == null
                || event.leaseToken().isBlank() || event.leaseToken().length() > 4096) throw invalid();
    }

    private static boolean validMime(String mime) {
        return mime != null && mime.matches("image/[A-Za-z0-9][A-Za-z0-9.+-]{0,63}");
    }

    private static String text(JsonNode node, String name) throws IOException {
        JsonNode value = node.get(name);
        if (value == null || !value.isTextual()) throw invalid();
        return value.textValue();
    }

    private static void fields(JsonNode node, Set<String> expected) throws IOException {
        if (node == null || !node.isObject() || node.size() != expected.size()) throw invalid();
        Iterator<String> names = node.fieldNames();
        while (names.hasNext()) if (!expected.contains(names.next())) throw invalid();
    }

    private static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException("缺少必需的摘要算法"); }
    }

    private static IOException invalid() {
        return new IOException("本地结果队列不可用或完整性校验失败，需核查后重试");
    }
}