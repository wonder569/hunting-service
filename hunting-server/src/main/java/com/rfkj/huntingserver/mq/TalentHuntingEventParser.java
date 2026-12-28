package com.rfkj.huntingserver.mq;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingserver.dto.HuntingCondition;
import java.time.Instant;

/** Preserve the complete envelope including unknown condition fields for future consumers. */
public class TalentHuntingEventParser {
    static final String REQUESTED = "talent.hunting.requested";
    static final String CANCELLED = "talent.hunting.cancelled";
    private final ObjectMapper mapper = new ObjectMapper();
    public record Event(JsonNode envelope, String eventId, String eventType, String source, int version,
                        Instant occurredAt, String taskId, String jdId, String ownerId,
                        String traceId, int recruitmentMax, Instant taskEndTime) { }
    public Event parse(byte[] body) {
        try {
            JsonNode root = mapper.readTree(body);
            if (root == null || !root.isObject()) throw new IllegalArgumentException("消息必须是 JSON 对象");
            String eventId = text(root, "event_id");
            String type = text(root, "event_type");
            String source = text(root, "source");
            if (!root.path("version").isIntegralNumber() || !root.path("version").canConvertToInt()
                    || root.path("version").intValue() != 1)
                throw new IllegalArgumentException("仅支持 version=1");
            Instant occurred = Instant.parse(text(root, "occurred_at"));
            JsonNode payload = root.path("payload");
            if (CANCELLED.equals(type)) {
                return new Event(root, eventId, type, source, 1, occurred, text(payload, "task_id"),
                        null, null, trace(root, payload, eventId), 0, null);
            }
            if (!REQUESTED.equals(type))
                return new Event(root, eventId, type, source, 1, occurred, null, null, null, null, 0, null);
            String task = text(payload, "task_id"), jd = text(payload, "jd_id"), owner = text(payload, "owner_id");
            JsonNode condition = payload.path("hunting_condition");
            if (!condition.isObject()) throw new IllegalArgumentException("hunting_condition 必须为对象");
            JsonNode metadata = condition.path("metaData");
            JsonNode count = metadata.path("recruitmentMax");
            if (!count.isIntegralNumber() || !count.canConvertToInt() || count.intValue() < 1)
                throw new IllegalArgumentException("metaData.recruitmentMax 必须为正整数");
            return new Event(root, eventId, type, source, 1, occurred, task, jd, owner,
                    trace(root, metadata, eventId), count.intValue(), HuntingCondition.from(payload).taskEndInstant());
        } catch (IllegalArgumentException e) { throw e; }
        catch (Exception e) { throw new IllegalArgumentException("消息 JSON 或 occurred_at 格式无效"); }
    }
    private String trace(JsonNode root, JsonNode fallback, String eventId) {
        String trace = root.path("trace_id").asText("").trim();
        if (trace.isEmpty() || "-".equals(trace)) trace = fallback.path("trace_id").asText("").trim();
        if (trace.isEmpty() || "-".equals(trace)) trace = eventId;
        if (trace.length() > 255) throw new IllegalArgumentException("trace_id 过长");
        return trace;
    }
    private String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isTextual() || value.asText().isBlank() || value.asText().length() > 255)
            throw new IllegalArgumentException(field + " 必须为非空字符串，最长255字符");
        return value.asText().trim();
    }
}
