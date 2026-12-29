package com.rfkj.huntingnode.runtime.artifact;

import com.rfkj.huntingcommon.utils.ContentAddressedFiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 脚本侧产物入口（Groovy 绑定名 {@code artifacts}）：把截图/下载文件等二进制变成
 * "先落本地缓存、再上传服务端、最后只返回引用"的描述符。
 *
 * <p>脚本用法：
 * <pre>{@code
 * def png = op.screenshot()
 * def shot = artifacts.upload(png, 'image/png', '候选人列表截图')
 * return [code: 200, ok: true, artifacts: [shot]]
 * }</pre>
 * 返回的 Map 放进结果的 {@code artifacts} 数组后，节点会把它转成 MCP {@code resource_link}，
 * 业务 JSON 里不再出现二进制。</p>
 *
 * <p>上传失败时 {@code uploaded=false}、{@code uri} 退回节点本地资源 URI，产物不丢，
 * 但只有能直连节点的客户端才读得到——调用方应据此判断是否需要重试。</p>
 */
@Component
public class ArtifactManage {

    private static final Logger log = LoggerFactory.getLogger(ArtifactManage.class);

    private final ArtifactStore store;
    private final ArtifactUploader uploader;

    public ArtifactManage(ArtifactStore store, ArtifactUploader uploader) {
        this.store = store;
        this.uploader = uploader;
    }

    /** 上传字节产物，用途默认 {@code artifact}。 */
    public Map<String, Object> upload(byte[] content, String mimeType, String name) {
        return upload(content, mimeType, name, "artifact");
    }

    /**
     * 上传字节产物。
     *
     * @param mimeType MIME 类型，决定扩展名；未知时可传 null 并由 name 的扩展名兜底
     * @param name     业务可读名称，可带扩展名
     * @param purpose  用途标记，如 screenshot / dom-image / download
     */
    public Map<String, Object> upload(byte[] content, String mimeType, String name, String purpose) {
        String extension = resolveExtension(mimeType, name);
        return persistAndUpload(content, extension, mimeType, name, purpose);
    }

    /** 上传 base64 产物（脚本里已经拿到 base64 字符串时用，省一次编解码）。 */
    public Map<String, Object> uploadBase64(String base64, String mimeType, String name) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalArgumentException("base64 产物内容不能为空");
        }
        byte[] content;
        try {
            content = Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("产物 base64 解码失败: " + e.getMessage(), e);
        }
        return upload(content, mimeType, name);
    }

    /**
     * 上传本地文件产物，典型场景是 {@code op.downloadByClick(...)} 返回的下载文件。
     * mimeType 传 null 时按文件扩展名推断。上传并落缓存后清理下载临时目录。
     */
    public Map<String, Object> uploadFile(String path, String mimeType, String name) {
        if (path == null || path.isBlank()) {
            throw new IllegalArgumentException("产物文件路径不能为空");
        }
        Path file = Path.of(path.trim()).toAbsolutePath().normalize();
        if (!Files.isRegularFile(file)) {
            throw new IllegalArgumentException("产物文件不存在: " + file);
        }
        String fileNameHint = file.getFileName().toString();
        String effectiveMime = mimeType == null || mimeType.isBlank()
                ? ContentAddressedFiles.mimeForExtension(extensionOf(fileNameHint))
                : mimeType;
        String extension = resolveExtension(effectiveMime, fileNameHint);
        byte[] content;
        try {
            content = Files.readAllBytes(file);
        } catch (IOException e) {
            throw new IllegalStateException("读取产物文件失败: " + file + " - " + e.getMessage(), e);
        }
        Map<String, Object> descriptor =
                persistAndUpload(content, extension, effectiveMime,
                        name == null || name.isBlank() ? fileNameHint : name, "download");
        store.cleanupDownloadDir(file);
        return descriptor;
    }

    /** 只落本地缓存不上传：调试或明确不需要跨机器访问时用。 */
    public Map<String, Object> storeLocal(byte[] content, String mimeType, String name) {
        String extension = resolveExtension(mimeType, name);
        ArtifactStore.LocalArtifact local = store.store(content, extension);
        return descriptor(local, null, mimeType, name, "artifact");
    }

    private Map<String, Object> persistAndUpload(byte[] content, String extension,
                                                 String mimeType, String name, String purpose) {
        ArtifactStore.LocalArtifact local = store.store(content, extension);
        String effectiveMime = mimeType == null || mimeType.isBlank()
                ? ContentAddressedFiles.mimeForExtension(extension)
                : mimeType;
        ArtifactUploader.Uploaded uploaded =
                uploader.upload(content, local.fileName(), effectiveMime, name, purpose);
        if (uploaded == null) {
            log.warn("产物未能上传服务端，仅保留本地引用: fileName={}, purpose={}", local.fileName(), purpose);
        }
        return descriptor(local, uploaded, effectiveMime, name, purpose);
    }

    private Map<String, Object> descriptor(ArtifactStore.LocalArtifact local, ArtifactUploader.Uploaded uploaded,
                                           String mimeType, String name, String purpose) {
        Map<String, Object> item = new LinkedHashMap<>();
        // uri 优先用服务端地址：它比节点进程活得久，节点重启/换机不会让已落库的引用失效
        item.put("uri", uploaded != null ? uploaded.url() : local.localUri());
        item.put("node_uri", local.localUri());
        item.put("file_name", uploaded != null ? uploaded.fileName() : local.fileName());
        item.put("name", name == null || name.isBlank() ? local.fileName() : name);
        item.put("mime_type", uploaded != null && uploaded.contentType() != null && !uploaded.contentType().isBlank()
                ? uploaded.contentType() : mimeType);
        item.put("size", uploaded != null ? uploaded.size() : local.size());
        item.put("sha256", uploaded != null && !uploaded.sha256().isBlank() ? uploaded.sha256() : local.sha256());
        item.put("purpose", purpose);
        item.put("uploaded", uploaded != null);
        return item;
    }

    /** 扩展名解析：MIME 优先，其次文件名后缀；都拿不到就报错，不猜一个类型糊弄过去。 */
    private static String resolveExtension(String mimeType, String nameHint) {
        String extension = ContentAddressedFiles.extensionForMime(mimeType);
        if (extension.isEmpty()) {
            extension = extensionOf(nameHint);
        }
        if (extension.isEmpty()) {
            throw new IllegalArgumentException("无法确定产物类型：mime=" + mimeType + ", name=" + nameHint);
        }
        try {
            return ContentAddressedFiles.normalizeExtension(extension);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("无法确定产物类型：mime=" + mimeType + ", name=" + nameHint, e);
        }
    }

    private static String extensionOf(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "";
        }
        String name = Path.of(fileName.trim()).getFileName().toString();
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}