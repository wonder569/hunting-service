package com.rfkj.huntingnode.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * 节点侧简历文件工具（Groovy 脚本绑定名 {@code fileManage}）。
 *
 * <p>负责监听浏览器下载目录、等待新简历文件下载完成，并将文件上传到
 * hunting-server；服务端保存后返回可在线访问的地址。</p>
 */
@Component
public class FileManage {

    private static final Logger log = LoggerFactory.getLogger(FileManage.class);
    private static final Set<String> INCOMPLETE_SUFFIXES = Set.of(".crdownload", ".tmp", ".part", ".download");

    private final Path downloadDir;
    private final URI uploadUri;
    private final String apiKey;
    private final long maxFileBytes;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient httpClient;
    private final Duration requestTimeout;

    public FileManage(
            @Value("${browser.download-dir:${user.home}/.hunting-downloads}") String downloadDir,
            @Value("${hunting.files.upload-url:http://127.0.0.1:18080/internal/resume-files}") String uploadUrl,
            @Value("${hunting.mcp.api-key:}") String apiKey,
            @Value("${hunting.files.max-file-size-mb:20}") int maxFileSizeMb,
            @Value("${hunting.files.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${hunting.files.read-timeout-ms:30000}") int readTimeoutMs) {
        this.downloadDir = Paths.get(downloadDir).toAbsolutePath().normalize();
        this.uploadUri = URI.create(uploadUrl);
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.maxFileBytes = Math.max(1, maxFileSizeMb) * 1024L * 1024L;
        this.requestTimeout = Duration.ofMillis(Math.max(1000, readTimeoutMs));
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(200, connectTimeoutMs)))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    /** 记录当前下载目录中的已有文件名，供后续识别新下载的文件。 */
    public Set<String> snapshotDownloads() {
        try {
            Files.createDirectories(downloadDir);
        } catch (IOException e) {
            throw new IllegalStateException("创建下载目录失败: " + downloadDir, e);
        }
        Set<String> names = new LinkedHashSet<>();
        try (Stream<Path> stream = Files.list(downloadDir)) {
            stream.filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .forEach(names::add);
        } catch (IOException e) {
            throw new IllegalStateException("读取下载目录失败: " + downloadDir, e);
        }
        return names;
    }

    /**
     * 等待下载目录中出现新文件并写入完成。返回新文件的绝对路径，超时返回 null。
     */
    public String waitForNewDownload(Collection<String> before, long timeoutSeconds) {
        Set<String> known = before == null ? Set.of() : new LinkedHashSet<>(before);
        long timeout = timeoutSeconds > 0 ? timeoutSeconds : 30;
        long deadline = System.currentTimeMillis() + timeout * 1000L;
        String candidateName = null;
        long candidateSize = -1;
        long stableSince = 0;
        while (System.currentTimeMillis() < deadline) {
            Path newest = findNewestCompletedFile(known);
            if (newest != null) {
                try {
                    long size = Files.size(newest);
                    String name = newest.getFileName().toString();
                    long now = System.currentTimeMillis();
                    if (name.equals(candidateName) && size == candidateSize && size > 0) {
                        if (now - stableSince >= 400) {
                            return newest.toAbsolutePath().normalize().toString();
                        }
                    } else {
                        candidateName = name;
                        candidateSize = size;
                        stableSince = now;
                    }
                } catch (IOException ignored) {
                    candidateName = null;
                }
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return null;
    }

    public String waitForNewDownload(Collection<String> before) {
        return waitForNewDownload(before, 30);
    }

    /**
     * 上传本地简历文件到 hunting-server，返回 {ok, url, fileName, sha256, size, contentType}；
     * 失败返回 {ok:false, code, msg}。
     */
    public Map<String, Object> upload(String filePath, Map<String, ?> metadata) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (filePath == null || filePath.isBlank()) {
            result.put("ok", false);
            result.put("code", "FILE_NOT_FOUND");
            result.put("msg", "简历文件路径为空");
            return result;
        }
        Path file = Paths.get(filePath).toAbsolutePath().normalize();
        if (!Files.isRegularFile(file)) {
            result.put("ok", false);
            result.put("code", "FILE_NOT_FOUND");
            result.put("msg", "简历文件不存在: " + file);
            return result;
        }
        long size;
        try {
            size = Files.size(file);
        } catch (IOException e) {
            result.put("ok", false);
            result.put("code", "FILE_READ_FAILED");
            result.put("msg", "读取简历文件失败: " + message(e));
            return result;
        }
        if (size <= 0) {
            result.put("ok", false);
            result.put("code", "FILE_EMPTY");
            result.put("msg", "简历文件为空");
            return result;
        }
        if (size > maxFileBytes) {
            result.put("ok", false);
            result.put("code", "FILE_TOO_LARGE");
            result.put("msg", "简历文件超过大小限制 " + (maxFileBytes / 1024 / 1024) + "MB");
            return result;
        }
        try {
            String boundary = "----HuntingResume" + UUID.randomUUID().toString().replace("-", "");
            ByteArrayOutputStream body = new ByteArrayOutputStream((int) Math.min(size + 4096, Integer.MAX_VALUE));
            Map<String, ?> meta = metadata == null ? Map.of() : metadata;
            writeField(body, boundary, "source", meta.get("source"));
            writeField(body, boundary, "external_id", meta.get("external_id"));
            writeField(body, boundary, "name", meta.get("name"));
            writeField(body, boundary, "source_url", meta.get("source_url"));
            writeFile(body, boundary, file, size);

            HttpRequest request = HttpRequest.newBuilder(uploadUri)
                    .timeout(requestTimeout)
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .header("Accept", "application/json")
                    .header("X-API-Key", apiKey)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            String responseBody = response.body() == null ? "" : response.body();
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                result.put("ok", false);
                result.put("code", "UPLOAD_FAILED");
                result.put("msg", "上传简历失败：HTTP " + response.statusCode() + " "
                        + limit(responseBody, 300));
                log.warn("上传简历文件失败 status={}, file={}, size={}", response.statusCode(),
                        file.getFileName(), size);
                return result;
            }
            JsonNode root = mapper.readTree(responseBody);
            JsonNode data = root.path("data");
            String url = data.path("url").asText("");
            int code = root.path("code").isMissingNode() ? 0 : root.path("code").asInt(0);
            if (code != 0 || url.isBlank()) {
                result.put("ok", false);
                result.put("code", "UPLOAD_FAILED");
                result.put("msg", root.path("message").asText("服务端未返回可访问地址"));
                return result;
            }
            result.put("ok", true);
            result.put("url", url);
            result.put("fileName", data.path("file_name").asText(""));
            result.put("sha256", data.path("sha256").asText(""));
            result.put("size", data.path("size").asLong(size));
            result.put("contentType", data.path("content_type").asText(""));
            result.put("fileType", extension(file.getFileName().toString()));
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            result.put("ok", false);
            result.put("code", "UPLOAD_INTERRUPTED");
            result.put("msg", "上传简历被中断");
            return result;
        } catch (Exception e) {
            result.put("ok", false);
            result.put("code", "UPLOAD_ERROR");
            result.put("msg", "上传简历失败: " + message(e));
            log.warn("上传简历文件异常 file={}, size={}: {}", file.getFileName(), size, message(e));
            return result;
        }
    }

    public Map<String, Object> upload(String filePath) {
        return upload(filePath, Map.of());
    }

    private Path findNewestCompletedFile(Set<String> known) {
        if (!Files.isDirectory(downloadDir)) {
            return null;
        }
        List<Path> candidates = new ArrayList<>();
        try (Stream<Path> stream = Files.list(downloadDir)) {
            stream.filter(Files::isRegularFile).forEach(path -> {
                String name = path.getFileName().toString();
                if (known.contains(name) || name.startsWith(".")) {
                    return;
                }
                String lower = name.toLowerCase(Locale.ROOT);
                for (String suffix : INCOMPLETE_SUFFIXES) {
                    if (lower.endsWith(suffix)) {
                        return;
                    }
                }
                candidates.add(path);
            });
        } catch (IOException e) {
            return null;
        }
        return candidates.stream()
                .max(Comparator.comparingLong(path -> {
                    try {
                        return Files.getLastModifiedTime(path).toMillis();
                    } catch (IOException e) {
                        return 0L;
                    }
                }))
                .orElse(null);
    }

    private static void writeField(ByteArrayOutputStream out, String boundary, String name, Object value) {
        if (value == null) {
            return;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return;
        }
        out.writeBytes(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.writeBytes(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
        out.writeBytes("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    private static void writeFile(ByteArrayOutputStream out, String boundary, Path file, long size) throws IOException {
        String ext = extension(file.getFileName().toString());
        String uploadName = "resume" + (ext.isEmpty() ? "" : "." + ext.toLowerCase(Locale.ROOT));
        String contentType = switch (ext.toLowerCase(Locale.ROOT)) {
            case "pdf" -> "application/pdf";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "doc" -> "application/msword";
            case "txt" -> "text/plain";
            default -> "application/octet-stream";
        };
        out.writeBytes(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.writeBytes(("Content-Disposition: form-data; name=\"file\"; filename=\"" + uploadName + "\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.writeBytes(("Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        if (size > Integer.MAX_VALUE) {
            throw new IOException("简历文件过大");
        }
        out.writeBytes(Files.readAllBytes(file));
        out.writeBytes("\r\n".getBytes(StandardCharsets.UTF_8));
        out.writeBytes(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private static String extension(String filename) {
        if (filename == null) {
            return "";
        }
        int dot = filename.lastIndexOf('.');
        return dot < 0 || dot == filename.length() - 1 ? "" : filename.substring(dot + 1);
    }

    private static String message(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }

    private static String limit(String value, int max) {
        if (value == null) {
            return "";
        }
        String text = value.trim();
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }
}
