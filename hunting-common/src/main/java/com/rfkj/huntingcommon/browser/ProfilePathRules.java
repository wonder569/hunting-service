package com.rfkj.huntingcommon.browser;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 浏览器 Profile 目录的统一规则。
 *
 * <p>规则：{@code ${profileRoot}/${accountNumber}_${channelKey}}。账号和渠道 URL
 * 创建后不能修改，因此同一账号在同一渠道下始终使用同一个 Profile 目录；节点启动浏览器时
 * 直接把这个目录作为 {@code --user-data-dir}。</p>
 */
public final class ProfilePathRules {

    private static final Pattern SAFE_SEGMENT = Pattern.compile("[0-9A-Za-z_-]+");

    private ProfilePathRules() {
    }

    /**
     * 生成账号+渠道对应的 Profile 标识，例如：
     * {@code 13569829700 + https://rd6.zhaopin.com -> 13569829700_rd6_zhaopin_com}。
     */
    public static String profileKey(String accountNumber, String channelUrl) {
        return normalizeAccount(accountNumber) + "_" + normalizeChannel(channelUrl);
    }

    /** 生成完整的 Profile 目录路径。 */
    public static Path profileDirectory(Path profileRoot, String accountNumber, String channelUrl) {
        return resolveProfileDirectory(profileRoot, profileKey(accountNumber, channelUrl));
    }

    /** 根据 Profile 标识在根目录下定位目录，并校验路径不会跳出根目录。 */
    public static Path resolveProfileDirectory(Path profileRoot, String profileKey) {
        if (profileRoot == null) {
            throw new IllegalArgumentException("Profile 根目录不能为空");
        }
        if (profileKey == null || profileKey.isBlank()) {
            throw new IllegalArgumentException("Profile 标识不能为空");
        }
        String key = profileKey.trim();
        if (!SAFE_SEGMENT.matcher(key).matches()) {
            throw new IllegalArgumentException("Profile 标识非法：" + profileKey);
        }
        Path root = profileRoot.toAbsolutePath().normalize();
        Path directory = root.resolve(key).normalize();
        if (!directory.startsWith(root) || directory.equals(root)) {
            throw new IllegalArgumentException("Profile 目录必须位于根目录内：" + profileKey);
        }
        return directory;
    }

    public static String normalizeAccount(String accountNumber) {
        if (accountNumber == null || accountNumber.isBlank()) {
            throw new IllegalArgumentException("账号不能为空，无法生成 Profile 目录");
        }
        String value = accountNumber.trim();
        String key = value.replaceAll("[^0-9A-Za-z_-]", "_");
        if (key.isEmpty()) {
            throw new IllegalArgumentException("账号无法生成合法的 Profile 标识");
        }
        return key;
    }

    /**
     * 渠道 URL 只取可稳定代表站点的 host，忽略协议、路径、查询参数；
     * 域名中的 {@code .} 转为 {@code _}，保留 {@code -}，避免不同域名清洗后碰撞。
     * 无法解析为 URL 时使用原文本清洗值并追加短 hash。
     */
    public static String normalizeChannel(String channelUrl) {
        if (channelUrl == null || channelUrl.isBlank()) {
            throw new IllegalArgumentException("渠道 URL 不能为空，无法生成 Profile 目录");
        }
        String raw = channelUrl.trim();
        String candidate = raw.contains("://") ? raw : "https://" + raw;
        try {
            URI uri = URI.create(candidate);
            String host = uri.getHost();
            if (host != null && !host.isBlank()) {
                String key = host.toLowerCase(Locale.ROOT)
                        .replace('.', '_')
                        .replaceAll("[^0-9a-z_-]", "_");
                int port = uri.getPort();
                if (port > 0 && port != 80 && port != 443) {
                    key = key + "_" + port;
                }
                if (!key.isEmpty()) {
                    return key;
                }
            }
        } catch (IllegalArgumentException ignored) {
            // 非标准 URL，走下面的兜底规则
        }
        String sanitized = raw.replaceAll("[^0-9A-Za-z_-]", "_");
        if (!sanitized.isEmpty()) {
            return sanitized + "_" + shortHash(raw);
        }
        return "channel_" + shortHash(raw);
    }

    private static String shortHash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 8);
        } catch (Exception e) {
            return Integer.toHexString(value.hashCode());
        }
    }
}
