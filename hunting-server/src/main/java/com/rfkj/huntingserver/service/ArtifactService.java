package com.rfkj.huntingserver.service;

import com.rfkj.huntingcommon.utils.ContentAddressedFiles;
import com.rfkj.huntingserver.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 浏览器产物（截图、DOM 转图片、下载文件等）的服务端存储与在线访问地址生成。
 *
 * <p>与简历存储分开目录与白名单：简历只收 PDF/DOC/DOCX/TXT，产物还要收图片、表格、压缩包。
 * 落盘规则复用 {@link ContentAddressedFiles}（sha256 内容寻址 + 原子写入 + 路径穿越校验），
 * 相同内容重复上传幂等去重。</p>
 *
 * <p>产物必须比节点进程活得久：节点重启、浏览器池淘汰、节点换机都不该让已落库的引用失效，
 * 因此工具返回的 uri 一律指向本服务生成的 HTTP 地址，而不是节点本地路径。</p>
 *
 * <p>鉴权暂缓：上传与下载接口当前都不校验调用方身份，见 ArtifactController 与 SecurityConfig。
 * 截图与聊天巡检产物含候选人隐私，正式启用前必须补上节点 API Key 校验与下载访问控制。</p>
 */
@Service
public class ArtifactService {

    private static final Logger log = LoggerFactory.getLogger(ArtifactService.class);

    /** 默认放行图片/文档/表格/数据/压缩包；svg 与 html 不在内（inline 返回会成为同源 XSS 载体）。 */
    private static final String DEFAULT_ALLOWED_EXTENSIONS =
            "png,jpg,jpeg,webp,gif,bmp,pdf,doc,docx,xls,xlsx,txt,csv,json,zip,mp4,webm,mp3";

    private final Path artifactDir;
    private final String publicBaseUrl;
    private final String fallbackBaseUrl;
    private final long maxFileBytes;
    private final Set<String> allowedExtensions;
    private final long retentionMillis;

    public ArtifactService(
            @Value("${app.storage.artifact-dir:${user.home}/.hunting-server/artifacts}") String artifactDir,
            @Value("${app.storage.public-base-url:}") String publicBaseUrl,
            @Value("${server.port:18080}") int serverPort,
            @Value("${app.storage.artifact-max-file-size-mb:30}") int maxFileSizeMb,
            @Value("${app.storage.artifact-allowed-extensions:" + DEFAULT_ALLOWED_EXTENSIONS + "}") String allowedExtensions,
            @Value("${app.storage.artifact-retention-days:0}") int retentionDays) {
        this.artifactDir = Path.of(artifactDir).toAbsolutePath().normalize();
        this.publicBaseUrl = publicBaseUrl == null ? "" : publicBaseUrl.trim();
        this.fallbackBaseUrl = "http://127.0.0.1:" + serverPort;
        this.maxFileBytes = Math.max(1, maxFileSizeMb) * 1024L * 1024L;
        this.allowedExtensions = parseExtensions(allowedExtensions);
        this.retentionMillis = retentionDays <= 0 ? 0L : Duration.ofDays(retentionDays).toMillis();
    }

    /** 上传接口入口：从 multipart 取字节与原始文件名后落盘。 */
    public StoredArtifact store(MultipartFile file, String requestBaseUrl) {
        return store(file, null, requestBaseUrl);
    }

