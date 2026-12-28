package com.rfkj.huntingserver.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * MQ 寻人请求里的 {@code payload.hunting_condition}，字段固定。
 *
 * <p>解析对缺失与 null 一律宽容（样例里 ageMin/ageMax/salaryMin/salaryMax/taskEndTime 都可能为 null），
 * 因为条件为空意味着「该维度不参与过滤」，而不是「解析失败」。只有 {@code metaData.recruitmentMax}
 * 由 {@link com.rfkj.huntingserver.mq.TalentHuntingEventParser} 强校验，这里不重复校验。</p>
 *
 * <p>{@code engageWork} 与 {@code metaData.requirements} 是长文本（JD 职责与原文），
 * 不参与 SQL 匹配，只作为画像抽取的上下文与人工排查依据。</p>
 */
public record HuntingCondition(
        Integer ageMin,
        Integer ageMax,
        String gender,
        List<String> skills,
        List<String> industry,
        List<String> location,
        List<String> education,
        List<String> jobNature,
        Integer salaryMin,
        Integer salaryMax,
        List<String> engageWork,
        List<String> schoolType,
        Integer workYearMin,
        Integer workYearMax,
        List<String> expectedWork,
        List<String> jobSearchStatus,
        String metaTraceId,
        LocalDate taskStartTime,
        LocalDate taskEndTime,
        String requirements,
        Integer recruitmentMax) {

    /** 从 MQ envelope 的 payload 节点解析；payload 缺失时返回全空条件。 */
    public static HuntingCondition from(JsonNode payload) {
        JsonNode node = payload == null ? null : payload.path("hunting_condition");
        if (node == null || !node.isObject()) {
            return empty();
        }
        JsonNode meta = node.path("metaData");
        return new HuntingCondition(
                integer(node, "ageMin"),
                integer(node, "ageMax"),
                text(node, "gender"),
                strings(node, "skills"),
                strings(node, "industry"),
                strings(node, "location"),
                strings(node, "education"),
                strings(node, "jobNature"),
                integer(node, "salaryMin"),
                integer(node, "salaryMax"),
                strings(node, "engageWork"),
                strings(node, "schoolType"),
                integer(node, "workYearMin"),
                integer(node, "workYearMax"),
                strings(node, "expectedWork"),
                strings(node, "jobSearchStatus"),
                text(meta, "trace_id"),
                date(meta, "taskStartTime"),
                date(meta, "taskEndTime"),
                text(meta, "requirements"),
                integer(meta, "recruitmentMax"));
    }

    public static HuntingCondition empty() {
        return new HuntingCondition(null, null, null, List.of(), List.of(), List.of(), List.of(), List.of(),
                null, null, List.of(), List.of(), null, null, List.of(), List.of(),
                null, null, null, null, null);
    }

    /** taskEndTime 转 Instant（按系统时区当天零点）；为空表示不设截止时间。 */
    public Instant taskEndInstant() {
        return taskEndTime == null ? null : taskEndTime.atStartOfDay(ZoneId.systemDefault()).toInstant();
    }

    /** 是否携带任何可用于硬过滤的条件；全空时匹配直接降到最低级别。 */
    public boolean hasAnyCriteria() {
        return ageMin != null || ageMax != null || gender != null || salaryMin != null || salaryMax != null
                || workYearMin != null || workYearMax != null
                || !skills.isEmpty() || !industry.isEmpty() || !education.isEmpty() || !jobNature.isEmpty()
                || !schoolType.isEmpty() || !expectedWork.isEmpty() || !jobSearchStatus.isEmpty();
    }

    private static Integer integer(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isTextual()) {
            return null;
        }
        String text = value.asText().trim();
        return text.isEmpty() ? null : text;
    }

    private static LocalDate date(JsonNode node, String field) {
        String value = text(node, field);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value.length() > 10 ? value.substring(0, 10) : value);
        } catch (RuntimeException e) {
            // 平台给的是自由格式日期，解析不了就当作「未设置」，不让整条消息被拒。
            return null;
        }
    }

    private static List<String> strings(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isArray()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (JsonNode item : value) {
            if (item.isTextual()) {
                String text = item.asText().trim();
                if (!text.isEmpty()) {
                    result.add(text);
                }
            }
        }
        return List.copyOf(result);
    }
}
