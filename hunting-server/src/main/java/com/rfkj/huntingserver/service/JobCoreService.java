package com.rfkj.huntingserver.service;


import com.rfkj.huntingserver.dto.JobMetaData;
import com.rfkj.huntingserver.utils.MapUtil;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class JobCoreService {
    private final EntityManager entityManager;
    private final ObjectMapper objectMapper;

    public JobCoreService(EntityManager entityManager, ObjectMapper objectMapper) {
        this.entityManager = entityManager;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public Map<String, String> createTask(JobMetaData channelAccount, String idempotencyKey) {
        String sql = """
                insert into t_task (params_payload, task_id, task_type, task_status, idempotency_key)
                values (:params, :taskId, :taskType, :taskStatus, :idempotencyKey)
                on duplicate key update id = id
                """;
        String jsonString = objectMapper.writeValueAsString(channelAccount);
        entityManager.createNativeQuery(sql)
                .setParameter("params", jsonString)
                .setParameter("taskId", idempotencyKey)
                .setParameter("taskType", "CHAT")
                .setParameter("taskStatus", "PENDING")
                .setParameter("idempotencyKey", idempotencyKey)
                .executeUpdate();

        Map<String, String> task = new HashMap<>();
        task.put("taskId", idempotencyKey);
        task.putAll(MapUtil.objectToMap(channelAccount));
        return task;
    }

    @Transactional
    public void updateTaskResult(String taskId, Map<String, Object> result) {
        if (taskId == null || taskId.isBlank()) {
            throw new IllegalArgumentException("taskId must not be blank");
        }
        String sql = """
                update t_task
                set result_payload = :resultPayload,
                    task_status = :taskStatus
                where task_id = :taskId
                """;
        String resultJson = objectMapper.writeValueAsString(result);
        int updated = entityManager.createNativeQuery(sql)
                .setParameter("resultPayload", resultJson)
                .setParameter("taskStatus", "SUCCESS")
                .setParameter("taskId", taskId)
                .executeUpdate();
        if (updated != 1) {
            throw new IllegalStateException(
                    "Expected to update one task result for taskId=" + taskId + ", updated=" + updated);
        }
    }

    @Transactional(readOnly = true)
    public List<JobMetaData> getJobMetaData() {
        String sql = """
                select
                    tc.channel_url,
                    tc.login_type,
                    tc.weight,
                    ta.account_number,
                    ta.account_password,
                    ta.chat_props,
                    ten.node_url,
                    ten.node_token
                from t_account ta
                left join t_channel tc on ta.relate_channel = tc.id
                left join t_edge_node ten on ten.id = ta.relate_edge_node
                """;
        List<?> rows = entityManager.createNativeQuery(sql).getResultList();
        return rows.stream()
                .map(row -> (Object[]) row)
                .map(row -> new JobMetaData(
                        stringValue(row[0]),
                        stringValue(row[1]),
                        integerValue(row[2]),
                        stringValue(row[3]),
                        stringValue(row[4]),
                        integerValue(row[5]),
                        stringValue(row[6]),
                        stringValue(row[7])))
                .toList();
    }

    private static String stringValue(Object value) {
        return value == null ? null : value.toString();
    }

    private static Integer integerValue(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }
}