    /**
     * 上传接口入口（可显式指定 MIME）：节点回传下载文件时 multipart 自带类型常缺失或不准，
     * 显式传入的 {@code mimeTypeOverride} 优先于文件名扩展名与 multipart 类型。
     */
    public StoredArtifact store(MultipartFile file, String mimeTypeOverride, String requestBaseUrl) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("产物文件不能为空");
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new ApiException(500, "读取上传产物失败：" + e.getMessage());
        }
        String extension = resolveExtension(file.getOriginalFilename(), file.getContentType(), mimeTypeOverride);
        return storeBytes(content, extension, requestBaseUrl);
    }

    /**
     * 字节落盘入口：供上传接口与 MCP 内联二进制产物归集共用。
     *
     * @param extension 已确定的扩展名（不含点），必须在白名单内
     */
    public StoredArtifact storeBytes(byte[] content, String extension, String requestBaseUrl) {
        if (content == null || content.length == 0) {
            throw ApiException.badRequest("产物文件不能为空");
        }
        if (content.length > maxFileBytes) {
            throw new ApiException(413, "产物文件超过大小限制 " + (maxFileBytes / 1024 / 1024) + "MB");
        }
        String ext = ContentAddressedFiles.normalizeExtension(extension);
        if (!allowedExtensions.contains(ext)) {
            throw ApiException.badRequest("不支持的产物类型：." + ext + "，允许 " + allowedExtensions);
        }
        ContentAddressedFiles.Stored stored;
        try {
            stored = ContentAddressedFiles.store(artifactDir, content, ext);
        } catch (IOException e) {
            throw new ApiException(500, "保存产物文件失败：" + e.getMessage());
        }
        String base = publicBaseUrl.isEmpty() ? baseOrFallback(requestBaseUrl) : publicBaseUrl;
        String url = stripTrailingSlash(base) + "/files/artifacts/" + stored.fileName();
        return new StoredArtifact(url, stored.fileName(), stored.sha256(), stored.size(),
                ContentAddressedFiles.mimeForExtension(ext));
    }

    /**
     * 内联二进制归集：MIME 未知或扩展名不在白名单时抛 ApiException，
     * 由调用方决定是降级为"仅记录元数据"还是报错。
     */
    public StoredArtifact storeInline(byte[] content, String mimeType) {
        String extension = ContentAddressedFiles.extensionForMime(mimeType);
        if (extension.isEmpty()) {
            throw ApiException.badRequest("无法识别内联产物的 MIME 类型：" + mimeType);
        }
        return storeBytes(content, extension, null);
    }

    public Path resolve(String filename) {
        Path file = ContentAddressedFiles.resolve(artifactDir, filename);
        if (file == null) {
            throw ApiException.notFound("产物文件不存在");
        }
        return file;
    }

    public String contentType(String filename) {
        String lower = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        return ContentAddressedFiles.mimeForExtension(dot < 0 ? "" : lower.substring(dot + 1));
    }

    /**
     * 是否以 inline 方式返回：只有图片与 PDF 适合浏览器内嵌预览，
     * 其余类型一律 attachment，避免同源渲染带来的脚本执行风险。
     */
    public boolean isInlineType(String filename) {
        String mime = ContentAddressedFiles.baseMime(contentType(filename));
        return mime.startsWith("image/") || mime.equals("application/pdf");
    }

    public Path getArtifactDir() {
        return artifactDir;
    }

    /**
     * 按保留期清理过期产物（retention-days <= 0 时不清理）。
     * 以文件最后修改时间为准；内容寻址存储没有引用计数，清理会让旧任务结果里的链接失效，
     * 因此默认关闭，需要时再按业务保留策略开启。
     */
    @Scheduled(fixedDelayString = "${app.storage.artifact-purge-interval-ms:3600000}",
            initialDelayString = "${app.storage.artifact-purge-interval-ms:3600000}")
    public void purgeExpired() {
        if (retentionMillis <= 0 || !Files.isDirectory(artifactDir)) {
            return;
        }
        Instant cutoff = Instant.now().minusMillis(retentionMillis);
        int removed = 0;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(artifactDir)) {
            for (Path file : stream) {
                String name = file.getFileName().toString();
                if (!ContentAddressedFiles.isStoredName(name) || !Files.isRegularFile(file)) {
                    continue;
                }
                try {
                    if (Files.getLastModifiedTime(file).toInstant().isBefore(cutoff)) {
                        Files.deleteIfExists(file);
                        removed++;
                    }
                } catch (IOException e) {
                    log.debug("清理产物失败 file={}: {}", name, e.getMessage());
                }
            }
        } catch (IOException e) {
            log.warn("扫描产物目录失败 dir={}: {}", artifactDir, e.getMessage());
        }
        if (removed > 0) {
            log.info("已清理过期产物 {} 个，保留期 {} 天", removed, retentionMillis / 86400000L);
        }
    }

    private String baseOrFallback(String requestBaseUrl) {
        String raw = requestBaseUrl == null ? "" : requestBaseUrl.trim();
        return raw.isEmpty() ? fallbackBaseUrl : raw;
    }

    private String resolveExtension(String originalFilename, String contentType, String mimeTypeOverride) {
        String extension = "";
        if (mimeTypeOverride != null && !mimeTypeOverride.isBlank()) {
            extension = ContentAddressedFiles.extensionForMime(mimeTypeOverride);
        }
        if (extension.isEmpty() && originalFilename != null) {
            int dot = originalFilename.lastIndexOf('.');
            if (dot >= 0 && dot < originalFilename.length() - 1) {
                extension = originalFilename.substring(dot + 1).trim().toLowerCase(Locale.ROOT);
            }
        }
        if (extension.isEmpty()) {
            extension = ContentAddressedFiles.extensionForMime(contentType);
        }
        if (extension.isEmpty()) {
            throw ApiException.badRequest("无法确定产物扩展名，请提供带扩展名的文件名或 content_type");
        }
        return extension;
    }

    private static Set<String> parseExtensions(String raw) {
        String value = raw == null ? "" : raw;
        Set<String> parsed = Arrays.stream(value.split(","))
                .map(item -> item.trim().toLowerCase(Locale.ROOT))
                .filter(item -> !item.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return parsed.isEmpty() ? Set.of("png") : Set.copyOf(parsed);
    }

    private static String stripTrailingSlash(String value) {
        String normalized = value == null ? "" : value.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    public record StoredArtifact(String url, String fileName, String sha256, long size, String contentType) {
    }
}