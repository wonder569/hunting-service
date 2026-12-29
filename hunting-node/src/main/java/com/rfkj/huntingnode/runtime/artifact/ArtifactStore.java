package com.rfkj.huntingnode.runtime.artifact;

import com.rfkj.huntingcommon.utils.ContentAddressedFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 节点本地产物缓存：内容寻址落盘 + 下载临时目录 + MCP 资源 URI 规则。
 *
 * <p>产物先落本地再上传服务端。本地副本有两个用途：上传失败时产物不至于丢失，
 * 以及作为节点 MCP {@code resources/read} 的数据源（URI 形如
 * {@code hunting-artifact:///{sha256}.{ext}}）。</p>
 *
 * <p>工具结果里对外暴露的 uri 一律是服务端上传后返回的 HTTP 地址——它比节点进程活得久，
 * 节点重启、池淘汰、换机都不会让已落库的引用失效。本地 URI 只作为 {@code _meta.node_uri}
 * 补充，供能直连节点的 MCP 客户端按需读取。</p>
 */
@Component
public class ArtifactStore {

    /** 节点本地资源 URI 的 scheme，与服务端 HTTP 地址区分开。 */
    public static final String LOCAL_URI_SCHEME = "hunting-artifact";

    @Value("${hunting.artifacts.local-dir:${user.home}/.hunting/artifacts}")
    private String localDir = System.getProperty("user.home") + "/.hunting/artifacts";

    @Value("${hunting.artifacts.max-size-mb:30}")
    private int maxSizeMb = 30;

    /** 落盘结果：本地路径、文件名、摘要、字节数与本地 MCP URI。 */
    public record LocalArtifact(Path path, String fileName, String sha256, long size, String localUri) {
    }

    public Path root() {
        return Path.of(localDir).toAbsolutePath().normalize();
    }

    public Path downloadsRoot() {
        return root().resolve("downloads");
    }

    public long maxBytes() {
        return Math.max(1, maxSizeMb) * 1024L * 1024L;
    }

    /**
     * 内容寻址落盘：同摘要文件已存在时直接复用。超过大小上限抛 IllegalArgumentException，
     * 由调用方决定是报错还是降级。
     */
    public LocalArtifact store(byte[] content, String extension) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("产物内容不能为空");
        }
        if (content.length > maxBytes()) {
            throw new IllegalArgumentException("产物超过大小限制 " + maxSizeMb + "MB：" + content.length + " 字节");
        }
        try {
            ContentAddressedFiles.Stored stored = ContentAddressedFiles.store(root(), content, extension);
            return new LocalArtifact(stored.path(), stored.fileName(), stored.sha256(), stored.size(),
                    localUri(stored.fileName()));
        } catch (IOException e) {
            throw new IllegalStateException("产物落盘失败: " + e.getMessage(), e);
        }
    }

    /** 按文件名定位本地产物；非法或不存在返回 null。 */
    public Path resolve(String fileName) {
        return ContentAddressedFiles.resolve(root(), fileName);
    }

    public String contentType(String fileName) {
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        return ContentAddressedFiles.mimeForExtension(dot < 0 ? "" : lower.substring(dot + 1));
    }

    public String localUri(String fileName) {
        return LOCAL_URI_SCHEME + ":///" + fileName;
    }

    /** 从本地资源 URI 反解文件名；不是本 scheme 或文件名非法时返回 null。 */
    public String fileNameFromUri(String uri) {
        if (uri == null) return null;
        String prefix = LOCAL_URI_SCHEME + ":///";
        String raw = uri.trim();
        if (!raw.startsWith(prefix)) return null;
        String fileName = raw.substring(prefix.length());
        return ContentAddressedFiles.isStoredName(fileName) ? fileName : null;
    }

    /** 本次下载独占的空目录，避免 Chrome 对同名文件追加 " (1)" 导致定位错文件。 */
    public Path newDownloadDir() {
        Path dir = downloadsRoot().resolve(UUID.randomUUID().toString());
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new IllegalStateException("创建下载目录失败: " + dir + " - " + e.getMessage(), e);
        }
        return dir;
    }

    /**
     * 清理一次下载临时目录：产物已复制进内容寻址缓存后，临时副本没有保留价值。
     * 只删 downloadsRoot 内的目录，且只删空目录与其中的普通文件，不碰缓存本体。
     */
    public void cleanupDownloadDir(Path file) {
        if (file == null) return;
        Path parent = file.toAbsolutePath().normalize().getParent();
        Path downloads = downloadsRoot();
        if (parent == null || !parent.startsWith(downloads) || parent.equals(downloads)) return;
        try {
            Files.deleteIfExists(file);
            try (var stream = Files.newDirectoryStream(parent)) {
                if (!stream.iterator().hasNext()) {
                    Files.deleteIfExists(parent);
                }
            }
        } catch (IOException e) {
            // 清理失败不影响主流程，最多留一个空目录
        }
    }

    /** 静态默认实例：用于非 Spring 构造场景（如单元测试与 BrowserOperate 的旧构造重载）。 */
    public static ArtifactStore defaults() {
        return new ArtifactStore();
    }
}