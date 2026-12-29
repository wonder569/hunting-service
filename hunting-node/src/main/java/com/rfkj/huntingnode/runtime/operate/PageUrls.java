package com.rfkj.huntingnode.runtime.operate;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * URL 解析与归一化：补全协议、host 提取、去跟踪参数后生成可比对的键。
 */
final class PageUrls {

    private PageUrls() {
    }

    static String absoluteUrl(String url) {
        String target = url == null ? "" : url.trim();
        if (target.isEmpty()) {
            throw new IllegalArgumentException("url 不能为空");
        }
        return target.contains("://") ? target : "https://" + target;
    }

    /**
     * URL 归一化：scheme/host 小写、去默认端口、去 fragment、去路径尾斜杠、
     * 丢弃配置的跟踪参数并把剩余 query 按字典序排序。业务参数一律保留，
     * 因此 ?id=1 与 ?id=2 仍被视为不同页面。无法解析时退化为小写原串。
     */
    static String normalizeUrl(String url, Set<String> ignoredQueryParams) {
        if (url == null) return "";
        String raw = url.trim();
        if (raw.isEmpty()) return "";
        try {
            URI uri = new URI(encodeIllegal(raw));
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (host.isEmpty()) return raw.toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            boolean defaultPort = port < 0
                    || ("http".equals(scheme) && port == 80)
                    || ("https".equals(scheme) && port == 443);
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            while (path.length() > 1 && path.endsWith("/")) {
                path = path.substring(0, path.length() - 1);
            }
            if (path.isEmpty()) path = "/";
            StringBuilder sb = new StringBuilder(scheme).append("://").append(host);
            if (!defaultPort) sb.append(':').append(port);
            sb.append(path);
            String query = normalizeQuery(uri.getRawQuery(), ignoredQueryParams);
            if (!query.isEmpty()) sb.append('?').append(query);
            return sb.toString();
        } catch (URISyntaxException e) {
            return raw.toLowerCase(Locale.ROOT);
        }
    }

    /** 落定态比对键：归一化后去掉 query，只留 scheme://host[:port]/path。 */
    static String pathKey(String url, Set<String> ignoredQueryParams) {
        String normalized = normalizeUrl(url, ignoredQueryParams);
        int q = normalized.indexOf('?');
        return q < 0 ? normalized : normalized.substring(0, q);
    }

    static String hostOf(String url) {
        if (url == null || url.isBlank()) return "";
        try {
            String host = new URI(encodeIllegal(url.trim())).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (URISyntaxException e) {
            return "";
        }
    }

    private static String normalizeQuery(String rawQuery, Set<String> ignored) {
        if (rawQuery == null || rawQuery.isEmpty()) return "";
        List<String> kept = new ArrayList<>();
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String name = (eq < 0 ? pair : pair.substring(0, eq)).toLowerCase(Locale.ROOT);
            if (ignored.contains(name)) continue;
            kept.add(pair);
        }
        Collections.sort(kept);
        return String.join("&", kept);
    }

    /** 把空格与非 ASCII 字符按 UTF-8 百分号编码，避免含中文的 URL 直接解析失败导致归一化退化。 */
    private static String encodeIllegal(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (byte b : raw.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            if (c <= 0x20 || c >= 0x7F) {
                sb.append('%').append(String.format("%02X", c));
            } else {
                sb.append((char) c);
            }
        }
        return sb.toString();
    }
}
