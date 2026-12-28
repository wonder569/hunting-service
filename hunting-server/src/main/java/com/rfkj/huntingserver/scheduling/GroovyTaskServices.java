package com.rfkj.huntingserver.scheduling;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.rfkj.huntingserver.dto.CandidateUpsert;
import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.service.AccountQuotaService;
import com.rfkj.huntingserver.service.AccountService;
import com.rfkj.huntingserver.service.CandidateService;
import com.rfkj.huntingserver.service.ChannelService;
import com.rfkj.huntingserver.service.EdgeNodeService;
import com.rfkj.huntingserver.service.TaskService;
import com.rfkj.huntingserver.service.TaskQueueService;
import com.rfkj.huntingserver.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Groovy 定时任务可访问的服务门面。只暴露明确的服务，避免脚本直接操作全部 Spring Bean。
 *
 * <p>脚本典型用法：{@code ctxService.getAccountsCanUse()} 取还有道具的账号，
 * 逐个 {@code ctxService.updateAccountsChatProps(id, 1)} 扣减道具后，
 * 通过 {@code ctxService.getTaskQueue().enqueue(...)} 把执行段交给队列调度器，
 * 或直接用 {@code mcpClient}/{@code mcpClientManage} 同步调用节点工具。</p>
 *
 * <p>采集段脚本抓到候选人后调用 {@code ctxService.upsertCandidates([...])} 回流结果集，
 * 后续与上游 MQ 任务的匹配、抢占、回传都由服务端补齐任务负责，脚本不参与。</p>
 */
@Component
public class GroovyTaskServices {

    private static final Logger log = LoggerFactory.getLogger(GroovyTaskServices.class);

    private final ChannelService channels;
    private final AccountService accounts;
    private final EdgeNodeService edgeNodes;
    private final TaskService tasks;
    private final AccountQuotaService quota;
    private final TaskQueueService taskQueue;
    private final CandidateService candidates;

    /**
     * 专用于脚本 Map → DTO 的映射：脚本里多给字段是常态（渠道原始字段直接摊平传进来），
     * 不该因为一个未知字段让整条数据入库失败，所以这里不复用全局 ObjectMapper 的配置。
     */
    private final ObjectMapper mapper = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    public GroovyTaskServices(ChannelService channels,
                              AccountService accounts,
                              EdgeNodeService edgeNodes,
                              TaskService tasks,
                              AccountQuotaService quota,
                              TaskQueueService taskQueue,
                              CandidateService candidates) {
        this.channels = channels;
        this.accounts = accounts;
        this.edgeNodes = edgeNodes;
        this.tasks = tasks;
        this.quota = quota;
        this.taskQueue = taskQueue;
        this.candidates = candidates;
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

    /** 结果集入口：查询/释放候选人，抢占与回传由服务端补齐任务负责，脚本不直接抢占。 */
    public CandidateService getCandidates() {
        return this.candidates;
    }

    /**
     * 采集脚本回流候选人：直接给 Map，按 {@link CandidateUpsert} 的字段名赋值，
     * 免去脚本侧 import DTO。未知字段忽略，缺必填字段（candidateSource/candidateName）时抛异常。
     *
     * @return 落库后的候选人 ID
     */
    public Integer upsertCandidate(Map<String, Object> fields) {
        if (fields == null || fields.isEmpty()) {
            throw ApiException.badRequest("候选人数据不能为空");
        }
        CandidateUpsert input = mapper.convertValue(fields, CandidateUpsert.class);
        return candidates.upsert(input).getId();
    }

    /** 仅供聊天巡检脚本使用；普通采集 upsertCandidate(s) 不维护沟通状态。 */
    public Integer upsertChatInspectionCandidate(Map<String, Object> fields) {
        if (fields == null || fields.isEmpty()) {
            throw ApiException.badRequest("候选人数据不能为空");
        }
        return candidates.upsertFromChatInspection(mapper.convertValue(fields, CandidateUpsert.class)).getId();
    }

    /**
     * 批量回流：单条失败不影响其余记录（采集脚本一次翻页可能抓到几十条，
     * 其中一条脏数据不该让整批丢掉）。
     *
     * @return 成功落库条数
     */
    public int upsertCandidates(List<Map<String, Object>> rows) {
        if (rows == null) {
            return 0;
        }
        int ok = 0;
        for (Map<String, Object> row : rows) {
            try {
                upsertCandidate(row);
                ok++;
            } catch (RuntimeException e) {
                log.warn("候选人回流失败，已跳过: {}", e.getMessage());
            }
        }
        return ok;
    }
}