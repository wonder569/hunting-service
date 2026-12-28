package com.rfkj.huntingserver.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingcommon.utils.ContentAddressedFiles;
import com.rfkj.huntingserver.config.HuntingProperties;
import com.rfkj.huntingserver.dto.CandidateListItem;
import com.rfkj.huntingserver.dto.CandidateUpsert;
import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.entity.Candidate;
import com.rfkj.huntingserver.entity.CandidateClaimStatus;
import com.rfkj.huntingserver.entity.CandidateProfileStatus;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.repo.CandidateRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.web.ApiException;
import jakarta.persistence.criteria.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 结果集（候选人）的写入、查询与抢占。
 *
 * <p>本服务不解析简历正文，也不持有简历内容：候选人只带一个产物 URI（截图或下载的 PDF），
 * 回传平台时才按 URI 取字节。画像来自采集脚本回传的渠道结构化字段，由
 * {@link CandidateProfileService} 异步归一化。</p>
 *
 * <p>并发约定：所有状态流转都走条件 UPDATE（见 {@link CandidateRepo}），不使用「读-改-写」，
 * 因为 MQ 消费线程、补齐任务与补偿任务会同时争用同一批候选人，而一个候选人只允许被消费一次。</p>
 */
@Service
public class CandidateService {

    private static final Logger log = LoggerFactory.getLogger(CandidateService.class);

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final CandidateRepo candidates;
    private final ChannelRepo channels;
    private final HuntingProperties properties;
    private final ObjectMapper mapper = new ObjectMapper();

    public CandidateService(CandidateRepo candidates, ChannelRepo channels, HuntingProperties properties) {
        this.candidates = candidates;
        this.channels = channels;
        this.properties = properties;
    }

    // ------------------------------------------------------------ 写入

    /**
     * 采集结果回流：按 (渠道, external_id) 去重，缺失 external_id 时退回 name|job|source 业务键。
     *
     * <p>已抢占/已回传的记录不会被写入覆盖状态；渠道原始字段变化时把画像重置为 PENDING 触发重抽。</p>
     */
    @Transactional
    public Candidate upsert(CandidateUpsert input) {
        return upsert(input, false);
    }

    /** 仅聊天巡检脚本显式调用；普通采集入口忽略沟通状态及时间。 */
    @Transactional
    public Candidate upsertFromChatInspection(CandidateUpsert input) {
        return upsert(input, true);
    }

    private Candidate upsert(CandidateUpsert input, boolean chatInspection) {
        if (input == null) {
            throw ApiException.badRequest("候选人数据不能为空");
        }
        String source = requireText(input.getCandidateSource(), "candidateSource");
        String name = requireText(input.getCandidateName(), "candidateName");
        String job = trimToNull(input.getCandidateJob());
        String externalId = trimToNull(input.getExternalId());
        String key = name + "|" + (job == null ? "" : job) + "|" + source;
        String uniqueKey = key.length() <= 255 ? key : ContentAddressedFiles.sha256(key.getBytes(StandardCharsets.UTF_8));

        Optional<Candidate> found = externalId == null
                ? candidates.findFirstByUniqueKeyAndExternalIdIsNullOrderByIdAsc(uniqueKey)
                : candidates.findByCandidateSourceAndExternalId(source, externalId);
        Candidate candidate = found.orElseGet(() -> newCandidate(uniqueKey, source, externalId));
        return applyUpdate(candidate, input, uniqueKey, name, chatInspection);
    }

    private Candidate newCandidate(String uniqueKey, String source, String externalId) {
        Candidate candidate = new Candidate();
        candidate.setUniqueKey(uniqueKey);
        candidate.setCandidateSource(source);
        candidate.setExternalId(externalId);
        candidate.setClaimStatus(CandidateClaimStatus.AVAILABLE);
        candidate.setCreatedAt(Instant.now());
        return candidate;
    }

