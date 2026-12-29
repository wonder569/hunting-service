package com.rfkj.huntingserver.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingcommon.utils.ContentAddressedFiles;
import com.rfkj.huntingserver.dto.CandidateUpsert;
import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.entity.TaskAttempt;
import com.rfkj.huntingserver.entity.TaskAttemptStatus;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.TaskAttemptRepo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 采集返回值契约：{@code [candidates: [[candidateName: ..., externalId: ..., resumeFileUri: ...]]]}。
 * 行字段沿用 CandidateUpsert；定时任务可在外层或行中声明 candidateSource/relateChannel/relateAccount，
 * 或用 sourceAttemptId 引用已成功的来源执行段。排队执行段以服务端绑定的渠道和账号为准。
 * {@code artifacts} 只按显式简历 URI（uri/node_uri）或 resumeFileName 匹配，不按位置猜测。
 * 兼容 qcwy_talent_search 的 results/result 列表及 resumeId/resumeFile。定时 Groovy 可在外层用
 * {@code toolName: 'qcwy_talent_search'} 声明旧版来源；没有来源标记的普通 results、裸列表和聊天消息不消费。
 * 直接返回带 ok/keyword/collected/results 的原版 51job 搜索结果也可识别。节点本地 URI 要有来源执行段，
 * 除非该内容寻址文件已存在于服务端。
 * 普通回流从不更新沟通状态；巡检应使用专门的脚本入口。
 */
@Service
public class CandidateResultIngestor {
    private static final Logger log = LoggerFactory.getLogger(CandidateResultIngestor.class);
    private static final String QCWY_TOOL = "qcwy_talent_search";
    private static final String QCWY_SOURCE = "https://ehire.51job.com";
    private static final String ARTIFACT_PATH = "/files/artifacts/";
    private static final String NODE_SCHEME = "hunting-artifact:///";

