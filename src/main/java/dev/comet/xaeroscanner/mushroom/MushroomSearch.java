package dev.comet.xaeroscanner.mushroom;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import meteordevelopment.meteorclient.MeteorClient;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 移植自 Tanghulu 的 dev.tanghulu.addon.util.mushroom.MushroomSearch。
 *
 * 流程：从 Mojang 下载对应版本的服务端 jar → 展开其中的运行库 → 用自带的 worker.jar
 * 起一个子 JVM，让原版世界生成代码在指定半径内搜蘑菇岛 → 读取 TARGET 行。
 */
public final class MushroomSearch implements AutoCloseable {

    private volatile boolean cancelled;
    private volatile Process process;
    private volatile Thread owner;

    private static final ReentrantLock CACHE_LOCK = new ReentrantLock();
    private static final Set<Process> LIVE = ConcurrentHashMap.newKeySet();

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(
                () -> LIVE.forEach(Process::destroyForcibly), "vitamin-mushroom-shutdown"));
    }

    private void check() throws InterruptedException {
        if (cancelled || Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("搜索已取消");
        }
    }

    public List<Target> runAll(long seed, MushroomVersion version, int x, int z, int radius, int step,
                               Consumer<String> status) throws Exception {
        owner = Thread.currentThread();
        check();

        Path javaBin = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java");

        Path cache = MeteorClient.FOLDER.toPath()
                .resolve("vitamin-mushroom")
                .resolve(version.toString())
                .toAbsolutePath();

        status.accept("正在准备 " + version + " 原版生物群系运行库（首次使用需下载）");

        CACHE_LOCK.lockInterruptibly();
        try {
            check();
            prepare(cache, version);
        } finally {
            CACHE_LOCK.unlock();
        }

        check();

        Path logFile = Files.createTempFile(cache, "search-", ".log");
        Process child = new ProcessBuilder(
                javaBin.toString(),
                "-Xmx1G",
                "-XX:ActiveProcessorCount=2",
                "-Dfile.encoding=UTF-8",
                "-cp",
                cache.resolve("worker.jar") + File.pathSeparator + cache.resolve("runtime") + File.separator + "*",
                "dev.tanghulu.mushroom.BiomeWorker",
                cache.resolve("mappings.txt").toString(),
                Long.toString(seed),
                Integer.toString(x),
                Integer.toString(z),
                Integer.toString(radius),
                Integer.toString(step),
                "all"
        )
                .directory(cache.toFile())
                .redirectError(logFile.toFile())
                .start();

        process = child;
        LIVE.add(child);
        if (cancelled) child.destroyForcibly();

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8))) {
            List<Target> targets = new ArrayList<>();
            String line;

            while ((line = reader.readLine()) != null) {
                check();

                if (line.equals("READY")) {
                    status.accept("正在搜索蘑菇岛，半径 " + radius + " 格");
                } else if (line.startsWith("PERCENT ")) {
                    status.accept("扫描进度 " + line.substring(8) + "%");
                } else if (line.startsWith("DONE ")) {
                    if (Integer.parseInt(line.substring(5)) != targets.size()) {
                        throw new IOException("搜索结果不完整");
                    }
                    return List.copyOf(targets);
                } else if (line.startsWith("TARGET ")) {
                    String[] parts = line.split(" ");
                    targets.add(new Target(Integer.parseInt(parts[1]),
                            Integer.parseInt(parts[2]), Integer.parseInt(parts[3])));
                } else if (line.startsWith("ERROR ")) {
                    throw new IOException("原版预测失败：" + line.substring(6) + "；日志：" + logFile);
                }
            }

            check();
            throw new IOException("预测进程退出或异常；日志：" + logFile);
        } finally {
            child.destroyForcibly();
            LIVE.remove(child);
            process = null;
            owner = null;
        }
    }

    private void prepare(Path cache, MushroomVersion version) throws Exception {
        Files.createDirectories(cache);

        JsonObject releases;
        try (InputStream in = MushroomSearch.class.getResourceAsStream("/tanghulu/mushroom/releases.json")) {
            if (in == null) throw new IOException("缺少蘑菇岛版本清单");

            releases = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                    .getAsJsonObject()
                    .getAsJsonObject(version.toString());
        }

        if (releases == null) throw new IOException("未验证的版本：" + version);

        download(releases.getAsJsonObject("server"), cache.resolve("server.jar"));
        if (releases.has("server_mappings")) {
            download(releases.getAsJsonObject("server_mappings"), cache.resolve("mappings.txt"));
        }

        Path runtime = cache.resolve("runtime");
        Files.createDirectories(runtime);

        try (ZipFile zip = new ZipFile(cache.resolve("server.jar").toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();

            while (entries.hasMoreElements()) {
                check();

                ZipEntry entry = entries.nextElement();
                String name = entry.getName();

                if ((name.startsWith("META-INF/versions/") || name.startsWith("META-INF/libraries/"))
                        && name.endsWith(".jar")) {
                    Path out = runtime.resolve(Path.of(name).getFileName().toString());

                    if (!Files.isRegularFile(out) || Files.size(out) != entry.getSize() || crc32(out) != entry.getCrc()) {
                        try (InputStream in = zip.getInputStream(entry)) {
                            Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                        }
                    }
                }
            }
        }

        try (InputStream in = MushroomSearch.class.getResourceAsStream("/tanghulu/mushroom/worker.jar")) {
            if (in == null) throw new IOException("缺少蘑菇岛预测组件");

            Files.copy(in, cache.resolve("worker.jar"), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void download(JsonObject artifact, Path destination) throws Exception {
        check();

        String sha1 = artifact.get("sha1").getAsString();

        if (!Files.isRegularFile(destination) || !sha1(destination).equals(sha1)) {
            Path part = destination.resolveSibling(destination.getFileName() + ".part");

            try {
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(30L))
                        .followRedirects(HttpClient.Redirect.NORMAL)
                        .build();

                HttpResponse<Path> response = client.send(
                        HttpRequest.newBuilder(URI.create(artifact.get("url").getAsString()))
                                .timeout(Duration.ofMinutes(5L))
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofFile(part)
                );

                check();

                if (response.statusCode() != 200 || !sha1(part).equals(sha1)) {
                    throw new IOException("Mojang 运行库下载或 SHA-1 校验失败");
                }

                Files.move(part, destination, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(part);
            }
        }
    }

    private static String sha1(Path path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");

        try (InputStream in = Files.newInputStream(path)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = in.read(buffer)) != -1) digest.update(buffer, 0, read);
        }

        return HexFormat.of().formatHex(digest.digest());
    }

    private long crc32(Path path) throws IOException, InterruptedException {
        CRC32 crc = new CRC32();

        try (InputStream in = Files.newInputStream(path)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = in.read(buffer)) != -1) {
                check();
                crc.update(buffer, 0, read);
            }
        }

        return crc.getValue();
    }

    @Override
    public void close() {
        cancelled = true;

        Process child = process;
        if (child != null) child.destroyForcibly();

        Thread thread = owner;
        if (thread != null && Thread.currentThread() != thread) thread.interrupt();
    }

    public record Target(int x, int y, int z) {
        public int netherX() {
            return Math.floorDiv(x, 8);
        }

        public int netherZ() {
            return Math.floorDiv(z, 8);
        }
    }
}
