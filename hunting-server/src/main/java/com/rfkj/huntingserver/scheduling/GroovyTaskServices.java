package com.rfkj.huntingserver.scheduling;

import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.service.AccountService;
import com.rfkj.huntingserver.service.ChannelService;
import com.rfkj.huntingserver.service.EdgeNodeService;
import com.rfkj.huntingserver.service.TaskService;
import org.springframework.stereotype.Component;
import java.util.List;

/**
 * Groovy 定时任务可访问的服务门面。只暴露明确的服务，避免脚本直接操作全部 Spring Bean。
 * 后续新增任务调度/巡检服务时，再在这里加入对应服务。
 */
@Component
public class GroovyTaskServices {
    private final ChannelService channels;
    private final AccountService accounts;
    private final EdgeNodeService edgeNodes;
    private final TaskService tasks;

    // 获取还有道具的账号
    public List<Account> getAccountsCanUse() {
        return null;
    }

    // 消费一个账号的道具
    public List<EdgeNode> updateAccountsChatProps(Integer accountId, Integer chatPropsNum) {
        return null;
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

    public GroovyTaskServices(ChannelService channels, AccountService accounts, EdgeNodeService edgeNodes, TaskService tasks) {
        this.channels = channels;
        this.accounts = accounts;
        this.edgeNodes = edgeNodes;
        this.tasks = tasks;
    }
}