    private final CandidateService candidates;
    private final ChannelRepo channels;
    private final AccountRepo accounts;
    private final TaskAttemptRepo attempts;
    private final ArtifactService artifacts;
    private final ObjectMapper json = new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    public CandidateResultIngestor(CandidateService candidates, ChannelRepo channels, AccountRepo accounts,
                                   TaskAttemptRepo attempts, ArtifactService artifacts) {
        this.candidates = candidates;
        this.channels = channels;
        this.accounts = accounts;
        this.attempts = attempts;
        this.artifacts = artifacts;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public int ingestAttempt(TaskAttempt attempt, Object result) {
        return ingest(attempt.getTaskId(), attempt, result);
    }

    @Transactional
    public int ingestScheduled(String runId, Object result) {
        return ingest(runId, null, result);
    }

    private int ingest(String taskId, TaskAttempt dispatch, Object result) {
        Map<?, ?> envelope = result instanceof Map<?, ?> map ? map : Map.of();
        if (Boolean.FALSE.equals(envelope.get("ok")) || Boolean.FALSE.equals(envelope.get("success"))
                || Boolean.TRUE.equals(envelope.get("isError")) || failedCode(envelope.get("code"))) {
            return 0;
        }
        boolean qcwy = dispatch != null ? QCWY_TOOL.equals(dispatch.getToolName())
                : QCWY_TOOL.equals(text(envelope.get("toolName"))) || isQcwyResult(envelope);
        boolean explicit = envelope.containsKey("candidates");
        Object rows = explicit ? envelope.get("candidates") : qcwy
                ? firstObject(envelope.get("results"), envelope.get("result"), result) : null;
        if (!(rows instanceof List<?> list)) {
            return 0;
        }
        int count = 0;
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> row)) {
                continue;
            }
            CandidateUpsert input = mapRow(taskId, dispatch, envelope, row, qcwy, explicit);
            if (input != null) {
                // Do not swallow or retry a failed write inside this transaction. In particular, a
                // uniqueness race must retry the entire completion in a fresh transaction.
                candidates.upsert(input);
                count++;
            }
        }
        return count;
    }

    private CandidateUpsert mapRow(String taskId, TaskAttempt dispatch, Map<?, ?> envelope,
                                   Map<?, ?> row, boolean qcwy, boolean explicit) {
        String legacyId = text(row.get("resumeId"));
        String legacyUri = text(row.get("resumeFile"));
        if (!explicit && (legacyId == null || legacyUri == null)) {
            return null;
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        row.forEach((key, value) -> fields.put(String.valueOf(key),
                value instanceof CharSequence ? value.toString() : value));
        if (dispatch != null) {
            // 节点返回的溯源不能覆盖排队时已绑定的值，也不让无效的字段类型干扰采集。
            for (String key : List.of("relateAccount", "relateChannel", "sourceAttemptId", "candidateSource")) {
                fields.remove(key);
            }
        }
        fields.remove("candidateChatStatus");
        fields.remove("candidateLastChatTime");
        CandidateUpsert input;
        try {
            input = json.convertValue(fields, CandidateUpsert.class);
        } catch (IllegalArgumentException e) {
            log.warn("跳过字段格式无效的候选人 task={}", taskId);
            return null;
        }
        input.setExternalId(first(input.getExternalId(), legacyId));
        input.setCandidateName(first(input.getCandidateName(), legacyId));
        if (input.getProfileRaw() == null) {
            input.setProfileRaw(row.get("profile_raw_json"));
        }
        if (text(input.getCandidateName()) == null) {
            return null;
        }

        TaskAttempt origin = dispatch;
        if (origin == null) {
            Long attemptId = input.getSourceAttemptId();
            Object envelopeId = envelope.get("sourceAttemptId");
            if (attemptId == null && envelopeId != null) {
                try {
                    attemptId = Long.valueOf(envelopeId.toString());
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            if (attemptId != null) {
                origin = attempts.findById(attemptId)
                        .filter(a -> TaskAttemptStatus.SUCCEEDED.equals(a.getStatus())).orElse(null);
                if (origin == null) {
                    return null;
                }
            }
        }
        Integer accountId;
        Integer channelId;
        try {
            accountId = origin != null ? origin.getAccountId()
                    : input.getRelateAccount() != null ? input.getRelateAccount() : integer(envelope.get("relateAccount"));
            channelId = origin != null ? origin.getChannelId()
                    : input.getRelateChannel() != null ? input.getRelateChannel() : integer(envelope.get("relateChannel"));
        } catch (NumberFormatException e) {
            return null;
        }
        if (origin == null && accountId != null) {
            Account account = accounts.findById(accountId).orElse(null);
            if (account == null || (channelId != null && !channelId.equals(account.getRelateChannel()))) {
                return null;
            }
            channelId = account.getRelateChannel();
        }
        String source = first(input.getCandidateSource(), text(envelope.get("candidateSource")), qcwy ? QCWY_SOURCE : null);
        if (channelId != null) {
            Channel channel = channels.findById(channelId).orElse(null);
            if (channel == null) {
                if (dispatch != null) {
                    throw new IllegalStateException("Missing bound channel: " + channelId);
                }
                return null;
            }
            source = first(channel.getChannelUrl(), channel.getChannelName());
        } else if (source != null) {
            List<Channel> matching = channels.findByChannelUrlOrChannelNameOrderByIdAsc(source,
                    QCWY_SOURCE.equals(source) ? "前程无忧" : source);
            if (!matching.isEmpty()) {
                Channel channel = matching.getFirst();
                channelId = channel.getId();
                source = first(channel.getChannelUrl(), source);
            }
        }
        if (source == null) {
            return null;
        }
        input.setCandidateSource(source);
        input.setRelateChannel(channelId);
        input.setRelateAccount(accountId);
        input.setSourceTaskId(taskId);
        input.setSourceAttemptId(origin == null ? null : origin.getId());

        String uri = first(input.getResumeFileUri(), legacyUri);
        Map<?, ?> artifact = findArtifact(envelope.get("artifacts"), uri, input.getResumeFileName());
        if (artifact != null) {
            uri = first(text(artifact.get("uri")), uri, text(artifact.get("node_uri")));
            input.setResumeMimeType(first(text(artifact.get("mime_type")), input.getResumeMimeType()));
            if (artifact.get("size") instanceof Number size && size.longValue() >= 0) {
                input.setResumeSize(size.longValue());
            }
        }
        if (uri != null) {
            URI parsed;
            try {
                parsed = URI.create(uri);
            } catch (IllegalArgumentException e) {
                return null;
            }
            String path = parsed.getRawPath();
            String name = path == null ? null : path.substring(path.lastIndexOf('/') + 1);
            boolean nodeLocal = uri.startsWith(NODE_SCHEME);
            boolean local = path != null && path.startsWith(ARTIFACT_PATH);
            boolean http = (uri.startsWith("http://") || uri.startsWith("https://")) && parsed.getHost() != null;
            if (uri.length() > 512 || parsed.getUserInfo() != null || (!nodeLocal && !local && !http)) {
                return null;
            }
            if (nodeLocal || local) {
                String canonicalPath = (nodeLocal ? "/" : ARTIFACT_PATH) + name;
                if (!ContentAddressedFiles.isStoredName(name) || !canonicalPath.equals(path)
                        || parsed.getRawQuery() != null || parsed.getRawFragment() != null
                        || (local && !http && !uri.equals(path))) {
                    return null;
                }
            }
            if (nodeLocal && (origin == null || origin.getNodeId() == null)
                    && !Files.isRegularFile(artifacts.resolve(name))) {
                // 不入库无法回源的节点引用；定时脚本应上传产物或附成功执行段 ID。
                return null;
            }
            input.setResumeFileUri(uri);
            input.setResumeFileName(ContentAddressedFiles.isStoredName(name) ? name : null);
            if (input.getResumeMimeType() == null && name != null && name.contains(".")) {
                input.setResumeMimeType(ContentAddressedFiles.mimeForExtension(name.substring(name.lastIndexOf('.') + 1)));
            }
        }
        return input;
    }

    private static Map<?, ?> findArtifact(Object artifacts, String uri, String name) {
        if (artifacts instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map && (uri != null
                        ? uri.equals(text(map.get("uri"))) || uri.equals(text(map.get("node_uri")))
                        : ContentAddressedFiles.isStoredName(name) && name.equals(text(map.get("file_name"))))) {
                    return map;
                }
            }
        }
        return null;
    }

    private static boolean isQcwyResult(Map<?, ?> envelope) {
        return Boolean.TRUE.equals(envelope.get("ok")) && envelope.get("collected") instanceof Number
                && text(envelope.get("keyword")) != null && envelope.get("results") instanceof List<?>;
    }

    private static boolean failedCode(Object code) {
        if (code == null) {
            return false;
        }
        try {
            int value = Integer.parseInt(code.toString());
            return value != 0 && (value < 200 || value >= 300);
        } catch (NumberFormatException e) {
            return true;
        }
    }

    private static Integer integer(Object value) {
        return value == null ? null : Integer.valueOf(value.toString());
    }

    private static String text(Object value) {
        if (!(value instanceof CharSequence) && !(value instanceof Number)) {
            return null;
        }
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }

    private static String first(String... values) {
        for (String value : values) {
            if (text(value) != null) {
                return value.trim();
            }
        }
        return null;
    }

    private static Object firstObject(Object... values) {
        for (Object value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }
}
