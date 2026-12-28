package com.rfkj.huntingserver.service;

import com.rfkj.huntingcommon.utils.ContentAddressedFiles;
import com.rfkj.huntingserver.entity.Candidate;
import com.rfkj.huntingserver.entity.TaskAttempt;
import com.rfkj.huntingserver.mcpclient.NodeMcpClients;
import com.rfkj.huntingserver.repo.TaskAttemptRepo;
import com.rfkj.huntingserver.web.ApiException;
import io.modelcontextprotocol.modern.McpSchema;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;
import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * 按候选人记录的产物 URI 取回简历字节，供回传上游平台时拼 multipart 用。
 *
 * <p>本服务不解析简历内容，也不长期持有简历正文——只存一个 URI。URI 有三种形态：</p>
 * <ol>
 *   <li>本服务产物地址 {@code http(s)://host/files/artifacts/{sha256}.{ext}}：直接读本地文件，不发 HTTP；</li>
 *   <li>节点本地引用 {@code hunting-artifact:///{fileName}}：节点关闭上传时的退化形态，
 *       按候选人来源执行段找到节点后用 MCP {@code resources/read} 取 base64；</li>
 *   <li>其他 http(s) 地址（例如渠道自身的下载链接）：GET 拉取。</li>
 * </ol>
 *
 * <p>取字节失败一律抛 {@link ApiException}，由补齐任务计入上传失败次数并决定重试还是释放候选人。</p>
 */
@Service
public class ResumeContentService {

    private static final String LOCAL_ARTIFACT_PATH = "/files/artifacts/";
    private static final String NODE_ARTIFACT_SCHEME = "hunting-artifact:///";

    private final ArtifactService artifacts;
    private final NodeMcpClients nodeClients;
    private final TaskAttemptRepo attempts;
    private final HttpClient httpClient;
    private final long maxBytes;
    private final Set<String> allowedHosts;

    public ResumeContentService(ArtifactService artifacts,
                                NodeMcpClients nodeClients,
                                TaskAttemptRepo attempts,
                                @Value("${app.hunting.resume-fetch-timeout-seconds:60}") int timeoutSeconds,
                                @Value("${app.agent-platform.max-upload-file-mb:30}") int maxFileMb,
                                @Value("${app.hunting.resume-fetch-allowed-hosts:}") String allowedHosts) {
        this.artifacts = artifacts;
        this.nodeClients = nodeClients;
        this.attempts = attempts;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.allowedHosts = Arrays.stream(allowedHosts.split(",")).map(String::trim)
                .filter(host -> !host.isEmpty()).map(host -> host.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
        this.maxBytes = (long) Math.max(1, maxFileMb) * 1024 * 1024;
        this.readTimeout = Duration.ofSeconds(Math.max(1, timeoutSeconds));
    }

    private final Duration readTimeout;

    /**
     * 取回一份简历。
     *
     * @return 字节 + 上传文件名 + MIME；文件名一定带扩展名（平台按扩展名白名单校验）
     */
    public ResumeContent fetch(Candidate candidate) {
        if (candidate == null) {
            throw ApiException.badRequest("候选人不存在");
        }
        String uri = trimToNull(candidate.getResumeFileUri());
        if (uri == null) {
            throw ApiException.badRequest("候选人没有简历产物 URI，无法回传：" + candidate.getId());
        }
        String storedName = trimToNull(candidate.getResumeFileName());

        // 1) 本服务已落盘的产物：优先按内容寻址文件名直读，省掉一次自环 HTTP。
        if (storedName != null && isLocalStored(storedName)) {
            return local(storedName, candidate);
        }
        int marker = uri.indexOf(LOCAL_ARTIFACT_PATH);
        if (marker >= 0) {
            String fileName = uri.substring(marker + LOCAL_ARTIFACT_PATH.length());
            int slash = fileName.indexOf('/');
            if (slash > 0) {
                fileName = fileName.substring(0, slash);
            }
            return local(fileName, candidate);
        }

        // 2) 节点本地产物：只有节点关闭了上传才会出现，需要回到采集它的那个节点取。
        if (uri.startsWith(NODE_ARTIFACT_SCHEME)) {
            return fromNode(uri, candidate);
        }

        // 3) 其他 http(s) 地址。
        if (uri.startsWith("http://") || uri.startsWith("https://")) {
            return fromHttp(uri, candidate);
        }
        throw ApiException.badRequest("无法识别的简历产物 URI：" + uri);
    }

    private ResumeContent local(String fileName, Candidate candidate) {
        Path path = artifacts.resolve(fileName);
        if (!Files.isRegularFile(path)) {
            throw ApiException.notFound("简历产物文件已不存在：" + fileName);
        }
        byte[] content = read(path, fileName);
        return new ResumeContent(content, fileName, mimeOf(candidate, fileName));
    }

    private ResumeContent fromNode(String uri, Candidate candidate) {
        String fileName = uri.substring(NODE_ARTIFACT_SCHEME.length());
        int slash = fileName.indexOf('/');
        if (slash > 0) {
            fileName = fileName.substring(0, slash);
        }
        if (fileName.isBlank()) {
            throw ApiException.badRequest("节点产物 URI 缺少文件名：" + uri);
        }
        // 本服务也可能已经有同名产物（节点先上传成功后又给了本地 URI），先试本地再回源。
        if (isLocalStored(fileName)) {
            return local(fileName, candidate);
        }
        Long attemptId = candidate.getSourceAttemptId();
        if (attemptId == null) {
            throw ApiException.badGateway("节点产物需要来源执行段才能定位节点，candidate=" + candidate.getId());
        }
        TaskAttempt attempt = attempts.findById(attemptId)
                .orElseThrow(() -> ApiException.badGateway("来源执行段不存在：" + attemptId));
        if (attempt.getNodeId() == null) {
            throw ApiException.badGateway("来源执行段没有节点信息：" + attemptId);
        }
        McpSchema.ReadResourceResult result = nodeClients.readResource(attempt.getNodeId(), uri);
        byte[] content = decodeBlob(result, uri);
        return new ResumeContent(content, fileName, mimeOf(candidate, fileName));
    }

    private byte[] decodeBlob(McpSchema.ReadResourceResult result, String uri) {
        if (result == null || result.contents() == null) {
            throw ApiException.badGateway("节点未返回产物内容：" + uri);
        }
        for (McpSchema.ResourceContents contents : result.contents()) {
            if (contents instanceof McpSchema.BlobResourceContents blob && blob.blob() != null) {
                try {
                    return checkSize(Base64.getDecoder().decode(blob.blob()), uri);
                } catch (IllegalArgumentException e) {
                    throw ApiException.badGateway("节点产物 base64 解码失败：" + uri);
                }
            }
            if (contents instanceof McpSchema.TextResourceContents text && text.text() != null) {
                return checkSize(text.text().getBytes(StandardCharsets.UTF_8), uri);
            }
        }
        throw ApiException.badGateway("节点产物内容类型无法识别：" + uri);
    }

    private ResumeContent fromHttp(String uri, Candidate candidate) {
        try {
            URI address = URI.create(uri);
            if (address.getHost() == null || address.getRawUserInfo() != null
                    || !allowedHosts.contains(address.getHost().toLowerCase(Locale.ROOT))) {
                throw ApiException.badRequest("简历下载地址不在允许的主机列表中");
            }
            HttpRequest request = HttpRequest.newBuilder(address).timeout(readTimeout).GET().build();
            var response = httpClient.send(request, info -> info.statusCode() >= 200 && info.statusCode() < 300
                    ? HttpResponse.BodySubscribers.limiting(HttpResponse.BodySubscribers.ofByteArray(), maxBytes)
                    : HttpResponse.BodySubscribers.replacing(new byte[0]));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw ApiException.badGateway("下载简历失败 HTTP " + response.statusCode());
            }
            byte[] content = checkSize(response.body(), "HTTP");
            String fileName = fileNameOf(candidate, uri, response.headers().firstValue("content-disposition").orElse(null));
            String mime = trimToNull(candidate.getResumeMimeType());
            if (mime == null) {
                mime = trimToNull(response.headers().firstValue("content-type").orElse(null));
            }
            if (mime == null) {
                mime = ContentAddressedFiles.mimeForExtension(extensionOf(fileName));
            }
            return new ResumeContent(content, fileName, mime);
        } catch (ApiException e) {
            throw e;
        } catch (IOException e) {
            throw ApiException.badGateway("下载简历失败：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ApiException.badGateway("下载简历被中断：" + uri);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("简历产物 URI 非法：" + uri);
        }
    }

    private byte[] read(Path path, String fileName) {
        try {
            try (var body = Files.newInputStream(path)) {
                return checkSize(body.readNBytes((int) Math.min(maxBytes + 1, Integer.MAX_VALUE - 8L)), fileName);
            }
        } catch (IOException e) {
            throw ApiException.badGateway("读取简历产物失败：" + fileName + ", " + e.getMessage());
        }
    }

    private byte[] checkSize(byte[] content, String where) {
        if (content == null || content.length == 0) {
            throw ApiException.badGateway("简历产物为空：" + where);
        }
        if (content.length > maxBytes) {
            throw ApiException.badRequest("简历产物 " + content.length + " 字节超过回传上限：" + where);
        }
        return content;
    }

    private boolean isLocalStored(String fileName) {
        return ContentAddressedFiles.isStoredName(fileName)
                && Files.isRegularFile(artifacts.getArtifactDir().resolve(fileName));
    }

    /** 上传文件名：优先用落库的内容寻址名，其次从 URI 推，最后兜底 resume.pdf。 */
    private String fileNameOf(Candidate candidate, String uri, String contentDisposition) {
        String stored = trimToNull(candidate.getResumeFileName());
        if (stored != null) {
            return stored;
        }
        String fromDisposition = fileNameFromDisposition(contentDisposition);
        if (fromDisposition != null) {
            return fromDisposition;
        }
        String path = uri;
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        int slash = path.lastIndexOf('/');
        String tail = slash >= 0 && slash < path.length() - 1 ? path.substring(slash + 1) : "";
        return tail.isBlank() ? "resume.pdf" : tail;
    }

    private static String fileNameFromDisposition(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        String marker = "filename*=";
        int idx = header.toLowerCase(Locale.ROOT).indexOf(marker);
        if (idx >= 0) {
            String value = header.substring(idx + marker.length()).trim();
            int quote = value.indexOf("''");
            if (quote >= 0) {
                value = value.substring(quote + 2);
            }
            value = stripQuotes(value);
            return value.isBlank() ? null : java.net.URLDecoder.decode(value, StandardCharsets.UTF_8);
        }
        idx = header.toLowerCase(Locale.ROOT).indexOf("filename=");
        if (idx < 0) {
            return null;
        }
        String value = stripQuotes(header.substring(idx + "filename=".length()).trim());
        int semi = value.indexOf(';');
        if (semi >= 0) {
            value = value.substring(0, semi).trim();
        }
        return value.isBlank() ? null : value;
    }

    private static String stripQuotes(String value) {
        String result = value.trim();
        if (result.length() >= 2 && result.startsWith("\"") && result.endsWith("\"")) {
            result = result.substring(1, result.length() - 1);
        }
        return result.trim();
    }

    private String mimeOf(Candidate candidate, String fileName) {
        String mime = trimToNull(candidate.getResumeMimeType());
        return mime != null ? mime : ContentAddressedFiles.mimeForExtension(extensionOf(fileName));
    }

    private static String extensionOf(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        return dot < 0 || dot == fileName.length() - 1 ? "" : fileName.substring(dot + 1);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * @param content  简历字节
     * @param fileName 上传文件名（带扩展名）
     * @param mimeType 文件 MIME
     */
    public record ResumeContent(byte[] content, String fileName, String mimeType) {
    }
}
