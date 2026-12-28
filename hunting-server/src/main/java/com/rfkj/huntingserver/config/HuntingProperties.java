package com.rfkj.huntingserver.config;

import com.rfkj.huntingserver.dto.MatchLevel;
import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 寻人结果集补齐（hunting）相关配置：匹配降级、抢占超时、保留期、回传白名单、画像抽取。
 *
 * <p>MQ 任务是长任务：凑不满 {@code recruitmentMax} 不发 completed，由补齐任务按退避节奏反复尝试，
 * 只有「达标 / 被取消 / 到达 taskEndTime」三种情况才终止。</p>
 */
@Component
@ConfigurationProperties(prefix = "app.hunting")
public class HuntingProperties {

    /** 总开关：关闭后 MQ 消息只落库不回传，补齐任务也不跑。 */
    private boolean enabled = true;

    /** 已配置的 Quartz 定时任务 ID；缺口触发时复用，不创建新任务定义。 */
    private String collectTaskId;

    /** 上传过程中断超过此时限后，标记为结果不明（秒）。 */
    private int claimTimeoutSeconds = 1800;

    /** 未被消费的候选人保留月数，超期置 EXPIRED。 */
    private int expireMonths = 3;

    /** 补齐任务扫描间隔（毫秒）。 */
    private long fulfillIntervalMs = 60000;

    /** 单轮最多处理多少个寻人任务。 */
    private int fulfillMaxTasksPerRound = 20;

    /** 首轮退避秒数；本轮没有新增上传时翻倍，上限 {@link #fulfillMaxBackoffSeconds}。 */
    private int fulfillInitialBackoffSeconds = 300;

    private int fulfillMaxBackoffSeconds = 7200;

    /** 每天最多上传多少份简历，0 表示不限速。 */
    private int dailyUploadLimit = 0;

    private List<String> allowedMimeTypes = List.of("application/pdf", "image/png", "image/jpeg", "image/webp");

    private Match match = new Match();
    private Profile profile = new Profile();

    @PostConstruct
    public void validate() {
        if (fulfillMaxTasksPerRound < 1) {
            throw new IllegalArgumentException("app.hunting.fulfill-max-tasks-per-round 必须大于 0");
        }
        if (claimTimeoutSeconds < 60) {
            throw new IllegalArgumentException("app.hunting.claim-timeout-seconds 不能小于 60");
        }
        if (expireMonths < 1) {
            throw new IllegalArgumentException("app.hunting.expire-months 必须大于 0");
        }
        if (fulfillIntervalMs < 1000) {
            throw new IllegalArgumentException("app.hunting.fulfill-interval-ms 不能小于 1000");
        }
        if (fulfillInitialBackoffSeconds < 1 || fulfillMaxBackoffSeconds < fulfillInitialBackoffSeconds) {
            throw new IllegalArgumentException("app.hunting 退避区间非法");
        }
        if (dailyUploadLimit < 0) {
            throw new IllegalArgumentException("app.hunting.daily-upload-limit 不能为负数");
        }
        match.validate();
        profile.validate();
    }

    /** 匹配降级配置。 */
    public static class Match {

        /** 最低降级档位：L1 全硬过滤 → L2 去行业/学校类型 → L3 只留期望岗位+年限 → L4 只要有简历。 */
        private String minLevel = "L4";

        /** 候选池大小：一次从库里捞多少条 AVAILABLE 记录进内存打分。 */
        private int poolSize = 200;

        /** 同一档位最多补选几轮（抢占失败后从池里补人）。 */
        private int maxClaimRounds = 3;

        public void validate() {
            if (!MatchLevel.isSupported(minLevel)) {
                throw new IllegalArgumentException("app.hunting.match.min-level 只能是 L1/L2/L3/L4，当前：" + minLevel);
            }
            if (poolSize < 1) {
                throw new IllegalArgumentException("app.hunting.match.pool-size 必须大于 0");
            }
            if (maxClaimRounds < 1) {
                throw new IllegalArgumentException("app.hunting.match.max-claim-rounds 必须大于 0");
            }
        }

        public String getMinLevel() {
            return minLevel;
        }

        public void setMinLevel(String minLevel) {
            this.minLevel = minLevel;
        }

        public int getPoolSize() {
            return poolSize;
        }

        public void setPoolSize(int poolSize) {
            this.poolSize = poolSize;
        }

        public int getMaxClaimRounds() {
            return maxClaimRounds;
        }

        public void setMaxClaimRounds(int maxClaimRounds) {
            this.maxClaimRounds = maxClaimRounds;
        }
    }

