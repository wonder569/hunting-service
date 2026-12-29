package com.rfkj.huntingnode.runtime.artifact;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * 把节点产物上传到 hunting-server 的通用产物接口，换回一个比节点进程活得久的 HTTP 地址。
 *
 * <p>上传失败不抛异常，返回 null 由调用方降级为"仅本地引用"——产物上传是增值动作，
 * 不该让它把已经成功的浏览器业务操作整个拖失败。</p>
 *
 * <p>鉴权暂缓：当前不带任何身份头，服务端 {@code /internal/artifacts} 也不校验。
 * 正式启用前需要补节点 API Key，与简历上传接口保持一致。</p>
 */
@Component
public class ArtifactUploader {

    private static final Logger log = LoggerFactory.getLogger(ArtifactUploader.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Value("${hunting.artifacts.upload.enabled:true}")
    private boolean enabled = true;

    @Value("${hunting.artifacts.upload.url:http://127.0.0.1:18080/internal/artifacts}")
    private String uploadUrl = "http://127.0.0.1:18080/internal/artifacts";

    @Value("${hunting.artifacts.upload.connect-timeout-ms:3000}")
    private int connectTimeoutMs = 3000;

    @Value("${hunting.artifacts.upload.read-timeout-ms:20000}")
    private int readTimeoutMs = 20000;

    private RestClient restClient;

    @PostConstruct
    void initRestClient() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(100, connectTimeoutMs)))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(Math.max(100, readTimeoutMs)));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    /** 服务端返回的产物地址与元数据。 */
    public record Uploaded(String url, String fileName, String sha256, long size, String contentType) {
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * multipart 上传：{@code file} 为字节内容，{@code content_type} 显式指定 MIME
     * （下载文件的原始类型常缺失，靠文件名扩展名不可靠）。
     *
     * @param fileName    落盘用文件名，必须带扩展名，服务端据此确定类型
     * @param displayName 业务可读名称，可为 null
     * @param purpose     用途标记（screenshot/download/dom-image 等），可为 null
     * @return 上传成功返回地址与元数据；禁用、失败或服务端拒绝时返回 null
     */
    public Uploaded upload(byte[] content, String fileName, String mimeType, String displayName, String purpose) {
        if (!enabled) {
            return null;
        }
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("上传产物内容不能为空");
        }
        if (restClient == null) {
            initRestClient();
        }
        try {
            MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
            parts.add("file", new NamedByteArrayResource(content, fileName));
            if (mimeType != null && !mimeType.isBlank()) {
                parts.add("content_type", mimeType);
            }
            if (displayName != null && !displayName.isBlank()) {
                parts.add("name", displayName);
            }
            if (purpose != null && !purpose.isBlank()) {
                parts.add("purpose", purpose);
            }
            ResponseEntity<String> response = restClient.post()
                    .uri(uploadUrl)
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(parts)
                    .retrieve()
                    .toEntity(String.class);
            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                log.warn("产物上传返回非成功状态: url={}, status={}", uploadUrl, response.getStatusCode());
                return null;
            }
            JsonNode root = MAPPER.readTree(response.getBody());
            if (root.path("code").asInt(-1) != 0) {
                log.warn("产物上传被服务端拒绝: url={}, message={}", uploadUrl, root.path("message").asText(""));
                return null;
            }
            JsonNode data = root.path("data");
            String url = data.path("url").asText("");
            if (url.isEmpty()) {
                log.warn("产物上传响应缺少 url: {}", response.getBody());
                return null;
            }
            return new Uploaded(url,
                    data.path("file_name").asText(fileName),
                    data.path("sha256").asText(""),
                    data.path("size").asLong(content.length),
                    data.path("content_type").asText(mimeType == null ? "" : mimeType));
        } catch (Exception e) {
            log.warn("产物上传失败 url={}, fileName={}: {}", uploadUrl, fileName, describe(e));
            return null;
        }
    }

    private static String describe(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
    }

    /** 带文件名的字节资源：RestClient 靠 getFilename() 生成 multipart 的 filename 部分。 */
    private static final class NamedByteArrayResource extends ByteArrayResource {

        private final String fileName;

        NamedByteArrayResource(byte[] content, String fileName) {
            super(content);
            this.fileName = fileName;
        }

        @Override
        public String getFilename() {
            return fileName;
        }
    }
}