package com.rfkj.huntingserver.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.web.ApiException;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * DOM 探针自动探活：根据账号与渠道，驱动目标节点执行 {@code dom-probe} 工具，
 * 把得到的精简 DOM 快照交给 AI 生成链路，免去手工填快照。
 *
 * <p>链路：查 Account/Channel 拿账号渠道 → 经 {@link NodeInspectorService} 发
 * {@code tools/call dom-probe} → 解析响应里的结构化快照 JSON → 返回给调用方（供喂给 AI）。</p>
 */
@Service
public class DomProbeService {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AccountRepo accounts;
    private final ChannelRepo channels;
    private final NodeInspectorService inspector;

    public DomProbeService(AccountRepo accounts, ChannelRepo channels, NodeInspectorService inspector) {
        this.accounts = accounts;
        this.channels = channels;
        this.inspector = inspector;
    }

    /**
     * 探活：按 accountId（优先）或 accountNumber 定位账号，用其关联渠道打开页面并返回精简 DOM 快照。
     *
     * @param nodeId   目标节点
     * @param accountId 账号主键，null 时回退用 accountNumber
     * @param accountNumber 账号手机号，accountId 为空时使用
     * @param action   探针动作：snapshot / query / inspect
     * @param selector query 的选择器或 snapshot 的根选择器
     * @param x        inspect 的视口横坐标
     * @param y        inspect 的视口纵坐标
     */
    public Map<String, Object> probe(Integer nodeId, Integer accountId, String accountNumber,
                                     String action, String selector, Double x, Double y) {
        if (nodeId == null || nodeId <= 0) {
            throw ApiException.badRequest("nodeId 必须是正整数");
        }
        Account account = resolveAccount(accountId, accountNumber);
        String channelUrl = resolveChannelUrl(account);
        if (channelUrl == null) {
            throw ApiException.badRequest("账号未关联渠道，或渠道未配置 URL");
        }
        String act = action == null || action.isBlank() ? "snapshot" : action.trim().toLowerCase();

        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("account", account.getAccountNumber());
        arguments.put("channel", channelUrl);
        arguments.put("action", act);
        if (selector != null && !selector.isBlank()) arguments.put("selector", selector.trim());
        if (x != null) arguments.put("x", x);
        if (y != null) arguments.put("y", y);

        Map<String, Object> input = new LinkedHashMap<>();
        input.put("method", "tools/call");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", "dom-probe");
        params.put("arguments", arguments);
        input.put("params", params);
        input.put("capabilities", Map.of());

        NodeInspectorService.InspectorResult result = inspector.request(nodeId, input);
        return Map.of(
                "action", act,
                "snapshot", extractSnapshot(result.response()),
                "raw", result.response());
    }

    /** 从 InspectorResult 的 response Map 里取探针结果（content 首段 TextContent 的 JSON 文本）。 */
    private Object extractSnapshot(Map<String, Object> response) {
        if (response == null) return null;
        Object result = response.get("result");
        if (!(result instanceof Map<?, ?> resultMap)) return response;
        Object content = resultMap.get("content");
        if (!(content instanceof java.util.List<?> list) || list.isEmpty()) return resultMap;
        Object first = list.get(0);
        String text = null;
        if (first instanceof Map<?, ?> firstMap) {
            Object textObj = firstMap.get("text");
            if (textObj != null) text = textObj.toString();
        }
        if (text == null) return resultMap;
        try {
            JsonNode node = MAPPER.readTree(text);
            return MAPPER.convertValue(node, Object.class);
        } catch (Exception ignored) {
            return text;
        }
    }

    private Account resolveAccount(Integer accountId, String accountNumber) {
        if (accountId != null) {
            return accounts.findById(accountId)
                    .orElseThrow(() -> ApiException.notFound("账号不存在，可能已被删除"));
        }
        if (accountNumber == null || accountNumber.isBlank()) {
            throw ApiException.badRequest("请提供 accountId 或 accountNumber");
        }
        return accounts.findByAccountNumberOrderByIdAsc(accountNumber.trim()).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("账号不存在：" + accountNumber));
    }

    private String resolveChannelUrl(Account account) {
        if (account.getRelateChannel() == null) return null;
        return channels.findById(account.getRelateChannel())
                .map(Channel::getChannelUrl)
                .orElse(null);
    }
}
