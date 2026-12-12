package fun.prof_chen.teamviewer.main_code.network.transport.quic;

import fun.prof_chen.teamviewer.main_code.network.abstraction.SocketProcess;
import fun.prof_chen.teamviewer.main_code.network.abstraction.TransportListener;
import fun.prof_chen.teamviewer.main_code.network.abstraction.TransportOptions;
import fun.prof_chen.teamviewer.main_code.network.abstraction.TransportProcess;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongConsumer;
import java.util.stream.Stream;

/** Loads the QUIC core and its matching Netty dependencies in an isolated class loader. */
public final class QuicTransportProcess implements TransportProcess {
    private static final Logger LOGGER = LoggerFactory.getLogger(QuicTransportProcess.class);
    public static final String NETTY_VERSION = "4.2.17.Final";
    private static final String BUNDLE_RESOURCE_ROOT = "/META-INF/teamviewer/quic/";
    private static final String MAVEN_URL = "https://repo.maven.apache.org/maven2/io/netty/";
    private static final String NATIVE_ARTIFACT = "netty-codec-native-quic";
    /** 门适配核(仅这两个类 + 内部类,构建期打成 teamviewer-quic-core.jar):
     *  必须在 child 内定义,故以资源 jar 进 child URL,而非主类路径。 */
    private static final List<String> BUNDLE_CLASS_JARS = List.of(
            "teamviewer-quic-core.jar",
            "netty-codec-classes-quic-" + NETTY_VERSION + ".jar",
            "netty-common-" + NETTY_VERSION + ".jar",
            "netty-buffer-" + NETTY_VERSION + ".jar",
            "netty-transport-" + NETTY_VERSION + ".jar",
            "netty-resolver-" + NETTY_VERSION + ".jar",
            "netty-codec-base-" + NETTY_VERSION + ".jar",
            "netty-handler-" + NETTY_VERSION + ".jar");

    /** 每个进程只加载一次:native 已绑定到 loader,无法卸载。 */
    private static final AtomicReference<Object> sharedCore = new AtomicReference<>();
    private static final ReentrantLock CORE_INIT_LOCK = new ReentrantLock();

    private final Path cacheDirectory;
    private final Set<Path> invalidDownloads = ConcurrentHashMap.newKeySet();

    /**
     * @param cacheDirectory 传输层缓存目录(通常为配置目录下的子目录),用于解包
     *                       netty bundle 与缓存下载的 native;不可写时 QUIC 不可用。
     */
    public QuicTransportProcess(Path cacheDirectory) {
        this.cacheDirectory = cacheDirectory;
    }

    @Override
    public SocketProcess connect(String uri, TransportOptions options, TransportListener listener) {
        Objects.requireNonNull(listener, "listener");
        try {
            Object core = ensureCore(options.dependencyDownloadApproved(), listener);
            checkConnectInterrupted();
            Method connect = core.getClass().getMethod(
                    "connect", String.class, TransportOptions.class, TransportListener.class);
            // 包私有类跨 loader 反射进入:setAccessible 越过类级可见性检查。
            connect.setAccessible(true);
            return (SocketProcess) connect.invoke(core, uri, options, listener);
        } catch (Exception error) {
            if (error instanceof InterruptedException || error.getCause() instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                return DEAD_SOCKET;
            }
            // 与 OkHttp 门同约定:connect 不抛受检异常,同步失败走 onFailure,
            // 由 NetworkManager 统一记录并调度重连。
            listener.onFailure(new IOException(
                    "QUIC transport failed to start: " + rootMessage(error), error));
            return DEAD_SOCKET;
        }
    }

    /** 启动失败后的占位会话:静默 no-op,不再向监听器重复报错。 */
    private static final SocketProcess DEAD_SOCKET = new SocketProcess() {
        @Override
        public void send(byte[] payload) {
        }

        @Override
        public void close(int statusCode, String reason) {
        }
    };

    /** 当前平台是否有官方 native 包(内嵌或可下载)。 */
    public static boolean isSupportedPlatform() {
        return platformClassifier() != null;
    }