    /** 画像抽取（LLM 归一化渠道结构化字段）配置。 */
    public static class Profile {

        private boolean enabled = true;
        /** 为空则复用 app.ai-base-url。 */
        private String baseUrl;
        /** 为空则复用 app.ai-model-name。 */
        private String model;
        /** API Key 环境变量名，为空则复用 app.ai-env-name。 */
        private String envName;
        private double temperature = 0.0;
        private int timeoutSeconds = 60;
        /** 输入截断长度：渠道字段可能很长，超出部分丢掉，避免 token 爆炸。 */
        private int maxInputChars = 12000;
        /** 单条候选人最多抽取几次，超出置 FAILED 不再重试。 */
        private int maxAttempts = 2;
        /** 单轮最多处理多少条。 */
        private int batchSize = 20;
        private long intervalMs = 60000;

        public void validate() {
            if (!enabled) {
                return;
            }
            if (timeoutSeconds < 1 || maxAttempts < 1 || batchSize < 1 || intervalMs < 1000) {
                throw new IllegalArgumentException("app.hunting.profile 超时/次数/批量/间隔配置非法");
            }
            if (maxInputChars < 100) {
                throw new IllegalArgumentException("app.hunting.profile.max-input-chars 不能小于 100");
            }
            if (temperature < 0 || temperature > 2) {
                throw new IllegalArgumentException("app.hunting.profile.temperature 必须在 0~2 之间");
            }
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getEnvName() {
            return envName;
        }

        public void setEnvName(String envName) {
            this.envName = envName;
        }

        public double getTemperature() {
            return temperature;
        }

        public void setTemperature(double temperature) {
            this.temperature = temperature;
        }

        public int getTimeoutSeconds() {
            return timeoutSeconds;
        }

        public void setTimeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
        }

        public int getMaxInputChars() {
            return maxInputChars;
        }

        public void setMaxInputChars(int maxInputChars) {
            this.maxInputChars = maxInputChars;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public long getIntervalMs() {
            return intervalMs;
        }

        public void setIntervalMs(long intervalMs) {
            this.intervalMs = intervalMs;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getCollectTaskId() {
        return collectTaskId;
    }

    public void setCollectTaskId(String collectTaskId) {
        this.collectTaskId = collectTaskId;
    }

    public int getClaimTimeoutSeconds() {
        return claimTimeoutSeconds;
    }

    public void setClaimTimeoutSeconds(int claimTimeoutSeconds) {
        this.claimTimeoutSeconds = claimTimeoutSeconds;
    }

    public int getExpireMonths() {
        return expireMonths;
    }

    public void setExpireMonths(int expireMonths) {
        this.expireMonths = expireMonths;
    }

    public long getFulfillIntervalMs() {
        return fulfillIntervalMs;
    }

    public void setFulfillIntervalMs(long fulfillIntervalMs) {
        this.fulfillIntervalMs = fulfillIntervalMs;
    }

    public int getFulfillMaxTasksPerRound() {
        return fulfillMaxTasksPerRound;
    }

    public void setFulfillMaxTasksPerRound(int fulfillMaxTasksPerRound) {
        this.fulfillMaxTasksPerRound = fulfillMaxTasksPerRound;
    }

    public int getFulfillInitialBackoffSeconds() {
        return fulfillInitialBackoffSeconds;
    }

    public void setFulfillInitialBackoffSeconds(int fulfillInitialBackoffSeconds) {
        this.fulfillInitialBackoffSeconds = fulfillInitialBackoffSeconds;
    }

    public int getFulfillMaxBackoffSeconds() {
        return fulfillMaxBackoffSeconds;
    }

    public void setFulfillMaxBackoffSeconds(int fulfillMaxBackoffSeconds) {
        this.fulfillMaxBackoffSeconds = fulfillMaxBackoffSeconds;
    }

    public int getDailyUploadLimit() {
        return dailyUploadLimit;
    }

    public void setDailyUploadLimit(int dailyUploadLimit) {
        this.dailyUploadLimit = dailyUploadLimit;
    }

    public List<String> getAllowedMimeTypes() {
        return allowedMimeTypes;
    }

    public void setAllowedMimeTypes(List<String> allowedMimeTypes) {
        this.allowedMimeTypes = allowedMimeTypes;
    }

    public Match getMatch() {
        return match;
    }

    public void setMatch(Match match) {
        this.match = match;
    }

    public Profile getProfile() {
        return profile;
    }

    public void setProfile(Profile profile) {
        this.profile = profile;
    }
}
