package com.rfkj.huntingserver.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 上游智能寻人平台（agent-platform）的对接配置。
 *
 * <p>回传走 HTTP 而不是 MQ：接管回执 POST {@code {prefix}/talent-assets/smart-search/tasks/{taskId}/hunting-callback}，
 * 简历上传 POST {@code {prefix}/internal/hunting/tasks/{taskId}/candidates}（multipart）。</p>
 *
 * <p>鉴权只用 {@code Authorization: Bearer {api-key}}。平台侧的响应约定是 {@code code == 0} 才算成功，
 * 与本服务 {@code ResultDto} 的 code=200 不同，不要混用。</p>
 */
@Component
@ConfigurationProperties(prefix = "app.agent-platform")
public class AgentPlatformProperties {

    /** 关闭后不发起任何回传，只落库（本地联调用）。 */
    private boolean enabled = true;
    private String baseUrl = "";
    private String apiPrefix = "/api/v1";
    /** Bearer Token；为空时从 {@link #apiKeyEnvName} 指定的环境变量读取。 */
    private String apiKey = "";
    private String apiKeyEnvName = "APP_API_KEY";

    private int connectTimeoutMs = 5000;
    private int readTimeoutMs = 60000;
    /** 单份简历上传的最大尝试次数，超出后释放候选人回可用池。 */
    private int maxUploadAttempts = 3;
    /** 回传产物大小上限，超过则视为脏数据不发请求（平台侧一般也有 multipart 限制）。 */
    private int maxUploadFileMb = 30;

    public void validate() {
        if (!enabled) {
            return;
        }
        if (isBlank(baseUrl)) {
            throw new IllegalArgumentException("app.agent-platform.base-url 必填");
        }
        if (isBlank(apiKey) && isBlank(apiKeyEnvName)) {
            throw new IllegalArgumentException("app.agent-platform.api-key 与 api-key-env-name 至少配置一个");
        }
        if (connectTimeoutMs < 1 || readTimeoutMs < 1) {
            throw new IllegalArgumentException("app.agent-platform 超时必须大于 0");
        }
        if (maxUploadAttempts < 1) {
            throw new IllegalArgumentException("app.agent-platform 重试次数必须大于 0");
        }
        if (maxUploadFileMb < 1) {
            throw new IllegalArgumentException("app.agent-platform.max-upload-file-mb 必须大于 0");
        }
    }

    /** 生效的 Bearer Token：显式配置优先，否则取环境变量（密钥不落盘）。 */
    public String resolveApiKey() {
        if (!isBlank(apiKey)) {
            return apiKey.trim();
        }
        String value = isBlank(apiKeyEnvName) ? null : System.getenv(apiKeyEnvName.trim());
        return isBlank(value) ? null : value.trim();
    }

    /** 拼出完整接口地址，容忍 prefix 前后斜杠的各种写法。 */
    public String url(String path) {
        String base = stripTrailingSlash(baseUrl == null ? "" : baseUrl.trim());
        String prefix = apiPrefix == null ? "" : apiPrefix.trim();
        if (!prefix.isEmpty() && !prefix.startsWith("/")) {
            prefix = "/" + prefix;
        }
        prefix = stripTrailingSlash(prefix);
        String suffix = path == null ? "" : path.trim();
        if (!suffix.isEmpty() && !suffix.startsWith("/")) {
            suffix = "/" + suffix;
        }
        return base + prefix + suffix;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String stripTrailingSlash(String value) {
        String result = value;
        while (result.length() > 1 && result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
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

    public String getApiPrefix() {
        return apiPrefix;
    }

    public void setApiPrefix(String apiPrefix) {
        this.apiPrefix = apiPrefix;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getApiKeyEnvName() {
        return apiKeyEnvName;
    }

    public void setApiKeyEnvName(String apiKeyEnvName) {
        this.apiKeyEnvName = apiKeyEnvName;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    public int getMaxUploadAttempts() {
        return maxUploadAttempts;
    }

    public void setMaxUploadAttempts(int maxUploadAttempts) {
        this.maxUploadAttempts = maxUploadAttempts;
    }

    public int getMaxUploadFileMb() {
        return maxUploadFileMb;
    }

    public void setMaxUploadFileMb(int maxUploadFileMb) {
        this.maxUploadFileMb = maxUploadFileMb;
    }
}