    private Candidate applyUpdate(Candidate candidate, CandidateUpsert input, String uniqueKey,
                                  String name, boolean chatInspection) {
        Instant now = Instant.now();
        candidate.setUniqueKey(uniqueKey);
        candidate.setUpdatedAt(now);
        // 旧版只返回 resumeId；占位名不能覆盖后续采集到的真实姓名。
        if (candidate.getCandidateName() == null || !name.equals(input.getExternalId())) {
            candidate.setCandidateName(name);
        }
        setIfPresent(input.getCandidateJob(), candidate::setCandidateJob);
        setIfPresent(input.getCandidateDescription(), candidate::setCandidateDescription);
        setIfPresent(input.getCandidateOnlineLink(), candidate::setCandidateOnlineLink);
        setIfPresent(input.getCandidateContact(), candidate::setCandidateContact);
        if (chatInspection) {
            setIfPresent(input.getCandidateChatStatus(), candidate::setCandidateChatStatus);
            Instant lastChat = parseInstant(input.getCandidateLastChatTime());
            if (lastChat != null) {
                candidate.setCandidateLastChatTime(lastChat);
            }
        }
        String uri = trimToNull(input.getResumeFileUri());
        if (uri != null) {
            // URI、元数据和取文件所需的执行段须一起更新，避免留下旧产物的文件名或节点。
            candidate.setResumeFileUri(uri);
            candidate.setResumeFileName(trimToNull(input.getResumeFileName()));
            candidate.setResumeMimeType(trimToNull(input.getResumeMimeType()));
            candidate.setResumeSize(input.getResumeSize());
            candidate.setSourceAttemptId(input.getSourceAttemptId());
        } else if (candidate.getResumeFileUri() == null && input.getSourceAttemptId() != null) {
            candidate.setSourceAttemptId(input.getSourceAttemptId());
        }
        if (input.getRelateChannel() != null) {
            candidate.setRelateChannel(input.getRelateChannel());
        }
        if (input.getRelateAccount() != null) {
            candidate.setRelateAccount(input.getRelateAccount());
        }
        if (uri != null || candidate.getResumeFileUri() == null) {
            setIfPresent(input.getSourceTaskId(), candidate::setSourceTaskId);
        }

        // 新鲜度：仍在可用池里的候选人被再次采集到说明数据仍有效，刷新采集时刻；
        // 已抢占/已回传的保持原值，以保留「何时被消费」的审计信息。
        Instant collected = parseInstant(input.getCollectedAt());
        boolean idle = candidate.getId() == null || CandidateClaimStatus.AVAILABLE.equals(candidate.getClaimStatus());
        if (idle || candidate.getCollectedAt() == null) {
            candidate.setCollectedAt(collected == null ? now : collected);
        }

        applyProfileRaw(candidate, input.getProfileRaw());
        return candidates.save(candidate);
    }

    /**
     * 渠道原始字段变化才重置画像状态：内容摘要一致说明是重复回流，不必再花一次 LLM 调用。
     */
    private void applyProfileRaw(Candidate candidate, Object profileRaw) {
        String rawJson = serializeRaw(profileRaw);
        if (rawJson == null) {
            // 新记录没有渠道字段就没得抽，直接置 SKIPPED，避免画像任务反复捞取；
            // 已有记录保持原状态（可能是 PENDING 或已完成）。
            if (candidate.getId() == null) {
                candidate.setProfileStatus(CandidateProfileStatus.SKIPPED);
            }
            return;
        }
        String digest = ContentAddressedFiles.sha256(rawJson.getBytes(StandardCharsets.UTF_8));
        if (digest.equals(candidate.getProfileRawSha256())) {
            return;
        }
        candidate.setProfileRawJson(rawJson);
        candidate.setProfileRawSha256(digest);
        candidate.setProfileStatus(CandidateProfileStatus.PENDING);
        candidate.setProfileAttempts(0);
        candidate.setProfileError(null);
    }

