package com.rfkj.huntingnode.cdpsdk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 基于 CDP Browser 域事件的下载监测：把下载目录指到本次调用独占的空目录，
 * 点击触发后等 {@code Browser.downloadProgress} 报 completed，再定位落盘文件。
 *
 * <p>用事件而不是轮询目录，是为了能区分"下载完成"与"下载被取消/失败"，
 * 并拿到 Chrome 给出的 suggestedFilename 与 totalBytes。事件是 browser 级的（无 sessionId），
 * 因此不按会话过滤。</p>
 *
 * <p>每次调用独占一个目录，避免 Chrome 对同名文件追加 " (1)" 导致定位错文件。
 * 关闭时把下载目录指回稳定的基础目录——不能设回 {@code default}，那会让 Chrome 弹出
 * "另存为"对话框把自动化卡死。</p>
 */
public class DownloadMonitor implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DownloadMonitor.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(30);
    private static final long POLL_INTERVAL_MS = 200;

    private final CdpConnection connection;
    private final Path directory;
    private final Path baseDirectory;
    private final Runnable unsubscribe;

    /** guid -> 下载进度快照 */
    private final ConcurrentHashMap<String, Download> downloads = new ConcurrentHashMap<>();
    private volatile boolean closed;

    public DownloadMonitor(ChromeBrowser page, Path directory, Path baseDirectory) {
        this.connection = page.getConnection();
        this.directory = directory.toAbsolutePath().normalize();
        this.baseDirectory = baseDirectory == null ? this.directory : baseDirectory.toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.directory);
        } catch (IOException e) {
            throw new CdpException("创建下载目录失败: " + this.directory + " - " + e.getMessage(), e);
        }
        setDownloadBehavior(this.directory, true);
        this.unsubscribe = connection.addListener(this::onCdpEvent);
    }

    /** 一次已完成的下载：guid、落盘文件名、字节数与实际路径。 */
    public record Completed(String guid, String fileName, long totalBytes, long receivedBytes, Path path) {
    }

    /**
     * 等待本次监测窗口内第一个完成的下载。
     *
     * @throws CdpException 超时仍未完成、下载被取消，或完成后找不到落盘文件
     */
    public Completed awaitCompleted(long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(1, timeoutMs);
        while (System.currentTimeMillis() < deadline) {
            if (closed) {
                throw new CdpException("下载监测已关闭");
            }
            for (Download download : downloads.values()) {
                if ("canceled".equals(download.state)) {
                    throw new CdpException("下载被取消: " + download.suggestedFilename);
                }
                if ("completed".equals(download.state)) {
                    Path file = locateFile(download);
                    if (file == null) {
                        throw new CdpException("下载已完成但找不到落盘文件: " + download.suggestedFilename
                                + "，目录 " + directory);
                    }
                    return new Completed(download.guid, file.getFileName().toString(),
                            download.totalBytes, download.receivedBytes, file);
                }
            }
            sleep(POLL_INTERVAL_MS);
        }
        throw new CdpException("等待下载完成超时: " + timeoutMs + "ms，目录 " + directory
                + "，已监测到 " + downloads.size() + " 个下载");
    }

    /** 当前监测到的下载数量，供脚本判断点击是否真的触发了下载。 */
    public int observedCount() {
        return downloads.size();
    }

    private void onCdpEvent(JsonNode message) {
        String method = message.path("method").asText("");
        JsonNode params = message.path("params");
        if ("Browser.downloadWillBegin".equals(method)) {
            String guid = params.path("guid").asText("");
            if (guid.isEmpty()) return;
            Download download = new Download(guid);
            download.url = params.path("url").asText("");
            download.suggestedFilename = params.path("suggestedFilename").asText("");
            downloads.put(guid, download);
        } else if ("Browser.downloadProgress".equals(method)) {
            String guid = params.path("guid").asText("");
            if (guid.isEmpty()) return;
            Download download = downloads.computeIfAbsent(guid, Download::new);
            download.state = params.path("state").asText(download.state);
            download.totalBytes = params.path("totalBytes").asLong(download.totalBytes);
            download.receivedBytes = params.path("receivedBytes").asLong(download.receivedBytes);
        }
    }

    /**
     * 定位落盘文件：优先用 Chrome 给的 suggestedFilename（只取文件名部分，防穿越），
     * 拿不到就扫目录里唯一的正式文件（排除 .crdownload/.tmp 半成品）。
     */
    private Path locateFile(Download download) {
        String suggested = download.suggestedFilename == null ? "" : download.suggestedFilename.trim();
        if (!suggested.isEmpty()) {
            String safeName = Path.of(suggested).getFileName().toString();
            Path candidate = directory.resolve(safeName).normalize();
            if (candidate.startsWith(directory) && Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        List<Path> candidates = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory)) {
            for (Path file : stream) {
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                if (!Files.isRegularFile(file) || name.endsWith(".crdownload") || name.endsWith(".tmp")) {
                    continue;
                }
                candidates.add(file);
            }
        } catch (IOException e) {
            log.debug("扫描下载目录失败 dir={}: {}", directory, e.getMessage());
            return null;
        }
        if (candidates.isEmpty()) {
            return null;
        }
        candidates.sort(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).reversed());
        return candidates.get(0);
    }

    private void setDownloadBehavior(Path target, boolean eventsEnabled) {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("behavior", "allow");
        params.put("downloadPath", target.toString());
        params.put("eventsEnabled", eventsEnabled);
        // browser 级命令：不带 sessionId
        connection.send("Browser.setDownloadBehavior", params, null, COMMAND_TIMEOUT);
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        try {
            unsubscribe.run();
        } catch (RuntimeException e) {
            log.debug("取消下载事件订阅失败: {}", e.getMessage());
        }
        try {
            Files.createDirectories(baseDirectory);
            setDownloadBehavior(baseDirectory, false);
        } catch (IOException | RuntimeException e) {
            log.debug("恢复下载目录失败 dir={}: {}", baseDirectory, e.getMessage());
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CdpException("等待下载时被中断", e);
        }
    }

    /** 单个下载的进度快照；事件回调线程写，等待线程读，字段用 volatile 保证可见性。 */
    private static final class Download {
        final String guid;
        volatile String url = "";
        volatile String suggestedFilename = "";
        volatile String state = "inProgress";
        volatile long totalBytes;
        volatile long receivedBytes;

        Download(String guid) {
            this.guid = guid;
        }
    }
}