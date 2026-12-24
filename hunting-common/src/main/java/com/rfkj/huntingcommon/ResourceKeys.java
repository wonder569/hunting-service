package com.rfkj.huntingcommon;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 账号 + 渠道 → 资源键的唯一规则，服务端与节点共用。
 *
 * <p>资源键同时用于两处：节点侧浏览器 Profile 目录名（{@code ~/.hunting/profiles/<key>}）
 * 与服务端侧 MCP 客户端缓存键。两侧必须算出同一个键，否则同一账号渠道会落到不同 Profile，
 * 登录态无法复用。</p>
 *
 * <p>规则：{@code <account>_<channelHost>}，渠道只取 host（忽略协议、路径、查询参数），
 * 转小写并把 {@code .} 换成 {@code _}，保留 {@code -}；非默认端口追加 {@code _<port>}。
 * 账号与渠道创建后不可修改，因此键是稳定的。无法解析出 host 时退回清洗原文 + 短 hash，
 * 保证不会抛异常也不会与其它渠道碰撞。</p>
 */
public final class ResourceKeys {

    /** 资源键只允许这些字符，避免路径穿越与非法目录名。 */
    private static final Pattern SAFE_SEGMENT = Pattern.compile("[0-9A-Za-z_-]+");
    /** 账号 + 渠道组合键长度上限，兼顾文件系统与日志可读性。 */
    private static final int MAX_KEY_LENGTH = 240;

    private ResourceKeys() {
    }

    /**
     * 生成账号 + 渠道的资源键，例如
     * {@code 13569829700 + https://rd6.zhaopin.com -> 13569829700_rd6_zhaopin_com}。
     */
    public static String profileKey(String accountNumber, String channelUrl) {
        String key = normalizeAccount(accountNumber) + "_" + channelKey(channelUrl);
        if (key.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("账号与渠道组合过长，资源键不能超过 " + MAX_KEY_LENGTH + " 个字符");
        }
        return key;
    }

    /** 生成完整的 Profile 目录路径。 */
    public static Path profileDirectory(Path profileRoot, String accountNumber, String channelUrl) {
        return resolveProfileDirectory(profileRoot, profileKey(accountNumber, channelUrl));
    }

    /** 根据资源键在根目录下定位目录，并校验路径不会跳出根目录。 */
    public static Path resolveProfileDirectory(Path profileRoot, String profileKey) {
        if (profileRoot == null) {
            throw new IllegalArgumentException("Profile 根目录不能为空");
        }
        if (profileKey == null || profileKey.isBlank()) {
            throw new IllegalArgumentException("资源键不能为空");
        }
        String key = profileKey.trim();
        if (!SAFE_SEGMENT.matcher(key).matches()) {
            throw new IllegalArgumentException("资源键非法：" + profileKey);
        }
        Path root = profileRoot.toAbsolutePath().normalize();
        Path directory = root.resolve(key).normalize();
        if (!directory.startsWith(root) || directory.equals(root)) {
            throw new IllegalArgumentException("Profile 目录必须位于根目录内：" + profileKey);
        }
        return directory;
    }

    /** 清洗账号标识：保留字母数字与 {@code _ -}，其余字符替换为 {@code _}。 */
    public static String normalizeAccount(String accountNumber) {
        if (accountNumber == null || accountNumber.isBlank()) {
            throw new IllegalArgumentException("账号不能为空，无法生成资源键");
        }
        String key = accountNumber.trim().replaceAll("[^0-9A-Za-z_-]", "_");
        if (key.isEmpty()) {
            throw new IllegalArgumentException("账号无法生成合法的资源键");
        }
        return key;
    }

    /**
     * 渠道键：接受完整 URL（{@code https://host/path}）或裸域名（{@code host}）。
     * 只取 host，忽略协议、端口以外的部分；域名转小写、{@code .} 换 {@code _}。
     */
    public static String channelKey(String channelUrl) {
        if (channelUrl == null || channelUrl.isBlank()) {
            throw new IllegalArgumentException("渠道 URL 不能为空，无法生成资源键");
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
            // 非标准 URL（如 about:blank），走下面的兜底规则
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