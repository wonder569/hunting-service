package com.rfkj.huntingnode.cdpsdk;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 枚举操作系统已安装的 Chrome / Edge 可执行文件，按 Chrome 优先、Edge 其次的顺序返回第一个可用项。
 * 不再随节点打包浏览器，避免内置旧版本触发兼容与更新问题。
 */
public final class SystemBrowserResolver {

    private SystemBrowserResolver() {
    }

    /** 返回第一个可用的 Chrome 或 Edge 可执行文件；都未找到时返回 null。 */
    public static Path find() {
        List<Path> found = findAll();
        return found.isEmpty() ? null : found.get(0);
    }

    /** 按优先级返回所有已发现的 Chrome / Edge 可执行文件。 */
    public static List<Path> findAll() {
        Set<Path> result = new LinkedHashSet<>();
        for (String candidate : candidateLocations()) {
            if (candidate == null || candidate.isBlank()) continue;
            Path path = Path.of(candidate.trim().replace("\"", ""));
            if (isUsable(path)) {
                result.add(path.toAbsolutePath().normalize());
            }
        }
        return new ArrayList<>(result);
    }

    private static boolean isUsable(Path path) {
        try {
            return Files.isRegularFile(path) && Files.isReadable(path);
        } catch (Exception e) {
            return false;
        }
    }

    private static List<String> candidateLocations() {
        List<String> candidates = new ArrayList<>();
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            addWindowsCandidates(candidates);
        } else if (os.contains("mac")) {
            addMacCandidates(candidates);
        } else {
            addLinuxCandidates(candidates);
        }
        return candidates;
    }

    private static void addWindowsCandidates(List<String> candidates) {
        List<String> roots = new ArrayList<>();
        addEnv(roots, "ProgramFiles");
        addEnv(roots, "ProgramFiles(x86)");
        addEnv(roots, "ProgramW6432");
        addEnv(roots, "LOCALAPPDATA");
        roots.add("C:\\Program Files");
        roots.add("C:\\Program Files (x86)");

        // 所有来源的 Chrome 都排在 Edge 之前，保证两者都安装时优先使用 Chrome
        // 1. 标准安装目录
        for (String root : roots) {
            candidates.add(root + "\\Google\\Chrome\\Application\\chrome.exe");
        }
        // 2. PATH 环境变量
        addFromPath(candidates, "chrome.exe");

        for (String root : roots) {
            candidates.add(root + "\\Microsoft\\Edge\\Application\\msedge.exe");
        }
        addFromPath(candidates, "msedge.exe");
    }

    private static void addMacCandidates(List<String> candidates) {
        candidates.add("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome");
        candidates.add(System.getProperty("user.home") + "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome");
        candidates.add("/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge");
        candidates.add(System.getProperty("user.home") + "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge");
    }

    private static void addLinuxCandidates(List<String> candidates) {
        addFromPath(candidates,
                "google-chrome", "google-chrome-stable", "chromium", "chromium-browser",
                "microsoft-edge", "microsoft-edge-stable");
        candidates.add("/usr/bin/google-chrome");
        candidates.add("/usr/bin/google-chrome-stable");
        candidates.add("/usr/bin/chromium");
        candidates.add("/opt/microsoft/msedge/msedge");
    }

    private static void addEnv(List<String> roots, String name) {
        String value = System.getenv(name);
        if (value != null && !value.isBlank() && !roots.contains(value)) {
            roots.add(value);
        }
    }

    private static void addFromPath(List<String> candidates, String... fileNames) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null || pathEnv.isBlank()) return;
        String[] dirs = pathEnv.split(Pattern.quote(System.getProperty("path.separator", ";")));
        // 保持 Chrome 优先级高于 Edge：先扫所有 Chrome 文件名，再扫 Edge
        for (String fileName : List.of(fileNames)) {
            for (String dir : dirs) {
                if (dir == null || dir.isBlank()) continue;
                candidates.add(Path.of(dir.trim().replace("\"", "")).resolve(fileName).toString());
            }
        }
    }
}