    /**
     * 当前平台 classifier;无官方包(musl/armv7/BSD 等兜底)返回 null。
     * classifier 命名与 netty-codec-native-quic 发布物一致。
     */
    public static String platformClassifier() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        boolean x86_64 = arch.equals("amd64") || arch.equals("x86_64");
        boolean arm64 = arch.equals("aarch64") || arch.equals("arm64");
        if (os.contains("linux")) {
            if (x86_64) return "linux-x86_64";
            if (arm64) return "linux-aarch_64";
            return null;
        }
        if (os.contains("win") && x86_64) {
            return "windows-x86_64";
        }
        if ((os.contains("mac") || os.contains("darwin"))) {
            if (arm64) return "osx-aarch_64";
            if (x86_64) return "osx-x86_64";
        }
        return null;
    }

    @Override
    public long pendingDownloadBytes(String uri) {
        String classifier = platformClassifier();
        if (classifier == null || cacheDirectory == null || sharedCore.get() != null) {
            return 0;
        }
        Path bundleDirectory = cacheDirectory.resolve("netty-" + NETTY_VERSION);
        return bundleJars(classifier).stream()
                .filter(name -> QuicTransportProcess.class.getResource(BUNDLE_RESOURCE_ROOT + name) == null)
                .mapToLong(name -> {
                    Download download = Downloads.get(name);
                    Path target = bundleDirectory.resolve(name);
                    return download != null && (invalidDownloads.contains(target) || !hasSize(target, download.size()))
                            ? download.size() : 0;
                }).sum();
    }

    private static List<String> bundleJars(String classifier) {
        List<String> jars = new ArrayList<>(BUNDLE_CLASS_JARS);
        jars.add(NATIVE_ARTIFACT + "-" + NETTY_VERSION + "-" + classifier + ".jar");
        return jars;
    }

    private Object ensureCore(boolean downloadApproved, TransportListener listener) throws IOException, InterruptedException {
        CORE_INIT_LOCK.lockInterruptibly();
        try {
            Object core = sharedCore.get();
            if (core == null) {
                core = buildCore(downloadApproved, listener);
                sharedCore.set(core);
            }
            return core;
        } finally {
            CORE_INIT_LOCK.unlock();
        }
    }

    private Object buildCore(boolean downloadApproved, TransportListener listener) throws IOException, InterruptedException {
        String classifier = platformClassifier();
        if (classifier == null) {
            throw new IOException("QUIC transport is not available on this platform ("
                    + System.getProperty("os.name") + "/" + System.getProperty("os.arch") + ")");
        }
        if (cacheDirectory == null) {
            throw new IOException("QUIC transport cache directory is not configured");
        }
        Path bundleDirectory = cacheDirectory.resolve("netty-" + NETTY_VERSION);
        Files.createDirectories(bundleDirectory);
        cleanupStaleVersions(cacheDirectory, bundleDirectory.getFileName().toString());
        cleanupStaleTemporaries(bundleDirectory);

        List<Path> jars = new ArrayList<>();
        // Verify all cached jars first: a same-size corrupt jar also needs downloading.
        List<Path> missing = new ArrayList<>();
        for (String jarName : bundleJars(classifier)) {
            Path target = bundleDirectory.resolve(jarName);
            try {
                materialize(jarName, bundleDirectory);
                invalidDownloads.remove(target);
            } catch (DownloadRequired error) {
                invalidDownloads.add(target);
                missing.add(target);
            }
            jars.add(target);
        }
        if (!missing.isEmpty()) {
            if (!downloadApproved) throw new DownloadRequired();
            long total = missing.stream().mapToLong(path -> Downloads.get(path.getFileName().toString()).size()).sum();
            long completed = 0;
            listener.onDependencyDownloadProgress(0, total);
            try {
                for (Path target : missing) {
                    checkConnectInterrupted();
                    long offset = completed;
                    Download expected = Downloads.get(target.getFileName().toString());
                    download(target, expected, bytes -> listener.onDependencyDownloadProgress(offset + bytes, total));
                    invalidDownloads.remove(target);
                    completed += expected.size();
                }
            } finally {
                listener.onDependencyDownloadProgress(0, 0);
            }
        }
        checkConnectInterrupted();

        URL[] urls = jars.stream()
                .map(QuicTransportProcess::toUrl)
                .toArray(URL[]::new);
        ClassLoader parent = QuicTransportProcess.class.getClassLoader();
        String quicPackage = QuicTransportProcess.class.getPackageName();
        String coreClassName = quicPackage + ".QuicTransportCore";
        // child-first 只对本包类与 io.netty.** 生效:隔离 MC 自带 netty 4.1,
        // 同时让门适配核及其 codec 在 child 内定义(共享 io.netty 类型身份);
        // 本壳与接口(SocketProcess 等)经 parent fallback 保持同一类身份。
        URLClassLoader loader = new URLClassLoader(urls, parent) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                synchronized (getClassLoadingLock(name)) {
                    Class<?> loaded = findLoadedClass(name);
                    if (loaded == null) {
                        if (name.startsWith("io.netty.") || name.startsWith(quicPackage + ".")) {
                            try {
                                loaded = findClass(name);
                            } catch (ClassNotFoundException delegated) {
                                loaded = parent.loadClass(name);
                            }
                        } else {
                            loaded = parent.loadClass(name);
                        }
                    }
                    if (resolve) {
                        resolveClass(loaded);
                    }
                    return loaded;
                }
            }
        };
        try {
            java.lang.reflect.Constructor<?> constructor = Class.forName(coreClassName, true, loader)
                    .getDeclaredConstructor();
            // 包私有类跨 loader 反射进入:child 定义副本仅由本壳可达。
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (Throwable error) {
            try {
                loader.close();
            } catch (IOException ignored) {
            }
            throw new IOException("QUIC core failed to initialize: " + rootMessage(error), error);
        }
    }

    static Path materialize(String jarName, Path bundleDirectory)
            throws IOException, InterruptedException {
        checkConnectInterrupted();
        Path target = bundleDirectory.resolve(jarName);
        Download expected = Downloads.get(jarName);
        if (expected != null && matches(target, expected)) {
            return target;
        }
        String resourcePath = BUNDLE_RESOURCE_ROOT + jarName;
        try (InputStream input = QuicTransportProcess.class.getResourceAsStream(resourcePath)) {
            if (input != null) {
                if (expected != null) {
                    atomicExtract(input, target, expected);
                } else {
                    byte[] bytes = input.readAllBytes();
                    Download core = new Download(bytes.length, sha256(new java.io.ByteArrayInputStream(bytes)));
                    if (!matches(target, core)) {
                        atomicExtract(new java.io.ByteArrayInputStream(bytes), target, core);
                    }
                }
                return target;
            }
        }
        if (expected == null) {
            throw new IOException("QUIC bundle resource is missing: " + resourcePath);
        }
        throw new DownloadRequired();
    }

    private static void download(Path target, Download expected, LongConsumer progress)
            throws IOException, InterruptedException {
        String jarName = target.getFileName().toString();
        String artifact = jarName.substring(0, jarName.indexOf("-" + NETTY_VERSION));
        String url = MAVEN_URL + artifact + "/" + NETTY_VERSION + "/" + jarName;
        LOGGER.info("Downloading QUIC dependency {} from Maven Central", jarName);
        Path temporary = tempSibling(target, ".download");
        try {
            fetchToFile(url, temporary, expected.size(), progress);
            checkConnectInterrupted();
            installVerified(temporary, target, expected);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static boolean hasSize(Path file, long size) {
        try {
            return Files.isRegularFile(file) && Files.size(file) == size;
        } catch (IOException unavailable) {
            return false;
        }
    }

    private static boolean matches(Path file, Download expected) throws IOException {
        return hasSize(file, expected.size()) && expected.sha256().equals(sha256(file));
    }

    private static final class DownloadRequired extends IOException {
        private DownloadRequired() {
            super("QUIC dependency download requires confirmation");
        }
    }

    private record Download(long size, String sha256) {}

    private static final class Downloads {
        private static final Properties MANIFEST = readManifest();

        private static Download get(String jarName) {
            String entry = MANIFEST.getProperty(jarName);
            if (entry == null) {
                return null;
            }
            String[] values = entry.split(",", 2);
            return new Download(Long.parseLong(values[0]), values[1]);
        }

        private static Properties readManifest() {
            Properties manifest = new Properties();
            try (InputStream input = QuicTransportProcess.class
                    .getResourceAsStream(BUNDLE_RESOURCE_ROOT + "netty.properties")) {
                if (input != null) {
                    manifest.load(input);
                }
            } catch (IOException error) {
                throw new java.io.UncheckedIOException(error);
            }
            return manifest;
        }
    }

    private static void checkConnectInterrupted() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("QUIC connection cancelled");
        }
    }

    private static final class DownloadClient {
        private static final OkHttpClient HTTP = new OkHttpClient.Builder()
                .dispatcher(new Dispatcher(Executors.newCachedThreadPool(task -> {
                    Thread thread = new Thread(task, "teamviewrelay-quic-download");
                    thread.setDaemon(true);
                    return thread;
                })))
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .followSslRedirects(false)
                .build();
    }

    static void fetchToFile(String url, Path target, long size, LongConsumer progress)
            throws IOException, InterruptedException {
        checkConnectInterrupted();
        int expectedBytes = Math.toIntExact(size);
        CompletableFuture<byte[]> downloaded = new CompletableFuture<>();
        Call call = DownloadClient.HTTP.newCall(new Request.Builder().url(url).build());
        call.enqueue(new Callback() {
            @Override
            public void onFailure(Call failed, IOException error) {
                downloaded.completeExceptionally(error);
            }

            @Override
            public void onResponse(Call completed, Response response) {
                byte[] bytes;
                try (response) {
                    if (response.code() != 200) {
                        throw new IOException("Download failed with HTTP " + response.code() + ": " + url);
                    }
                    InputStream input = response.body().byteStream();
                    bytes = new byte[expectedBytes];
                    int received = 0;
                    while (received < expectedBytes) {
                        int count = input.read(bytes, received, expectedBytes - received);
                        if (count < 0) break;
                        received += count;
                        progress.accept(received);
                    }
                    if (received != expectedBytes || input.read() != -1) {
                        throw new IOException("Unexpected QUIC dependency size: " + url);
                    }
                } catch (IOException | RuntimeException error) {
                    downloaded.completeExceptionally(error);
                    return;
                }
                downloaded.complete(bytes);
            }
        });
        try {
            byte[] bytes = downloaded.get();
            checkConnectInterrupted();
            Files.write(target, bytes);
        } catch (InterruptedException error) {
            call.cancel();
            throw error;
        } catch (ExecutionException error) {
            throw new IOException("QUIC dependency download failed: " + url, error.getCause());
        }
    }

    private static void atomicExtract(InputStream input, Path target, Download expected) throws IOException {
        Path temporary = tempSibling(target, ".tmp");
        try {
            try (OutputStream output = Files.newOutputStream(temporary)) {
                input.transferTo(output);
            }
            installVerified(temporary, target, expected);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void installVerified(Path temporary, Path target, Download expected) throws IOException {
        if (!matches(temporary, expected)) {
            throw new IOException("QUIC bundle " + target.getFileName() + " failed SHA-256 verification");
        }
        try {
            Files.move(temporary, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException locked) {
            if (!matches(target, expected)) {
                throw locked;
            }
        }
    }

    /** 临时文件名带进程号与随机量:共享 config 目录的多实例不会互踩同一份中间文件。 */
    private static Path tempSibling(Path target, String suffix) {
        return target.resolveSibling(target.getFileName() + "." + PROCESS_TAG + suffix);
    }

    private static final String PROCESS_TAG =
            "p" + ProcessHandle.current().pid() + "-" + Long.toHexString(System.nanoTime());

    private static String sha256(Path file) throws IOException {
        try (InputStream input = Files.newInputStream(file)) {
            return sha256(input);
        }
    }

    private static String sha256(InputStream input) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] chunk = new byte[8192];
            int read;
            while ((read = input.read(chunk)) != -1) {
                digest.update(chunk, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (Exception error) {
            throw new IOException("SHA-256 unavailable", error);
        }
    }

    private static void cleanupStaleVersions(Path cacheDirectory, String currentVersionDirectory) {
        try (Stream<Path> entries = Files.list(cacheDirectory)) {
            entries.filter(Files::isDirectory)
                    .filter(path -> path.getFileName().toString().startsWith("netty-"))
                    .filter(path -> !path.getFileName().toString().equals(currentVersionDirectory))
                    .forEach(path -> {
                        try (Stream<Path> walk = Files.walk(path)) {
                            walk.sorted(java.util.Comparator.reverseOrder())
                                    .forEach(child -> child.toFile().delete());
                        } catch (IOException ignored) {
                        }
                    });
        } catch (IOException ignored) {
        }
    }

    /** 清理残留中间文件:带进程号的 .tmp/.download 在进程崩溃时可能残留,
     *  超过 1 小时的直接删(存活进程的中间文件只存在毫秒级,不会误伤)。 */
    private static void cleanupStaleTemporaries(Path bundleDirectory) {
        long cutoff = System.currentTimeMillis() - java.time.Duration.ofMinutes(60).toMillis();
        try (Stream<Path> entries = Files.list(bundleDirectory)) {
            entries.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString();
                        return name.endsWith(".tmp") || name.endsWith(".download");
                    })
                    .forEach(path -> {
                        try {
                            if (Files.getLastModifiedTime(path).toMillis() < cutoff) {
                                Files.deleteIfExists(path);
                            }
                        } catch (IOException ignored) {
                        }
                    });
        } catch (IOException ignored) {
        }
    }

    private static java.net.URL toUrl(Path path) {
        try {
            return path.toUri().toURL();
        } catch (IOException error) {
            throw new IllegalArgumentException("Path to URL conversion failed: " + path, error);
        }
    }

    private static String rootMessage(Throwable error) {
        while (error.getCause() != null && error.getCause() != error) {
            error = error.getCause();
        }
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }
}
