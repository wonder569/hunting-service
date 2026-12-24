package com.rfkj.huntingserver.scheduling;

import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.service.AccountQuotaService;
import com.rfkj.huntingserver.service.AccountService;
import com.rfkj.huntingserver.service.ChannelService;
import com.rfkj.huntingserver.service.EdgeNodeService;
import com.rfkj.huntingserver.service.TaskService;
import com.rfkj.huntingserver.service.TaskQueueService;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Groovy 定时任务可访问的服务门面。只暴露明确的服务，避免脚本直接操作全部 Spring Bean。
 *
 * <p>脚本典型用法：{@code ctxService.getAccountsCanUse()} 取还有道具的账号，
 * 逐个 {@code ctxService.updateAccountsChatProps(id, 1)} 扣减道具后，
 * 通过 {@code ctxService.getTaskQueue().enqueue(...)} 把执行段交给队列调度器，
 * 或直接用 {@code mcpClient}/{@code mcpClientManage} 同步调用节点工具。</p>
 */
@Component
public class GroovyTaskServices {

    private final ChannelService channels;
    private final AccountService accounts;
    private final EdgeNodeService edgeNodes;
    private final TaskService tasks;
    private final AccountQuotaService quota;
    private final TaskQueueService taskQueue;

    public GroovyTaskServices(ChannelService channels,
                              AccountService accounts,
                              EdgeNodeService edgeNodes,
                              TaskService tasks,
                              AccountQuotaService quota,
                              TaskQueueService taskQueue) {
        this.channels = channels;
        this.accounts = accounts;
        this.edgeNodes = edgeNodes;
        this.tasks = tasks;
        this.quota = quota;
        this.taskQueue = taskQueue;
    }

    /** 获取还有聊天道具的账号（chatProps &gt; 0，null 视为无道具）。 */
    public List<Account> getAccountsCanUse() {
        return quota.findUsable();
    }

    /** 获取指定渠道下还有聊天道具的账号。 */
    public List<Account> getAccountsCanUse(Integer channelId) {
        return quota.findUsable(channelId);
    }

    /**
     * 消费一个账号的道具：原子扣减，余量不足时抛异常（不会扣成负数）。
     *
     * @return 扣减后的账号记录
     */
    public Account updateAccountsChatProps(Integer accountId, Integer chatPropsNum) {
        return quota.consume(accountId, chatPropsNum);
    }

    /** 回补道具：节点执行失败时退还已扣减的数量。 */
    public Account restoreAccountsChatProps(Integer accountId, Integer chatPropsNum) {
        return quota.restore(accountId, chatPropsNum);
    }

    public ChannelService getChannels() {
        return this.channels;
    }

    public AccountService getAccounts() {
        return this.accounts;
    }

    public EdgeNodeService getEdgeNodes() {
        return this.edgeNodes;
    }

    public TaskService getTasks() {
        return this.tasks;
    }

    /** 任务队列入口：脚本把「渠道 + 工具 + 参数」入队，由 TaskDispatcher 选择空闲账号/节点执行。 */
    public TaskQueueService getTaskQueue() {
        return this.taskQueue;
    }
}