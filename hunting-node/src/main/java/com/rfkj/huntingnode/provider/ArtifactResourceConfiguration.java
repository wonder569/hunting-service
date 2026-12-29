package com.rfkj.huntingnode.provider;

import com.rfkj.huntingnode.runtime.artifact.ArtifactStore;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.modern.SyncResourceTemplateRegistration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;

/**
 * 节点本地产物资源模板 {@code hunting-artifact:///{fileName}} 的注册配置。
 *
 * <p>供服务端在上传失败或需要就地取材时通过 {@code resources/read} 拉取原始字节。
 * MODERN 协议下资源模板由自动配置从 {@link SyncResourceTemplateRegistration} Bean 收集，
 * 不再手工向服务端注册规格。</p>
 */
@Configuration(proxyBeanMethods = false)
public class ArtifactResourceConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ArtifactResourceConfiguration.class);

    /** 节点本地产物的 URI 模板，与 {@link ArtifactStore#localUri(String)} 生成的 URI 对应。 */
    private static final String ARTIFACT_URI_TEMPLATE = ArtifactStore.LOCAL_URI_SCHEME + ":///{fileName}";

    @Bean
    public List<SyncResourceTemplateRegistration> artifactResourceTemplate(ArtifactStore artifactStore) {
        McpSchema.ResourceTemplate template = McpSchema.ResourceTemplate
                .builder(ARTIFACT_URI_TEMPLATE, "hunting-node-artifact")
                .title("节点本地产物")
                .description("按内容寻址文件名读取节点本地缓存的截图/下载产物。"
                        + "工具返回的 uri 若是 http(s) 地址应优先直接访问，本模板用于上传失败时的兜底取件。")
                .build();
        log.info("已注册节点产物资源模板: {}", ARTIFACT_URI_TEMPLATE);
        // 现代自动配置按 List<SyncResourceTemplateRegistration> Bean 收集资源模板，单个注册对象不会被拾取
        return List.of(SyncResourceTemplateRegistration.of(template,
                (ctx, request) -> McpSyncResponse.result(readArtifact(artifactStore, request.uri()))));
    }

    /** 读取本地产物原始字节，以 base64 blob 返回；URI 非法或文件缺失按参数错误报错。 */
    private static McpSchema.ReadResourceResult readArtifact(ArtifactStore artifactStore, String uri) {
        String fileName = artifactStore.fileNameFromUri(uri);
        Path file = fileName == null ? null : artifactStore.resolve(fileName);
        if (file == null) {
            throw new McpException(McpSchema.ErrorCodes.INVALID_PARAMS, "Resource not found: " + uri);
        }
        try {
            long size = Files.size(file);
            if (size > artifactStore.maxBytes()) {
                throw new McpException(McpSchema.ErrorCodes.INVALID_PARAMS,
                        "产物超过单次读取上限: " + fileName + ", size=" + size);
            }
            String blob = Base64.getEncoder().encodeToString(Files.readAllBytes(file));
            return McpSchema.ReadResourceResult.builder(List.of(
                    McpSchema.BlobResourceContents.builder(uri, blob)
                            .mimeType(artifactStore.contentType(fileName))
                            .build())).build();
        } catch (McpException e) {
            throw e;
        } catch (Exception e) {
            throw new McpException(McpSchema.ErrorCodes.INTERNAL_ERROR,
                    "读取节点产物失败: " + fileName + ", " + rootMessage(e));
        }
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        return root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
    }
}