    private String serializeRaw(Object profileRaw) {
        if (profileRaw == null) {
            return null;
        }
        if (profileRaw instanceof String text) {
            String trimmed = text.trim();
            return trimmed.isEmpty() ? null : trimmed;
        }
        if (profileRaw instanceof Map<?, ?> map && map.isEmpty()) {
            return null;
        }
        if (profileRaw instanceof Collection<?> collection && collection.isEmpty()) {
            return null;
        }
        try {
            return mapper.writeValueAsString(profileRaw);
        } catch (Exception e) {
            log.warn("渠道原始字段无法序列化，跳过画像抽取: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    // ------------------------------------------------------------ 抢占与状态流转

    /**
     * 原子抢占一批候选人，返回真实抢到的条数（可能小于 ids.size()）。
     * 调用方按返回值决定是否从候选池补选。
     */
    @Transactional
    public int claim(Collection<Integer> ids, String token, String taskId) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        Instant now = Instant.now();
        return candidates.claimAvailable(ids, token, taskId, expiryCutoff(now), now);
    }

    /** 上传成功：置为终态 REPLIED 并记录平台资产 ID。令牌不匹配时返回 false。 */
    @Transactional
    public boolean markReplied(Integer candidateId, String token, String platformAssetId) {
        return candidates.markReplied(candidateId, token, platformAssetId, Instant.now()) == 1;
    }

    /** 回传失败次数耗尽：释放回可用池，等待其他任务匹配。 */
    @Transactional
    public boolean releaseClaimed(Integer candidateId, String token) {
        return candidates.releaseClaimed(candidateId, token, Instant.now()) == 1;
    }

    /** 抢占超时仍未回传的记录，交给补偿任务判定重发或释放。 */
    @Transactional(readOnly = true)
    public List<Candidate> findStaleClaims(Instant cutoff) {
        return candidates.findByClaimStatusAndClaimedAtBeforeOrderByIdAsc(CandidateClaimStatus.CLAIMED, cutoff);
    }

    /** 超过保留期（默认三个月）未被消费的候选人置为 EXPIRED，返回受影响条数。 */
    @Transactional
    public int expireBefore(Instant cutoff) {
        Instant now = Instant.now();
        return candidates.expireAvailableBefore(cutoff, now);
    }

    /** 运维手动释放：把 CLAIMED 但从未成功上传的候选人放回可用池。 */
    @Transactional
    public Candidate release(Integer id) {
        Candidate candidate = findById(id);
        Instant now = Instant.now();
        if (candidates.releaseManually(id, candidate.getClaimToken(), expiryCutoff(now), now) != 1) {
            throw ApiException.conflict("候选人未被抢占、正在回传或可能已回传，不能释放：" + id);
        }
        return findById(id);
    }

    public Instant expiryCutoff(Instant now) {
        return now.atZone(java.time.ZoneOffset.UTC).minusMonths(Math.max(1, properties.getExpireMonths())).toInstant();
    }

    /** 运维标记不可用：不再参与匹配，已回传的不受影响。 */
    @Transactional
    public Candidate reject(Integer id) {
        if (candidates.rejectIdle(id, Instant.now()) == 0) {
            throw ApiException.conflict("候选人当前状态不允许标记为不可用：" + id);
        }
        return findById(id);
    }

    // ------------------------------------------------------------ 查询

    @Transactional(readOnly = true)
    public Candidate findById(Integer id) {
        return candidates.findById(id)
                .orElseThrow(() -> ApiException.notFound("候选人不存在：" + id));
    }

    @Transactional(readOnly = true)
    public PageResult<CandidateListItem> page(Map<String, String> params) {
        return PageSupport.pageResult(candidates.findBy(filter(params),
                query -> query.as(CandidateListItem.class).page(PageSupport.pageRequest(params))));
    }

    private Specification<Candidate> filter(Map<String, String> params) {
        String name = PageSupport.text(params, "candidateName");
        String job = PageSupport.text(params, "candidateJob");
        String source = PageSupport.text(params, "candidateSource");
        String channelCode = PageSupport.text(params, "channelCode");
        String externalId = PageSupport.text(params, "externalId");
        String claimStatus = PageSupport.text(params, "claimStatus");
        String profileStatus = PageSupport.text(params, "profileStatus");
        String chatStatus = Optional.ofNullable(PageSupport.text(params, "candidateChatStatus"))
                .orElseGet(() -> PageSupport.text(params, "chatStatus"));
        String taskId = PageSupport.text(params, "sourceTaskId");
        Integer channelId = PageSupport.integer(params, "relateChannel");
        Boolean hasResume = bool(params, "hasResumeFile");
        Instant from = parseInstant(PageSupport.text(params, "collectedFrom"));
        Instant to = parseInstant(PageSupport.text(params, "collectedTo"));
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            PageSupport.addLike(cb, predicates, root.get("candidateName"), name);
            PageSupport.addLike(cb, predicates, root.get("candidateJob"), job);
            PageSupport.addLike(cb, predicates, root.get("sourceTaskId"), taskId);
            if (source != null) {
                predicates.add(cb.equal(root.get("candidateSource"), source));
            }
            if (channelCode != null) {
                var channel = query.subquery(Integer.class);
                var row = channel.from(Channel.class);
                channel.select(row.get("id")).where(cb.equal(row.get("id"), root.get("relateChannel")),
                        cb.equal(row.get("channelUrl"), channelCode));
                predicates.add(cb.or(cb.exists(channel), cb.and(cb.isNull(root.get("relateChannel")),
                        cb.equal(root.get("candidateSource"), channelCode))));
            }
            if (externalId != null) {
                predicates.add(cb.equal(root.get("externalId"), externalId));
            }
            if (claimStatus != null) {
                predicates.add(cb.equal(root.get("claimStatus"), claimStatus));
            }
            if (profileStatus != null) {
                predicates.add(cb.equal(root.get("profileStatus"), profileStatus));
            }
            if (chatStatus != null) {
                predicates.add(cb.equal(root.get("candidateChatStatus"), chatStatus));
            }
            if (channelId != null) {
                predicates.add(cb.equal(root.get("relateChannel"), channelId));
            }
            if (hasResume != null) {
                var path = root.get("resumeFileUri").as(String.class);
                predicates.add(hasResume ? cb.and(cb.isNotNull(path), cb.notEqual(path, ""))
                        : cb.or(cb.isNull(path), cb.equal(path, "")));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("collectedAt"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("collectedAt"), to));
            }
            return predicates.isEmpty() ? cb.conjunction() : cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    /**
     * 回传平台时的 {@code source} 字段：按约定取渠道 URL。
     * 单点收口，将来平台若要求短码（如 boss）只改这里。
     */
    @Transactional(readOnly = true)
    public String resolveSourceCode(Integer channelId, String fallback) {
        if (channelId == null) {
            return fallback;
        }
        Channel channel = channels.findById(channelId).orElse(null);
        if (channel == null) {
            return fallback;
        }
        String url = trimToNull(channel.getChannelUrl());
        String name = trimToNull(channel.getChannelName());
        return url != null ? url : name != null ? name : fallback;
    }

    // ------------------------------------------------------------ 工具

    private static Boolean bool(Map<String, String> params, String key) {
        String value = PageSupport.text(params, key);
        if (value == null) {
            return null;
        }
        if ("true".equalsIgnoreCase(value) || "1".equals(value) || "Y".equalsIgnoreCase(value)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(value) || "0".equals(value) || "N".equalsIgnoreCase(value)) {
            return Boolean.FALSE;
        }
        throw ApiException.badRequest(key + " 必须为布尔值");
    }

    private static void setIfPresent(String value, java.util.function.Consumer<String> setter) {
        String trimmed = trimToNull(value);
        if (trimmed != null) {
            setter.accept(trimmed);
        }
    }

    private static String requireText(String value, String field) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            throw ApiException.badRequest(field + " 不能为空");
        }
        return trimmed;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 宽松解析时间：支持 epoch 秒/毫秒、ISO-8601、{@code yyyy-MM-dd HH:mm:ss} 与 {@code yyyy-MM-dd}。
     * 解析不了返回 null，由调用方决定是忽略还是报错——采集脚本给的时间格式不可控，
     * 不该因为一个时间字段让整条数据入库失败。
     */
    static Instant parseInstant(String value) {
        String text = trimToNull(value);
        if (text == null) {
            return null;
        }
        if (text.chars().allMatch(Character::isDigit)) {
            try {
                long number = Long.parseLong(text);
                return number > 100_000_000_000L
                        ? Instant.ofEpochMilli(number)
                        : Instant.ofEpochSecond(number);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        try {
            return Instant.parse(text);
        } catch (RuntimeException ignored) {
            // 继续尝试本地日期时间格式
        }
        String normalized = text.replace('T', ' ');
        try {
            if (normalized.length() > 10) {
                int dot = normalized.indexOf('.');
                String body = dot > 0 ? normalized.substring(0, dot) : normalized;
                return LocalDateTime.parse(body.length() > 19 ? body.substring(0, 19) : body, DATE_TIME)
                        .atZone(ZoneId.systemDefault()).toInstant();
            }
            return LocalDate.parse(normalized).atStartOfDay(ZoneId.systemDefault()).toInstant();
        } catch (RuntimeException e) {
            log.debug("无法解析时间字段，按空处理: {}", text);
            return null;
        }
    }
}
