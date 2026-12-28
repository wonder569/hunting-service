package com.rfkj.huntingserver.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rfkj.huntingserver.config.AiConfig;
import com.rfkj.huntingserver.config.HuntingProperties;
import com.rfkj.huntingserver.entity.Candidate;
import com.rfkj.huntingserver.entity.CandidateProfileStatus;
import com.rfkj.huntingserver.entity.CandidateProfileTag;
import com.rfkj.huntingserver.repo.CandidateProfileTagRepo;
import com.rfkj.huntingserver.repo.CandidateRepo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 候选人画像抽取：把采集脚本回传的渠道结构化字段交给 LLM 归一化成固定 schema，再落到
 * {@code t_candidate} 的 profile_* 列与 {@code t_candidate_profile_tag} 标签子表。
 *
 * <p>为什么不直接用渠道字段匹配：不同渠道对同一概念的写法完全不同（BOSS 的"3-5年"、猎聘的"workYear:4"、
 * 内推表的"四年经验"），而平台条件是 {@code workYearMin/workYearMax} 这种数值区间。
 * 归一化一次，匹配逻辑就只需要面对一种口径。</p>
 *
 * <p>本服务<b>不解析简历正文</b>：输入只有渠道字段与姓名/岗位，简历始终以产物 URI 形式存在，
 * 回传上游时才取字节。因此这里也不该把简历文本喂给模型。</p>
 *
 * <p>模型输出必须过白名单与范围校验：LLM 会编造年龄、把"面议"解析成 0，
 * 脏画像比没有画像更糟——它会让硬过滤误杀本该命中的人。校验不过的字段一律置 null，
 * 由 {@link HuntingMatchService} 的「画像缺失不排除」规则兜住。</p>
 */
@Service
public class CandidateProfileService {

    private static final Logger log = LoggerFactory.getLogger(CandidateProfileService.class);

    private static final Pattern JSON_BLOCK = Pattern.compile("(?s)```(?:json)?\\s*\\n(.*?)```", Pattern.CASE_INSENSITIVE);

    /** 性别白名单：其他写法（"male"/"未知"/"保密"）一律置 null。 */
    private static final Set<String> GENDERS = Set.of("男", "女");
    /** 学历白名单，超出范围的保留原文但不作为标签（避免污染维度）。 */
    private static final Set<String> EDUCATIONS = Set.of("初中", "高中", "中专", "中技", "大专", "本科", "硕士", "博士", "MBA", "EMBA");
    private static final int MAX_AGE = 80;
    private static final int MIN_AGE = 16;
    private static final int MAX_WORK_YEARS = 60;
    private static final int MAX_SALARY = 2_000_000;
    /** 单个维度最多保留多少个标签，防止模型把整段 JD 拆成上百个技能。 */
    private static final int MAX_TAGS_PER_DIM = 30;
    private static final int MAX_TAG_LENGTH = 128;

    private final CandidateRepo candidates;
    private final CandidateProfileTagRepo tags;
    private final HuntingProperties props;
    private final AiConfig aiConfig;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient httpClient;

