package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.service.ResumeFileService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 节点简历文件上传与在线访问接口。
 *
 * <p>上传接口使用节点 API Key（{@code X-API-Key}）鉴权；返回的 {@code data.url}
 * 为可直接访问的 HTTP 地址。</p>
 */
@RestController
public class ResumeFileController {

    private final ResumeFileService resumeFileService;
    private final EdgeNodeRepo edgeNodeRepo;

    public ResumeFileController(ResumeFileService resumeFileService, EdgeNodeRepo edgeNodeRepo) {
        this.resumeFileService = resumeFileService;
        this.edgeNodeRepo = edgeNodeRepo;
    }

    @PostMapping(value = "/internal/resume-files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> upload(
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "source", required = false) String source,
            @RequestParam(value = "external_id", required = false) String externalId,
            @RequestParam(value = "name", required = false) String name,
            @RequestParam(value = "source_url", required = false) String sourceUrl) {
        if (apiKey == null || apiKey.isBlank() || !edgeNodeRepo.existsByApiKey(apiKey.trim())) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("code", HttpStatus.UNAUTHORIZED.value());
            body.put("message", "invalid api key");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(body);
        }
        String requestBaseUrl = ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString();
        ResumeFileService.StoredResume stored = resumeFileService.store(file, requestBaseUrl);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("url", stored.url());
        data.put("file_name", stored.fileName());
        data.put("sha256", stored.sha256());
        data.put("size", stored.size());
        data.put("content_type", stored.contentType());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("message", "ok");
        body.put("data", data);
        return ResponseEntity.ok(body);
    }

    @GetMapping("/files/resumes/{filename:.+}")
    public ResponseEntity<Resource> download(@PathVariable String filename) {
        Path file = resumeFileService.resolve(filename);
        String contentType = resumeFileService.contentType(filename);
        Resource resource = new FileSystemResource(file);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType))
                .contentLength(file.toFile().length())
                .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic())
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + filename + "\"")
                .body(resource);
    }
}
