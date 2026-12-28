package com.rfkj.huntingserver.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rfkj.huntingserver.config.AgentPlatformProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

/**
 * {@link AgentPlatformGateway} 的 HTTP 实现（JDK HttpClient，与 {@code AiScriptGenerateService} 同一套路子）。
 *
 * <p>刻意不引第三方 HTTP 客户端：本模块只需要 POST JSON 与 POST multipart 两种请求，
 * 手拼 multipart 正文比多一个依赖更好维护。</p>
 *
 * <p>失败分两类：网络异常/5xx/408/429 视为可重试（平台可能只是暂时不可用），
 * 其余 4xx 与业务 code 非 0 视为不可重试（参数或权限问题，重试也不会变），
 * 由调用方决定是放弃还是释放候选人。</p>
 */
@Component
public class HttpAgentPlatformGateway implements AgentPlatformGateway {

    private static final Logger log = LoggerFactory.getLogger(HttpAgentPlatformGateway.class);

    /** 错误信息落库前的截断长度，避免把整页 HTML 错误页写进 callback_error。 */
    private static final int MAX_ERROR_CHARS = 500;

    private final AgentPlatformProperties props;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient httpClient;

    public HttpAgentPlatformGateway(AgentPlatformProperties props) {
        this.props = props;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1, props.getConnectTimeoutMs())))
                // 不跟随重定向：302 到登录页会被当成"上传成功"，宁可显式失败。
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public boolean isEnabled() {
        return props.isEnabled() && props.getBaseUrl() != null && !props.getBaseUrl().isBlank()
                && props.resolveApiKey() != null;
    }

    // ------------------------------------------------------------ 进度回执

    @Override
    public CallbackResult callback(String taskId, String status, Progress progress, String reason) {
        if (!props.isEnabled()) {
            return CallbackResult.fail(false, "回传通道已关闭（app.agent-platform.enabled=false）");
        }
        String id = requireTaskId(taskId);
        String url = props.url("/talent-assets/smart-search/tasks/" + pathSegment(id) + "/hunting-callback");

        ObjectNode body = mapper.createObjectNode();
        body.put("status", status);
        Progress effective = progress == null ? new Progress(0, 0, 0) : progress;
        ObjectNode progressNode = body.putObject("progress");
        progressNode.put("target_count", effective.targetCount());
        progressNode.put("found_count", effective.foundCount());
        progressNode.put("uploaded_count", effective.uploadedCount());
        if (reason != null && !reason.isBlank()) {
            body.put("reason", reason.trim());
        }

        try {
            HttpRequest request = baseRequest(url)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = send(request);
            return toCallbackResult(response, id, status);
        } catch (IOException e) {
            log.warn("进度回执网络失败 taskId={} status={}: {}", id, status, e.getMessage());
            return CallbackResult.fail(true, "网络异常：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return CallbackResult.fail(true, "回执被中断");
        } catch (RuntimeException e) {
            log.warn("进度回执构造失败 taskId={} status={}: {}", id, status, e.getMessage());
            return CallbackResult.fail(false, e.getMessage());
        }
    }

    private CallbackResult toCallbackResult(HttpResponse<String> response, String taskId, String status) {
        int http = response.statusCode();
        String bodyText = response.body() == null ? "" : response.body();
        if (http < 200 || http >= 300) {
            String error = "HTTP " + http + " " + limit(bodyText);
            log.warn("进度回执失败 taskId={} status={}: {}", taskId, status, error);
            return CallbackResult.fail(isRetryableStatus(http), error);
        }
        JsonNode root = parse(bodyText);
        if (root == null) {
            return CallbackResult.fail(true, "回执响应不是合法 JSON：" + limit(bodyText));
        }
        JsonNode codeNode = root.path("code");
        int code = codeNode.isIntegralNumber() && codeNode.canConvertToInt() ? codeNode.intValue() : -1;
        if (code != 0) {
            String message = root.path("message").asText("");
            String error = "平台返回 code=" + code + (message.isBlank() ? "" : " message=" + message);
            log.warn("进度回执被拒 taskId={} status={}: {}", taskId, status, error);
            // code 非 0 是业务判定（任务不存在/状态非法），重试无意义。
            return CallbackResult.fail(false, error);
        }
        log.info("进度回执成功 taskId={} status={}", taskId, status);
        return CallbackResult.ok();
    }

    // ------------------------------------------------------------ 简历上传

    @Override
    public UploadResult uploadCandidate(String taskId, ResumeUpload upload) {
        if (!props.isEnabled()) {
            return UploadResult.fail(false, "回传通道已关闭（app.agent-platform.enabled=false）");
        }
        String id = requireTaskId(taskId);
        if (upload == null || upload.content() == null || upload.content().length == 0) {
            return UploadResult.fail(false, "简历文件为空，无法上传");
        }
        long limitBytes = (long) Math.max(1, props.getMaxUploadFileMb()) * 1024 * 1024;
        if (upload.content().length > limitBytes) {
            return UploadResult.fail(false, "简历文件 " + upload.content().length + " 字节超过上限 "
                    + props.getMaxUploadFileMb() + "MB");
        }
        String url = props.url("/internal/hunting/tasks/" + pathSegment(id) + "/candidates");

        String boundary = "----huntingBoundary" + UUID.randomUUID().toString().replace("-", "");
        try {
            byte[] payload = multipart(boundary, upload);
            HttpRequest request = baseRequest(url)
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
                    .build();
            return toUploadResult(send(request), id);
        } catch (IOException e) {
            log.warn("简历上传网络失败 taskId={} errorType={}", id, e.getClass().getSimpleName());
            return UploadResult.fail(true, "网络异常：" + e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return UploadResult.fail(true, "上传被中断");
        }
    }

    private UploadResult toUploadResult(HttpResponse<String> response, String taskId) {
        int http = response.statusCode();
        String bodyText = response.body() == null ? "" : response.body();
        if (http < 200 || http >= 300) {
            String error = "HTTP " + http;
            log.warn("简历上传失败 taskId={}: {}", taskId, error);
            return UploadResult.fail(isRetryableStatus(http), error);
        }
        JsonNode root = parse(bodyText);
        JsonNode code = root == null ? null : root.get("code");
        if (code == null || !code.isIntegralNumber()) {
            return UploadResult.fail(true, "上传响应缺少有效的业务状态，上传结果无法确认");
        }
        if (code.bigIntegerValue().signum() != 0) {
            return UploadResult.fail(false, "平台拒绝上传");
        }
        JsonNode data = root.path("data");
        String assetId = text(data.path("asset_id"));
        String candidateId = text(data.path("candidate_id"));
        if (assetId == null) {
            return UploadResult.fail(true, "平台未返回 asset_id，上传结果无法确认");
        }
        log.info("简历上传成功 taskId={} assetId={}", taskId, assetId);
        return UploadResult.ok(assetId, candidateId);
    }

    /**
     * 手拼 multipart/form-data 正文。文本字段一律 UTF-8，文件名做最小转义
     * （引号与换行会破坏 header 结构，替换掉而不是拒绝上传）。
     */
    private byte[] multipart(String boundary, ResumeUpload upload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(upload.content().length + 1024);
        writeText(out, boundary, "source", orEmpty(upload.source()));
        writeText(out, boundary, "external_id", orEmpty(upload.externalId()));
        writeText(out, boundary, "name", orEmpty(upload.name()));
        if (upload.sourceUrl() != null && !upload.sourceUrl().isBlank()) {
            writeText(out, boundary, "source_url", upload.sourceUrl().trim());
        }
        writeBytes(out, ("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"" + safeFileName(upload.fileName()) + "\"\r\n"
                + "Content-Type: " + (upload.mimeType() == null || upload.mimeType().isBlank()
                ? "application/octet-stream" : upload.mimeType().trim()) + "\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        writeBytes(out, upload.content());
        writeBytes(out, ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    private void writeText(ByteArrayOutputStream out, String boundary, String name, String value) {
        writeBytes(out, ("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
                + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private void writeBytes(ByteArrayOutputStream out, byte[] chunk) {
        out.write(chunk, 0, chunk.length);
    }

    // ------------------------------------------------------------ 公共部分

    private HttpRequest.Builder baseRequest(String url) {
        String apiKey = props.resolveApiKey();
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(Math.max(1, props.getReadTimeoutMs())));
        if (apiKey != null) {
            builder.header("Authorization", "Bearer " + apiKey);
        }
        return builder;
    }

    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return httpClient.send(request, ignored -> HttpResponse.BodySubscribers.limiting(
                HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8), 64 * 1024));
    }

    private JsonNode parse(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return mapper.readTree(body);
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean isRetryableStatus(int status) {
        return status >= 500 || status == 408 || status == 429;
    }

    private static String requireTaskId(String taskId) {
        if (taskId == null || taskId.isBlank()) {
            throw new IllegalArgumentException("taskId 不能为空");
        }
        return taskId.trim();
    }

    /** URL 路径段转义：只保留 unreserved 字符，其余百分号编码。 */
    private static String pathSegment(String value) {
        if (".".equals(value) || "..".equals(value)) {
            throw new IllegalArgumentException("taskId 不是有效的路径标识");
        }
        StringBuilder sb = new StringBuilder(value.length());
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xFF);
            boolean unreserved = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '.' || c == '_' || c == '~';
            if (unreserved) {
                sb.append(c);
            } else {
                sb.append('%').append(String.format("%02X", b & 0xFF));
            }
        }
        return sb.toString();
    }

    private static String safeFileName(String fileName) {
        String name = fileName == null || fileName.isBlank() ? "resume" : fileName.trim();
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0 && slash < name.length() - 1) {
            name = name.substring(slash + 1);
        }
        return name.replace("\"", "'").replace("\r", "").replace("\n", "");
    }

    private static String text(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        String value = node.asText("").trim();
        return value.isEmpty() ? null : value;
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static String limit(String value) {
        String text = value == null ? "" : value.strip();
        return text.length() <= MAX_ERROR_CHARS ? text : text.substring(0, MAX_ERROR_CHARS) + "...";
    }
}
