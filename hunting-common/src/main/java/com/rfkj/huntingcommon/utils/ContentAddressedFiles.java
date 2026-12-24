package com.rfkj.huntingcommon.utils;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 内容寻址文件落盘规则：节点本地产物缓存与服务端产物存储共用同一套命名与校验，
 * 避免两侧各写一份 sha256/原子写入/路径穿越校验。
 *
 * <p>文件名固定为 {@code {sha256}.{ext}}：相同内容重复写入天然幂等去重，
 * 且文件名不含任何用户可控字符串，从根上消除路径穿越与非法文件名。</p>
 *
 * <p>扩展名只允许小写字母数字（1~8 位）。{@code svg} 与 {@code html} 不在默认 MIME 映射的
 * 推荐范围内——它们以 inline 方式从服务端同源返回时会执行脚本，属于存储型 XSS 载体，
 * 调用方若要放行必须自行改为 attachment 下载。</p>
 */
public final class ContentAddressedFiles {

    /** 落盘文件名白名单：64 位小写十六进制 sha256 + 受限扩展名。 */
    private static final Pattern STORED_NAME = Pattern.compile("^[0-9a-f]{64}\\.[a-z0-9]{1,8}$");
    private static final Pattern EXTENSION = Pattern.compile("^[a-z0-9]{1,8}$");

    private static final Map<String, String> MIME_BY_EXTENSION = Map.ofEntries(
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("webp", "image/webp"),
            Map.entry("gif", "image/gif"),
            Map.entry("bmp", "image/bmp"),
            Map.entry("pdf", "application/pdf"),
            Map.entry("doc", "application/msword"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("txt", "text/plain; charset=UTF-8"),
            Map.entry("csv", "text/csv; charset=UTF-8"),
            Map.entry("json", "application/json"),
            Map.entry("zip", "application/zip"),
            Map.entry("mp4", "video/mp4"),
            Map.entry("webm", "video/webm"),
            Map.entry("mp3", "audio/mpeg"));

    private static final Map<String, String> EXTENSION_BY_MIME = Map.ofEntries(
            Map.entry("image/png", "png"),
            Map.entry("image/jpeg", "jpg"),
            Map.entry("image/webp", "webp"),
            Map.entry("image/gif", "gif"),
            Map.entry("image/bmp", "bmp"),
            Map.entry("application/pdf", "pdf"),
            Map.entry("application/msword", "doc"),
            Map.entry("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "docx"),
            Map.entry("application/vnd.ms-excel", "xls"),
            Map.entry("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xlsx"),
            Map.entry("text/plain", "txt"),
            Map.entry("text/csv", "csv"),
            Map.entry("application/json", "json"),
            Map.entry("application/zip", "zip"),
            Map.entry("video/mp4", "mp4"),
            Map.entry("video/webm", "webm"),
            Map.entry("audio/mpeg", "mp3"));

    private ContentAddressedFiles() {
    }

    /** 一次落盘的结果：绝对路径、文件名、内容摘要与字节数。 */
    public record Stored(Path path, String fileName, String sha256, long size) {
    }

    public static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 算法不可用", e);
        }
    }

    /** 校验并归一化扩展名（去点、转小写）；非法时抛 IllegalArgumentException。 */
    public static String normalizeExtension(String extension) {
        String raw = extension == null ? "" : extension.trim().toLowerCase(Locale.ROOT);
        if (raw.startsWith(".")) {
            raw = raw.substring(1);
        }
        if (!EXTENSION.matcher(raw).matches()) {
            throw new IllegalArgumentException("非法的文件扩展名：" + extension);
        }
        return raw;
    }

    /**
     * 由 MIME 推断扩展名：忽略 {@code ; charset=...} 等参数，未知类型返回空串，
     * 由调用方决定是拒绝还是退回 octet-stream。
     */
    public static String extensionForMime(String mimeType) {
        String base = baseMime(mimeType);
        return EXTENSION_BY_MIME.getOrDefault(base, "");
    }

    /** 由扩展名推断 MIME；未知返回 {@code application/octet-stream}。 */
    public static String mimeForExtension(String extension) {
        String raw = extension == null ? "" : extension.trim().toLowerCase(Locale.ROOT);
        if (raw.startsWith(".")) {
            raw = raw.substring(1);
        }
        return MIME_BY_EXTENSION.getOrDefault(raw, "application/octet-stream");
    }

    /** 去掉 MIME 的参数部分并转小写，例如 {@code text/plain; charset=UTF-8 -> text/plain}。 */
    public static String baseMime(String mimeType) {
        String raw = mimeType == null ? "" : mimeType.trim().toLowerCase(Locale.ROOT);
        int semicolon = raw.indexOf(';');
        return (semicolon < 0 ? raw : raw.substring(0, semicolon)).trim();
    }

    public static String storedName(String sha256, String extension) {
        return sha256 + "." + normalizeExtension(extension);
    }

    public static boolean isStoredName(String fileName) {
        return fileName != null && STORED_NAME.matcher(fileName).matches();
    }

    /**
     * 内容寻址落盘：已存在同摘要文件时直接复用（幂等），否则写临时文件再原子改名，
     * 避免读到半截文件。根目录不存在时自动创建。
     *
     * @throws IOException              写入失败
     * @throws IllegalArgumentException 扩展名非法
     */
    public static Stored store(Path root, byte[] content, String extension) throws IOException {
        if (root == null) {
            throw new IllegalArgumentException("存储根目录不能为空");
        }
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("文件内容不能为空");
        }
        String ext = normalizeExtension(extension);
        String digest = sha256(content);
        String fileName = digest + "." + ext;
        Path directory = root.toAbsolutePath().normalize();
        Path target = directory.resolve(fileName).normalize();
        if (!target.startsWith(directory)) {
            throw new IllegalArgumentException("产物路径必须位于存储根目录内：" + fileName);
        }
        Files.createDirectories(directory);
        if (!Files.isRegularFile(target)) {
            Path temp = Files.createTempFile(directory, ".upload-", ".tmp");
            try {
                Files.write(temp, content, StandardOpenOption.TRUNCATE_EXISTING);
                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        }
        return new Stored(target, fileName, digest, content.length);
    }

    /**
     * 按文件名在根目录内定位文件：文件名不匹配白名单、跳出根目录或不是普通文件时返回 null，
     * 由调用方转成 404，不抛异常。
     */
    public static Path resolve(Path root, String fileName) {
        if (root == null || !isStoredName(fileName)) {
            return null;
        }
        Path directory = root.toAbsolutePath().normalize();
        Path file = directory.resolve(fileName).normalize();
        if (!file.startsWith(directory) || !Files.isRegularFile(file)) {
            return null;
        }
        return file;
    }
}