package com.rfkj.huntingserver.mcpclient;

import io.modelcontextprotocol.modern.client.McpSyncClient;
import org.springframework.stereotype.Component;

/**
 * 兼容既有 Groovy 脚本的 {@code mcpClientManage.borrow(account, channel)} 写法。
 *
 * <p>连接由 {@link McpClient} 按节点池化复用，因此 {@link McpLease#close()} 只表示
 * 「本次借用结束」，不会销毁连接；脚本可以继续用 try-with-resources 结构而无需改写。</p>
 */
@Component
public class McpClientManage {

    private final McpClient clients;

    public McpClientManage(McpClient clients) {
        this.clients = clients;
    }

    /** 借出账号 + 渠道对应节点的客户端。 */
    public McpLease borrow(String account, String channel) {
        return new McpLease(clients.getClient(account, channel));
    }

    /** 借用凭证：持有池化客户端，close 为无操作（连接不随借用结束而关闭）。 */
    public static final class McpLease implements AutoCloseable {

        private final McpSyncClient client;

        McpLease(McpSyncClient client) {
            this.client = client;
        }

        public McpSyncClient client() {
            return client;
        }

        @Override
        public void close() {
            // 池化连接由 McpClient 统一管理生命周期，这里不关闭
        }
    }
}