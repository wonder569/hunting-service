package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.web.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 简历文件落盘与在线访问地址生成。
 *
 * <p>文件按内容 SHA-256 命名（{@code {sha256}.{ext}}），相同内容重复上传幂等复用；
 * 通过 {@code app.storage.resume-dir} 指定存储目录，通过 {@code app.storage.public-base-url}
 * 覆盖对外访问地址前缀，未配置时按当前请求上下文生成。</p>
 */
@Service
public class ResumeFileService {

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("pdf", "doc", "docx", "txt");
    private static final Pattern STORED_NAME = Pattern.compile("^[0-9a-f]{64}\\.(pdf|doc|docx|txt)$");

    private final Path resumeDir;
    private final String publicBaseUrl;
    private final long maxFileBytes;

    public ResumeFileService(
            @Value("${app.storage.resume-dir:${user.home}/.hunting-server/resumes}") String resumeDir,
            @Value("${app.storage.public-base-url:}") String publicBaseUrl,
            @Value("${app.storage.max-file-size-mb:20}") int maxFileSizeMb) {
        this.resumeDir = Path.of(resumeDir).toAbsolutePath().normalize();
        this.publicBaseUrl = publicBaseUrl == null ? "" : publicBaseUrl.trim();
        this.maxFileBytes = Math.max(1, maxFileSizeMb) * 1024L * 1024L;
    }

    public StoredResume store(MultipartFile file, String requestBaseUrl) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("简历文件不能为空");
        }
        String extension = resolveExtension(file.getOriginalFilename(), file.getContentType());
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new ApiException(500, "读取上传简历文件失败：" + e.getMessage());
        }
        if (content.length == 0) {
            throw ApiException.badRequest("简历文件不能为空");
        }
        if (content.length > maxFileBytes) {
            throw new ApiException(413, "简历文件超过大小限制 " + (maxFileBytes / 1024 / 1024) + "MB");
        }
        String sha256 = sha256(content);
        String storedName = sha256 + "." + extension;
        Path target = resumeDir.resolve(storedName).normalize();
        if (!target.startsWith(resumeDir)) {
            throw ApiException.badRequest("非法的简历文件名");
        }
        try {
            Files.createDirectories(resumeDir);
            if (!Files.isRegularFile(target)) {
                Path temp = Files.createTempFile(resumeDir, ".upload-", ".tmp");
                try {
                    Files.write(temp, content, StandardOpenOption.TRUNCATE_EXISTING);
                    try {
                        Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
                    } catch (AtomicMoveNotSupportedException e) {
                        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
        } catch (IOException e) {
            throw new ApiException(500, "保存简历文件失败：" + e.getMessage());
        }
        String base = publicBaseUrl.isEmpty() ? requestBaseUrl : publicBaseUrl;
        String url = stripTrailingSlash(base) + "/files/resumes/" + storedName;
        return new StoredResume(url, storedName, sha256, content.length, contentTypeForExtension(extension));
    }

    public Path resolve(String filename) {
        if (filename == null || !STORED_NAME.matcher(filename).matches()) {
            throw ApiException.notFound("简历文件不存在");
        }
        Path file = resumeDir.resolve(filename).normalize();
        if (!file.startsWith(resumeDir) || !Files.isRegularFile(file)) {
            throw ApiException.notFound("简历文件不存在");
        }
        return file;
    }

    public String contentType(String filename) {
        String lower = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pdf")) {
            return "application/pdf";
        }
        if (lower.endsWith(".docx")) {
            return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        }
        if (lower.endsWith(".doc")) {
            return "application/msword";
        }
        if (lower.endsWith(".txt")) {
            return "text/plain; charset=UTF-8";
        }
        return "application/octet-stream";
    }

    private static String resolveExtension(String originalFilename, String contentType) {
        String extension = "";
        if (originalFilename != null) {
            int dot = originalFilename.lastIndexOf('.');
            if (dot >= 0 && dot < originalFilename.length() - 1) {
                extension = originalFilename.substring(dot + 1).trim().toLowerCase(Locale.ROOT);
            }
        }
        if (extension.isEmpty() && contentType != null) {
            String type = contentType.toLowerCase(Locale.ROOT);
            if (type.contains("pdf")) {
                extension = "pdf";
            } else if (type.contains("wordprocessingml")) {
                extension = "docx";
            } else if (type.contains("msword")) {
                extension = "doc";
            } else if (type.contains("text/plain")) {
                extension = "txt";
            }
        }
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw ApiException.badRequest("仅支持 PDF/DOC/DOCX/TXT 简历文件");
        }
        return extension;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 算法不可用", e);
        }
    }

    private static String stripTrailingSlash(String value) {
        String normalized = value == null ? "" : value.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private static String contentTypeForExtension(String extension) {
        return switch (extension) {
            case "pdf" -> "application/pdf";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "doc" -> "application/msword";
            case "txt" -> "text/plain; charset=UTF-8";
            default -> "application/octet-stream";
        };
    }

    public record StoredResume(String url, String fileName, String sha256, long size, String contentType) {
    }
}
