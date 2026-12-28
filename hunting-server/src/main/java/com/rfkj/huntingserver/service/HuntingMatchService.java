package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.config.HuntingProperties;
import com.rfkj.huntingserver.dto.HuntingCondition;
import com.rfkj.huntingserver.dto.MatchLevel;
import com.rfkj.huntingserver.entity.Candidate;
import com.rfkj.huntingserver.entity.CandidateClaimStatus;
import com.rfkj.huntingserver.entity.CandidateProfileTag;
import com.rfkj.huntingserver.entity.CandidateProfileStatus;
import com.rfkj.huntingserver.repo.CandidateProfileTagRepo;
import com.rfkj.huntingserver.repo.CandidateRepo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.criteria.Predicate;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 从结果集里给一个寻人任务挑人：L1→L4 降级阶梯 + 内存打分排序。
 *
 * <p>两级结构而不是纯 SQL：硬过滤条件有十来个维度，其中数组维度在子表里、标量维度在主表上，
 * 且「画像缺失不排除」这条规则让 SQL 里全是 {@code or is null}，可读性很差；
 * 打分更是纯内存计算。所以先用 SQL 按索引捞一个候选池（默认 200 条，只取 AVAILABLE 且有简历产物的），
 * 再在内存里按档位过滤、打分、排序。</p>
 *
 * <p>降级规则：某个档位命中 0 条才降到下一档，直到配置的最低档（默认 L4，即只要有简历就回）。
 * 实际用的档位由调用方写回 {@code t_task.last_match_level}，便于事后判断匹配质量。</p>
 *
 * <p>本类只读不写：抢占由 {@link CandidateService#claim} 用条件 UPDATE 完成，
 * 抢不到人时调用方会拿剔除后的池子重新选，最多 {@code max-claim-rounds} 轮。</p>
 */
@Service
public class HuntingMatchService {

    private static final Logger log = LoggerFactory.getLogger(HuntingMatchService.class);

    /** 打分权重：命中一个维度 10 分，地点/行业/学校类型另给加权（业务上更看重）。 */
    private static final double WEIGHT_DIMENSION_HIT = 10;
    private static final double WEIGHT_LOCATION = 15;
    private static final double WEIGHT_INDUSTRY = 12;
    private static final double WEIGHT_SCHOOL_TYPE = 8;
    private static final double WEIGHT_SALARY = 6;
    private static final double WEIGHT_CONTACT = 5;
    /** 新鲜度：exp(-days/30) * 20，一个月前的候选人只剩约 7 分。 */
    private static final double WEIGHT_FRESHNESS = 20;
    private static final double FRESHNESS_HALF_LIFE_DAYS = 30;

    private final CandidateRepo candidates;
    private final CandidateProfileTagRepo tags;
    private final HuntingProperties props;

    public HuntingMatchService(CandidateRepo candidates, CandidateProfileTagRepo tags, HuntingProperties props) {
        this.candidates = candidates;
        this.tags = tags;
        this.props = props;
    }

    /**
     * 挑选一批候选人。
     *
     * @param condition 寻人条件；为空或没有任何可用条件时直接按 L4 处理
     * @param needed    还差多少人（targetCount - uploadedCount）
     * @param exclude   已经试过但抢占失败的候选人 ID，本轮不再选
     * @return 实际档位 + 按分数降序的候选人（数量不超过 needed）
     */
    @Transactional(readOnly = true)
    public MatchSelection select(HuntingCondition condition, int needed, Collection<Integer> exclude) {
        if (needed <= 0) {
            return new MatchSelection(minLevel(), List.of());
        }
        List<Candidate> pool = loadPool(exclude);
        if (pool.isEmpty()) {
            log.debug("候选池为空，本轮无法匹配（exclude={}）", exclude == null ? 0 : exclude.size());
            return new MatchSelection(minLevel(), List.of());
        }
        Map<Integer, Map<String, Set<String>>> tagIndex = loadTags(pool);
        HuntingCondition effective = condition == null ? HuntingCondition.empty() : condition;

        MatchLevel start = effective.hasAnyCriteria() ? MatchLevel.L1 : minLevel();
        for (MatchLevel level = start; ; level = level.next()) {
            List<Candidate> hits = new ArrayList<>();
            for (Candidate candidate : pool) {
                if (matches(candidate, tagIndex.get(candidate.getId()), effective, level)) {
                    hits.add(candidate);
                }
            }
            if (!hits.isEmpty() || level.rank() >= minLevel().rank()) {
                hits.sort((a, b) -> Double.compare(
                        score(b, tagIndex.get(b.getId()), effective),
                        score(a, tagIndex.get(a.getId()), effective)));
                List<Candidate> picked = hits.size() > needed ? new ArrayList<>(hits.subList(0, needed)) : hits;
                log.info("匹配完成 level={} pool={} hits={} picked={}", level.code(), pool.size(), hits.size(), picked.size());
                return new MatchSelection(level, picked);
            }
            log.debug("档位 {} 命中 0 条，降级继续", level.code());
        }
    }

    private MatchLevel minLevel() {
        MatchLevel configured = MatchLevel.fromCode(props.getMatch().getMinLevel());
        return configured == null ? MatchLevel.L4 : configured;
    }

    // ------------------------------------------------------------ 候选池

    /**
     * 捞候选池：AVAILABLE + 有简历产物，按采集时间倒序（新数据优先）。
     * {@code collectedAt} 为空的排最后——它们通常是老种子数据。
     */
    private List<Candidate> loadPool(Collection<Integer> exclude) {
        int size = Math.max(1, props.getMatch().getPoolSize());
        Set<Integer> excluded = exclude == null ? Set.of() : new HashSet<>(exclude);
        Instant cutoff = Instant.now().atOffset(ZoneOffset.UTC).minusMonths(props.getExpireMonths()).toInstant();
        Specification<Candidate> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("claimStatus"), CandidateClaimStatus.AVAILABLE));
            var uri = root.get("resumeFileUri").as(String.class);
            predicates.add(cb.isNotNull(uri));
            predicates.add(cb.notEqual(uri, ""));
            predicates.add(cb.isNotNull(root.get("externalId")));
            predicates.add(cb.or(cb.isNull(root.get("candidateIsUploaded")), cb.isFalse(root.get("candidateIsUploaded"))));
            predicates.add(cb.isNull(root.get("platformAssetId")));
            var collected = root.<Instant>get("collectedAt");
            predicates.add(cb.or(cb.isNull(collected), cb.greaterThanOrEqualTo(collected, cutoff)));
            if (!excluded.isEmpty()) {
                predicates.add(cb.not(root.get("id").in(excluded)));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        Sort sort = Sort.by(Sort.Order.desc("collectedAt"), Sort.Order.desc("id"));
        return candidates.findAll(spec, PageRequest.of(0, size, sort)).getContent();
    }

    private Map<Integer, Map<String, Set<String>>> loadTags(List<Candidate> pool) {
        List<Integer> ids = new ArrayList<>(pool.size());
        for (Candidate candidate : pool) {
            ids.add(candidate.getId());
        }
        Map<Integer, Map<String, Set<String>>> index = new HashMap<>();
        for (CandidateProfileTag tag : tags.findByCandidateIdIn(ids)) {
            index.computeIfAbsent(tag.getCandidateId(), key -> new HashMap<>())
                    .computeIfAbsent(tag.getDim(), key -> new HashSet<>())
                    .add(normalize(tag.getTagValue()));
        }
        return index;
    }

    // ------------------------------------------------------------ 档位过滤

    /**
     * 单个候选人是否满足指定档位。
     *
     * <p>贯穿所有档位的规则：<b>画像缺失不排除</b>。渠道字段抓不全、LLM 没抽出值是常态，
     * 若按「缺失即不匹配」处理，L1 会几乎永远命中 0 条，降级阶梯就失去意义了。
     * 只有「双方都有值且明确冲突」才排除。</p>
     */
    private boolean matches(Candidate candidate, Map<String, Set<String>> candidateTags,
                            HuntingCondition condition, MatchLevel level) {
        if (level == MatchLevel.L4) {
            return true;
        }
        if (CandidateProfileStatus.SKIPPED.equals(candidate.getProfileStatus())) {
            return false;
        }
        if (level == MatchLevel.L3) {
            return matchesExpectedWork(candidateTags, condition) && matchesWorkYears(candidate, condition, false);
        }

        // L1 / L2 共用的硬条件
        if (!matchesRange(candidate.getProfileAge(), condition.ageMin(), condition.ageMax())) {
            return false;
        }
        if (!matchesText(candidate.getProfileGender(), condition.gender())) {
            return false;
        }
        if (!matchesSalary(candidate, condition)) {
            return false;
        }
        if (!matchesWorkYears(candidate, condition, true)) {
            return false;
        }
        if (!matchesAnyTag(candidateTags, CandidateProfileTag.DIM_SKILLS, condition.skills())) {
            return false;
        }
        if (!matchesAnyTag(candidateTags, CandidateProfileTag.DIM_EDUCATION, condition.education())) {
            return false;
        }
        if (!matchesAnyTag(candidateTags, CandidateProfileTag.DIM_JOB_NATURE, condition.jobNature())) {
            return false;
        }
        if (!matchesAnyTag(candidateTags, CandidateProfileTag.DIM_JOB_SEARCH_STATUS, condition.jobSearchStatus())) {
            return false;
        }
        if (!matchesExpectedWork(candidateTags, condition)) {
            return false;
        }
        if (level == MatchLevel.L2) {
            // L2 刻意放过行业与学校类型：这两个维度口径最不一致（"互联网" vs "IT服务"、"统招" vs "全日制普通高等教育"）。
            return true;
        }
        return matchesAnyTag(candidateTags, CandidateProfileTag.DIM_INDUSTRIES, condition.industry())
                && matchesSchoolType(candidate, candidateTags, condition);
    }

    /** 期望薪资区间相容：候选人期望与平台预算有交集即可；任一侧缺失不排除。 */
    private boolean matchesSalary(Candidate candidate, HuntingCondition condition) {
        if (condition.salaryMin() == null && condition.salaryMax() == null) {
            return true;
        }
        Integer profileMin = candidate.getProfileSalaryMin();
        Integer profileMax = candidate.getProfileSalaryMax();
        if (profileMin == null && profileMax == null) {
            return true;
        }
        int low = profileMin == null ? profileMax : profileMin;
        int high = profileMax == null ? low : profileMax;
        if (condition.salaryMax() != null && low > condition.salaryMax()) {
            return false;
        }
        return condition.salaryMin() == null || high >= condition.salaryMin();
    }

    /**
     * 工作年限。
     *
     * @param strictUpper L1 校验上限，L3 只看下限（上限常常是"3-5年"这种粗略口径，卡上限容易全灭）
     */
    private boolean matchesWorkYears(Candidate candidate, HuntingCondition condition, boolean strictUpper) {
        Integer years = candidate.getProfileWorkYears();
        if (years == null) {
            return true;
        }
        if (condition.workYearMin() != null && years < condition.workYearMin()) {
            return false;
        }
        return !strictUpper || condition.workYearMax() == null || years <= condition.workYearMax();
    }

    /**
     * 学校类型。条件里可能带否定语义（样例：{@code ["统招","不接受民办本科"]}），
     * 所以除了标签交集，还要看画像上的两个布尔标记。
     */
    private boolean matchesSchoolType(Candidate candidate, Map<String, Set<String>> candidateTags,
                                      HuntingCondition condition) {
        List<String> required = condition.schoolType();
        if (required.isEmpty()) {
            return true;
        }
        boolean rejectedPrivate = false;
        boolean requiredUnified = false;
        List<String> plain = new ArrayList<>();
        for (String item : required) {
            String value = item.trim();
            if (value.startsWith("不接受") || value.startsWith("不要") || value.startsWith("排除")) {
                String target = value.replaceFirst("^(不接受|不要|排除)", "").trim();
                if (target.contains("民办")) {
                    rejectedPrivate = true;
                } else {
                    plain.add(target);
                }
                continue;
            }
            if (value.contains("统招")) {
                requiredUnified = true;
            }
            plain.add(value);
        }
        if (rejectedPrivate && Boolean.TRUE.equals(candidate.getProfileIsPrivateUndergrad())) {
            return false;
        }
        if (requiredUnified && Boolean.FALSE.equals(candidate.getProfileIsUnified())) {
            return false;
        }
        return matchesAnyTag(candidateTags, CandidateProfileTag.DIM_SCHOOL_TYPE, plain);
    }

    /** 数组维度：条件为空放过；候选人该维度没有标签也放过（画像缺失不排除）；都有值时要求交集。 */
    private boolean matchesAnyTag(Map<String, Set<String>> candidateTags, String dim, List<String> required) {
        if (required == null || required.isEmpty()) {
            return true;
        }
        Set<String> owned = candidateTags == null ? null : candidateTags.get(dim);
        if (owned == null || owned.isEmpty()) {
            return true;
        }
        for (String item : required) {
            String value = normalize(item);
            if (value.isEmpty()) {
                continue;
            }
            for (String tag : owned) {
                if (looselyEquals(tag, value)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean matchesExpectedWork(Map<String, Set<String>> candidateTags, HuntingCondition condition) {
        return matchesAnyTag(candidateTags, CandidateProfileTag.DIM_EXPECTED_JOBS, condition.expectedWork());
    }

    /** 标量维度：条件为空放过；画像为空放过；否则要求宽松相等。 */
    private boolean matchesText(String profileValue, String conditionValue) {
        if (conditionValue == null || conditionValue.isBlank()) {
            return true;
        }
        if (profileValue == null || profileValue.isBlank()) {
            return true;
        }
        return looselyEquals(normalize(profileValue), normalize(conditionValue));
    }

    private boolean matchesRange(Integer value, Integer min, Integer max) {
        if (min == null && max == null) {
            return true;
        }
        if (value == null) {
            return true;
        }
        if (min != null && value < min) {
            return false;
        }
        return max == null || value <= max;
    }

    // ------------------------------------------------------------ 打分

    /**
     * 分数只用于同一档位内排序，不跨档位比较（档位本身就是优先级）。
     * 权重口径见类常量：命中维度数打底，地点/行业/学校类型加权，薪资相容与有联系方式小幅加分，
     * 新鲜度按指数衰减——同样条件下当然优先回刚抓到的。
     */
    private double score(Candidate candidate, Map<String, Set<String>> candidateTags, HuntingCondition condition) {
        double total = 0;
        total += WEIGHT_DIMENSION_HIT * countHits(candidateTags, condition.skills(), CandidateProfileTag.DIM_SKILLS);
        double industryHits = countHits(candidateTags, condition.industry(), CandidateProfileTag.DIM_INDUSTRIES);
        total += (WEIGHT_DIMENSION_HIT + WEIGHT_INDUSTRY) * industryHits;
        total += WEIGHT_DIMENSION_HIT * countHits(candidateTags, condition.expectedWork(), CandidateProfileTag.DIM_EXPECTED_JOBS);
        total += WEIGHT_DIMENSION_HIT * countHits(candidateTags, condition.education(), CandidateProfileTag.DIM_EDUCATION);
        total += WEIGHT_DIMENSION_HIT * countHits(candidateTags, condition.jobNature(), CandidateProfileTag.DIM_JOB_NATURE);
        total += WEIGHT_DIMENSION_HIT
                * countHits(candidateTags, condition.jobSearchStatus(), CandidateProfileTag.DIM_JOB_SEARCH_STATUS);
        total += (WEIGHT_DIMENSION_HIT + WEIGHT_SCHOOL_TYPE)
                * countHits(candidateTags, condition.schoolType(), CandidateProfileTag.DIM_SCHOOL_TYPE);

        // location 不做硬过滤，但命中要给最高加权：平台给到楼宇级地址说明它对通勤很在意。
        if (!condition.location().isEmpty()) {
            Set<String> owned = candidateTags == null ? Set.of()
                    : candidateTags.getOrDefault(CandidateProfileTag.DIM_LOCATION, Set.of());
            String profileLocation = normalize(candidate.getProfileLocation());
            for (String item : condition.location()) {
                String value = normalize(item);
                if (value.isEmpty()) {
                    continue;
                }
                boolean hit = owned.stream().anyMatch(tag -> looselyEquals(tag, value))
                        || (!profileLocation.isEmpty() && looselyEquals(profileLocation, value));
                if (hit) {
                    total += WEIGHT_LOCATION;
                    break;
                }
            }
        }

        if (matchesSalary(candidate, condition)
                && (condition.salaryMin() != null || condition.salaryMax() != null)
                && (candidate.getProfileSalaryMin() != null || candidate.getProfileSalaryMax() != null)) {
            total += WEIGHT_SALARY;
        }
        if (candidate.getCandidateContact() != null && !candidate.getCandidateContact().isBlank()) {
            total += WEIGHT_CONTACT;
        }
        total += WEIGHT_FRESHNESS * freshness(candidate.getCollectedAt());
        return total;
    }

    private double countHits(Map<String, Set<String>> candidateTags, List<String> required, String dim) {
        if (required == null || required.isEmpty() || candidateTags == null) {
            return 0;
        }
        Set<String> owned = candidateTags.get(dim);
        if (owned == null || owned.isEmpty()) {
            return 0;
        }
        int hits = 0;
        for (String item : required) {
            String value = normalize(item);
            if (value.isEmpty()) {
                continue;
            }
            if (owned.stream().anyMatch(tag -> looselyEquals(tag, value))) {
                hits++;
            }
        }
        return hits;
    }

    private static double freshness(Instant collectedAt) {
        if (collectedAt == null) {
            return 0;
        }
        double days = Math.max(0, Duration.between(collectedAt, Instant.now()).toHours() / 24.0);
        return Math.exp(-days / FRESHNESS_HALF_LIFE_DAYS);
    }

    // ------------------------------------------------------------ 文本口径

    /**
     * 宽松相等：中英文渠道对同一概念的写法差异很大（"本科" / "全日制本科" / "Bachelor"），
     * 归一化后用互相包含判定，宁可多命中也不要把人漏掉——漏掉的代价是这一档命中 0 条整体降级。
     */
    private static boolean looselyEquals(String left, String right) {
        if (left.isEmpty() || right.isEmpty()) {
            return false;
        }
        if (left.equals(right)) {
            return true;
        }
        return left.contains(right) || right.contains(left);
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return value.trim().toLowerCase(Locale.ROOT).replace(" ", "").replace("　", "");
    }

    /**
     * @param level      实际使用的档位，写回 {@code t_task.last_match_level}
     * @param candidates 按分数降序的候选人，可能为空（池子空或全被 exclude）
     */
    public record MatchSelection(MatchLevel level, List<Candidate> candidates) {

        public boolean isEmpty() {
            return candidates.isEmpty();
        }

        public List<Integer> ids() {
            List<Integer> ids = new ArrayList<>(candidates.size());
            for (Candidate candidate : candidates) {
                ids.add(candidate.getId());
            }
            return ids;
        }
    }
}
