package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.service.ArtifactService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 节点浏览器产物上传与在线访问接口。
 *
 * <p>上传返回的 {@code data.url} 是可直接访问的 HTTP 地址，节点把它作为 MCP
 * {@code resource_link} 的 uri 回给调用方，业务结果里只留引用，不留二进制。</p>
 *
 * <p><b>鉴权暂缓</b>：本控制器不校验 {@code X-API-Key}，下载路径也在 SecurityConfig 中放行。
 * 这是按当前需求刻意留空的口子——截图/聊天产物含候选人隐私，上线前必须补节点身份校验
 * 与下载访问控制，不要沿用简历接口的公开程度。</p>
 */
@RestController
public class ArtifactController {

    private final ArtifactService artifactService;

    public ArtifactController(ArtifactService artifactService) {
        this.artifactService = artifactService;
    }

    @PostMapping(value = "/internal/artifacts", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "name", required = false) String name,
            @RequestParam(value = "purpose", required = false) String purpose,
            @RequestParam(value = "content_type", required = false) String contentType) {
        String requestBaseUrl = ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString();
        ArtifactService.StoredArtifact stored = artifactService.store(file, contentType, requestBaseUrl);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("url", stored.url());
        data.put("file_name", stored.fileName());
        data.put("sha256", stored.sha256());
        data.put("size", stored.size());
        data.put("content_type", stored.contentType());
        if (name != null && !name.isBlank()) {
            data.put("name", name.trim());
        }
        if (purpose != null && !purpose.isBlank()) {
            data.put("purpose", purpose.trim());
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("message", "ok");
        body.put("data", data);
        return ResponseEntity.ok(body);
    }

    @GetMapping("/files/artifacts/{filename:.+}")
    public ResponseEntity<Resource> download(@PathVariable String filename) {
        Path file = artifactService.resolve(filename);
        String contentType = artifactService.contentType(filename);
        boolean inline = artifactService.isInlineType(filename);
        Resource resource = new FileSystemResource(file);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType))
                .contentLength(file.toFile().length())
                .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        (inline ? "inline" : "attachment") + "; filename=\"" + filename + "\"")
                .header("X-Content-Type-Options", "nosniff")
                .body(resource);
    }
}