    public CandidateProfileService(CandidateRepo candidates,
                                   CandidateProfileTagRepo tags,
                                   HuntingProperties props,
                                   AiConfig aiConfig) {
        this.candidates = candidates;
        this.tags = tags;
        this.props = props;
        this.aiConfig = aiConfig;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    /** 待抽取的候选人 ID（PENDING，或 FAILED 但仍有重试次数），供调度任务逐条调用。 */
    @Transactional(readOnly = true)
    public List<Integer> findPendingIds(int limit) {
        if (!props.getProfile().isEnabled()) {
            return List.of();
        }
        int size = Math.max(1, Math.min(limit, props.getProfile().getBatchSize()));
        List<Candidate> rows = candidates.findProfilePending(props.getProfile().getMaxAttempts(),
                PageRequest.of(0, size));
        List<Integer> ids = new ArrayList<>(rows.size());
        for (Candidate row : rows) {
            ids.add(row.getId());
        }
        return ids;
    }

    /**
     * 抽取一个人的画像。单条一个事务：某个人失败不该让整批回滚，
     * 也不该让调度任务因为一个脏数据中断。
     *
     * @return true 表示画像已写入（DONE）
     */
    @Transactional
    public boolean extract(Integer candidateId) {
        Candidate candidate = candidates.findById(candidateId).orElse(null);
        if (candidate == null) {
            return false;
        }
        String status = candidate.getProfileStatus();
        if (CandidateProfileStatus.DONE.equals(status) || CandidateProfileStatus.SKIPPED.equals(status)) {
            return CandidateProfileStatus.DONE.equals(status);
        }
        String raw = candidate.getProfileRawJson();
        if (raw == null || raw.isBlank()) {
            // 没有渠道字段就没得抽，置 SKIPPED 免得每轮都被捞出来。
            candidate.setProfileStatus(CandidateProfileStatus.SKIPPED);
            candidate.setProfileError("无渠道结构化字段");
            candidate.setUpdatedAt(Instant.now());
            candidates.save(candidate);
            return false;
        }

        // 相同渠道字段已经抽过：直接复用画像，省一次模型调用（批量采集同岗位时很常见）。
        String digest = candidate.getProfileRawSha256();
        if (digest != null) {
            Candidate reuse = candidates
                    .findFirstByProfileRawSha256AndProfileStatusOrderByIdAsc(digest, CandidateProfileStatus.DONE)
                    .orElse(null);
            if (reuse != null && !reuse.getId().equals(candidate.getId())) {
                copyProfile(reuse, candidate);
                log.debug("复用已有画像 candidate={} from={}", candidate.getId(), reuse.getId());
                return true;
            }
        }

        candidate.setProfileAttempts((candidate.getProfileAttempts() == null ? 0 : candidate.getProfileAttempts()) + 1);
        try {
            JsonNode profile = callModel(raw);
            applyProfile(candidate, profile);
            candidate.setProfileStatus(CandidateProfileStatus.DONE);
            candidate.setProfileError(null);
            candidate.setProfileExtractedAt(Instant.now());
            candidate.setUpdatedAt(Instant.now());
            candidates.save(candidate);
            writeTags(candidate.getId(), profile);
            return true;
        } catch (RuntimeException e) {
            String message = rootMessage(e);
            boolean exhausted = candidate.getProfileAttempts() >= props.getProfile().getMaxAttempts();
            candidate.setProfileStatus(exhausted ? CandidateProfileStatus.FAILED : CandidateProfileStatus.PENDING);
            candidate.setProfileError(truncate(message, 500));
            candidate.setUpdatedAt(Instant.now());
            candidates.save(candidate);
            log.warn("画像抽取失败 candidate={} attempts={} exhausted={}: {}",
                    candidate.getId(), candidate.getProfileAttempts(), exhausted, message);
            return false;
        }
    }

    // ------------------------------------------------------------ 模型调用

    private JsonNode callModel(String raw) {
        HuntingProperties.Profile profile = props.getProfile();
        String baseUrl = firstNonBlank(profile.getBaseUrl(), aiConfig.aiBaseUrl);
        String model = firstNonBlank(profile.getModel(), aiConfig.aiModelName);
        String envName = firstNonBlank(profile.getEnvName(), aiConfig.aiEnvName);
        if (baseUrl == null || model == null) {
            throw new IllegalStateException("未配置画像模型地址或模型名（app.hunting.profile.base-url/model）");
        }
        String apiKey = envName == null ? null : System.getenv(envName);
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("未找到画像模型 API Key，环境变量 " + envName + " 未设置");
        }

        ObjectNode body = mapper.createObjectNode();
        body.put("model", model);
        ArrayNode messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content", systemPrompt());
        messages.addObject().put("role", "user").put("content", userPrompt(raw));
        body.put("temperature", profile.getTemperature());

        String url = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url + "/chat/completions"))
                    .timeout(Duration.ofSeconds(Math.max(1, profile.getTimeoutSeconds())))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("画像模型返回 HTTP " + response.statusCode());
            }
            JsonNode root = mapper.readTree(response.body());
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.isEmpty()) {
                throw new IllegalStateException("画像模型响应缺少 choices");
            }
            String content = choices.get(0).path("message").path("content").asText(null);
            return parseJson(content);
        } catch (RuntimeException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("画像抽取被中断");
        } catch (Exception e) {
            throw new IllegalStateException("调用画像模型失败：" + rootMessage(e));
        }
    }

    /** 从模型回复里取 JSON 对象：优先 ```json 代码块，其次首个 { 到最后一个 } 的子串。 */
    private JsonNode parseJson(String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalStateException("画像模型返回内容为空");
        }
        String text = content.strip();
        Matcher block = JSON_BLOCK.matcher(text);
        if (block.find()) {
            text = block.group(1).strip();
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalStateException("画像模型返回不是 JSON 对象：" + truncate(text, 200));
        }
        try {
            JsonNode node = mapper.readTree(text.substring(start, end + 1));
            if (!node.isObject()) {
                throw new IllegalStateException("画像模型返回不是 JSON 对象");
            }
            return node;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("画像模型返回 JSON 解析失败：" + truncate(text, 200));
        }
    }

    private String systemPrompt() {
        return """
                你是招聘信息结构化助手。输入是从招聘渠道抓到的候选人字段（不是简历正文），
                请把它归一化成严格的 JSON 对象，只输出 JSON，不要解释、不要代码块以外的文字。

                输出字段（无法确定的填 null，数组无法确定的填 []）：
                {"age":int|null,"gender":"男"|"女"|null,"education":"大专"|"本科"|"硕士"|"博士"|"高中"|"中专"|null,
                 "school":string|null,"major":string|null,
                 "schoolType":"统招"|"非统招"|null,"isPrivateUndergrad":bool|null,"isFullTimeUnified":bool|null,
                 "workYears":int|null,"salaryExpectMin":int|null,"salaryExpectMax":int|null,
                 "location":string|null,"expectedJobs":[string],"skills":[string],"industries":[string],
                 "jobNature":["全职"|"兼职"|"实习"] ,"jobSearchStatus":string|null,
                 "hasLlmPlatformExp":bool|null,"hasFinanceBg":bool|null,"hasBEndExp":bool|null,
                 "missing":[string]}

                规则：
                1. 只依据输入字段推断，禁止编造。输入没提到的一律 null 或 []，并在 missing 里列出字段名。
                2. 薪资统一换算成"元/月"的整数；"30-50K"→30000/50000，"面议"→null。
                3. 工作年限取整数年；"3-5年"取中间值 4；"应届"取 0。
                4. gender 只能是"男"或"女"，其他一律 null。
                5. skills 拆成独立技术/能力词，去掉"熟悉""精通"这类程度副词，最多 20 个。
                6. expectedJobs 是候选人期望岗位，不是当前岗位；输入只有当前岗位时也可以填它。
                7. isPrivateUndergrad 指本科是否为民办/独立学院；isFullTimeUnified 指是否全日制统招。
                8. 不要输出任何个人隐私推断（籍贯、婚育、健康等）。
                """;
    }

    private String userPrompt(String raw) {
        int max = Math.max(100, props.getProfile().getMaxInputChars());
        return "渠道结构化字段（JSON）：\n" + truncate(raw, max);
    }

    // ------------------------------------------------------------ 落库

    /** 校验后写入标量列；不合范围的值一律丢弃，宁缺毋滥。 */
    private void applyProfile(Candidate candidate, JsonNode profile) {
        candidate.setProfileJson(truncate(profile.toString(), 60000));
        candidate.setProfileModel(firstNonBlank(props.getProfile().getModel(), aiConfig.aiModelName));

        Integer age = integer(profile, "age");
        candidate.setProfileAge(age != null && age >= MIN_AGE && age <= MAX_AGE ? age : null);

        Integer years = integer(profile, "workYears");
        candidate.setProfileWorkYears(years != null && years >= 0 && years <= MAX_WORK_YEARS ? years : null);

        String gender = text(profile, "gender");
        candidate.setProfileGender(gender != null && GENDERS.contains(gender) ? gender : null);

        String education = text(profile, "education");
        candidate.setProfileEducation(truncate(education, 64));

        candidate.setProfileSchoolType(truncate(text(profile, "schoolType"), 64));
        candidate.setProfileIsPrivateUndergrad(bool(profile, "isPrivateUndergrad"));
        candidate.setProfileIsUnified(bool(profile, "isFullTimeUnified"));
        candidate.setProfileLocation(truncate(text(profile, "location"), 128));

        Integer salaryMin = integer(profile, "salaryExpectMin");
        Integer salaryMax = integer(profile, "salaryExpectMax");
        candidate.setProfileSalaryMin(validSalary(salaryMin));
        candidate.setProfileSalaryMax(validSalary(salaryMax));
        // 模型只给一个值时补齐另一端，避免区间相容判断退化成"缺失"。
        if (candidate.getProfileSalaryMin() == null && candidate.getProfileSalaryMax() != null) {
            candidate.setProfileSalaryMin(candidate.getProfileSalaryMax());
        }
        if (candidate.getProfileSalaryMax() == null && candidate.getProfileSalaryMin() != null) {
            candidate.setProfileSalaryMax(candidate.getProfileSalaryMin());
        }

        List<String> jobNature = strings(profile, "jobNature");
        candidate.setProfileJobNature(truncate(jobNature.isEmpty() ? null : jobNature.get(0), 64));
        String jobSearchStatus = text(profile, "jobSearchStatus");
        if (jobSearchStatus == null) {
            List<String> statuses = strings(profile, "jobSearchStatus");
            jobSearchStatus = statuses.isEmpty() ? null : statuses.get(0);
        }
        candidate.setProfileJobSearchStatus(truncate(jobSearchStatus, 64));
    }

    /** 标签子表整表重写：重抽时旧维度必须清掉，否则降级匹配会命中早已不存在的技能。 */
    private void writeTags(Integer candidateId, JsonNode profile) {
        tags.deleteByCandidateId(candidateId);
        List<CandidateProfileTag> rows = new ArrayList<>();
        addTags(rows, candidateId, CandidateProfileTag.DIM_SKILLS, strings(profile, "skills"));
        addTags(rows, candidateId, CandidateProfileTag.DIM_INDUSTRIES, strings(profile, "industries"));
        addTags(rows, candidateId, CandidateProfileTag.DIM_EXPECTED_JOBS, strings(profile, "expectedJobs"));
        addTags(rows, candidateId, CandidateProfileTag.DIM_JOB_NATURE, strings(profile, "jobNature"));
        addTags(rows, candidateId, CandidateProfileTag.DIM_LOCATION, strings(profile, "location"));
        addTags(rows, candidateId, CandidateProfileTag.DIM_JOB_SEARCH_STATUS, strings(profile, "jobSearchStatus"));
        String education = text(profile, "education");
        if (education != null && EDUCATIONS.contains(education)) {
            addTags(rows, candidateId, CandidateProfileTag.DIM_EDUCATION, List.of(education));
        }
        String schoolType = text(profile, "schoolType");
        if (schoolType != null) {
            addTags(rows, candidateId, CandidateProfileTag.DIM_SCHOOL_TYPE, List.of(schoolType));
        }
        if (!rows.isEmpty()) {
            tags.saveAll(rows);
        }
    }

    private void addTags(List<CandidateProfileTag> rows, Integer candidateId, String dim, List<String> values) {
        Set<String> unique = new LinkedHashSet<>();
        for (String value : values) {
            String trimmed = value == null ? "" : value.trim();
            if (trimmed.isEmpty() || trimmed.length() > MAX_TAG_LENGTH) {
                continue;
            }
            unique.add(trimmed);
            if (unique.size() >= MAX_TAGS_PER_DIM) {
                break;
            }
        }
        for (String value : unique) {
            rows.add(new CandidateProfileTag(candidateId, dim, value));
        }
    }

    private void copyProfile(Candidate from, Candidate to) {
        to.setProfileJson(from.getProfileJson());
        to.setProfileAge(from.getProfileAge());
        to.setProfileWorkYears(from.getProfileWorkYears());
        to.setProfileGender(from.getProfileGender());
        to.setProfileEducation(from.getProfileEducation());
        to.setProfileSchoolType(from.getProfileSchoolType());
        to.setProfileIsPrivateUndergrad(from.getProfileIsPrivateUndergrad());
        to.setProfileIsUnified(from.getProfileIsUnified());
        to.setProfileLocation(from.getProfileLocation());
        to.setProfileSalaryMin(from.getProfileSalaryMin());
        to.setProfileSalaryMax(from.getProfileSalaryMax());
        to.setProfileJobNature(from.getProfileJobNature());
        to.setProfileJobSearchStatus(from.getProfileJobSearchStatus());
        to.setProfileModel(from.getProfileModel());
        to.setProfileExtractedAt(Instant.now());
        to.setProfileStatus(CandidateProfileStatus.DONE);
        to.setProfileError(null);
        to.setUpdatedAt(Instant.now());
        candidates.save(to);

        tags.deleteByCandidateId(to.getId());
        List<CandidateProfileTag> copied = new ArrayList<>();
        for (CandidateProfileTag tag : tags.findByCandidateId(from.getId())) {
            copied.add(new CandidateProfileTag(to.getId(), tag.getDim(), tag.getTagValue()));
        }
        if (!copied.isEmpty()) {
            tags.saveAll(copied);
        }
    }

    // ------------------------------------------------------------ JSON 取值与校验

    private static Integer validSalary(Integer value) {
        return value != null && value > 0 && value <= MAX_SALARY ? value : null;
    }

    private static Integer integer(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isIntegralNumber() && value.canConvertToInt()) {
            return value.intValue();
        }
        if (value.isTextual()) {
            // 模型偶尔把数字写成 "4" 或 "4年"，尽力取前导数字而不是整条丢弃。
            String text = value.asText().trim();
            int end = 0;
            while (end < text.length() && Character.isDigit(text.charAt(end))) {
                end++;
            }
            if (end > 0) {
                try {
                    return Integer.parseInt(text.substring(0, end));
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    private static Boolean bool(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isBoolean()) {
            return value.booleanValue();
        }
        if (value.isTextual()) {
            String text = value.asText().trim();
            if ("true".equalsIgnoreCase(text) || "是".equals(text) || "yes".equalsIgnoreCase(text)) {
                return Boolean.TRUE;
            }
            if ("false".equalsIgnoreCase(text) || "否".equals(text) || "no".equalsIgnoreCase(text)) {
                return Boolean.FALSE;
            }
        }
        return null;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isTextual()) {
            return null;
        }
        String text = value.asText().trim();
        if (text.isEmpty() || "null".equalsIgnoreCase(text) || "未知".equals(text) || "-".equals(text)) {
            return null;
        }
        return text;
    }

    private static List<String> strings(JsonNode node, String field) {
        JsonNode value = node.path(field);
        List<String> result = new ArrayList<>();
        if (value.isArray()) {
            for (JsonNode item : value) {
                if (item.isTextual()) {
                    String text = item.asText().trim();
                    if (!text.isEmpty()) {
                        result.add(text);
                    }
                }
            }
            return result;
        }
        String single = text(node, field);
        if (single != null) {
            result.add(single);
        }
        return result;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }

    private static String rootMessage(Throwable error) {
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
    }
}
