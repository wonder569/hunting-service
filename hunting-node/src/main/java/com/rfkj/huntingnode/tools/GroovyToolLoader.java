package com.rfkj.huntingnode.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import groovy.lang.Binding;
import groovy.lang.Closure;
import groovy.util.GroovyScriptEngine;
import org.codehaus.groovy.control.CompilerConfiguration;
import org.codehaus.groovy.control.customizers.ImportCustomizer;
import io.modelcontextprotocol.server.McpServerFeatures;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.edge.EdgeDriver;
import org.openqa.selenium.edge.EdgeOptions;
import org.openqa.selenium.firefox.FirefoxDriver;
import org.openqa.selenium.firefox.FirefoxOptions;
import org.openqa.selenium.interactions.Actions;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.Select;
import org.openqa.selenium.support.ui.WebDriverWait;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.io.File;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;

/**
 * 从目录加载 Groovy 脚本并注册为 MCP 工具。
 * 检测层：Webhook 主动推送为主（GroovyToolWebhookController），定时轮询指纹校验兜底；
 * 本地 WatchService 可选（hunting.tools.watch.enabled）。
 * 所有信号收敛到 reload()，由指纹 diff 保证幂等，避免重复通知。
 * STREAMABLE 协议下 addTool/removeTool 会由 MCP SDK 自动推送 tools/list_changed。
 * 脚本约定：文件最后一句 return 一个 Map，包含 name / description / inputSchema / handler。
 */
@Component
public class GroovyToolLoader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(GroovyToolLoader.class);

    private final McpSyncServer server;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Path toolsDir;
    /** 工具名 -> 脚本内容指纹，仅内容变化时才重建工具 */
    private final Map<String, String> registered = new HashMap<>();

    private WatchService watchService;
    private Thread watcher;
    private ScheduledExecutorService poller;

    private final boolean watchEnabled;
    private final boolean pollEnabled;
    private final long pollIntervalMs;

    public GroovyToolLoader(ObjectProvider<McpSyncServer> serverProvider,
                            @Value("${hunting.tools.dir:groovy-tools}") String dir,
                            @Value("${hunting.tools.watch.enabled:false}") boolean watchEnabled,
                            @Value("${hunting.tools.poll.enabled:true}") boolean pollEnabled,
                            @Value("${hunting.tools.poll.interval-ms:30000}") long pollIntervalMs) {
        this.server = serverProvider.getIfAvailable();
        if (this.server == null) {
            throw new IllegalStateException(
                    "McpSyncServer 不可用，请确认 spring.ai.mcp.server.protocol=STREAMABLE");
        }
        this.toolsDir = resolveToolsDir(dir);
        this.watchEnabled = watchEnabled;
        this.pollEnabled = pollEnabled;
        this.pollIntervalMs = pollIntervalMs;
    }

    /**
     * IDE 从父模块启动时工作目录可能不是本模块，导致相对路径指向错误位置。
     * 优先使用 classpath 定位到的模块根目录，并挑选实际含 .groovy 文件的目录。
     */
    private static Path resolveToolsDir(String dir) {
        Path relative = Path.of(dir);
        if (relative.isAbsolute()) {
            return relative.normalize();
        }
        List<Path> candidates = new ArrayList<>();
        try {
            URL location = GroovyToolLoader.class.getProtectionDomain().getCodeSource().getLocation();
            Path classes = Path.of(location.toURI()).toAbsolutePath().normalize();
            Path root = classes;
            if (root.getFileName() != null && root.getFileName().toString().equals("classes")) {
                root = root.getParent().getParent(); // target/classes -> 模块根
            } else if (root.getFileName() != null && root.getFileName().toString().equals("bin")) {
                root = root.getParent(); // bin -> 模块根
            }
            candidates.add(root.resolve(relative).normalize());
        } catch (Exception ignored) {
        }
        candidates.add(relative.toAbsolutePath().normalize()); // 兜底：进程工作目录

        for (Path candidate : candidates) {
            if (hasGroovyFiles(candidate)) {
                return candidate;
            }
        }
        return candidates.get(0);
    }

    private static boolean hasGroovyFiles(Path dir) {
        if (!Files.isDirectory(dir)) {
            return false;
        }
        try (var stream = Files.list(dir)) {
            return stream.anyMatch(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".groovy"));
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            Files.createDirectories(toolsDir);
            reloadAll();
            if (watchEnabled) {
                startWatcher();
            }
            if (pollEnabled) {
                startPoller();
            }
            log.info("Groovy 工具目录: {} | Webhook 已启用 | 本地监听={} | 轮询校验={} ({}ms)",
                    toolsDir, watchEnabled, pollEnabled, pollIntervalMs);
        } catch (Exception e) {
            log.error("Groovy 工具加载器启动失败", e);
        }
    }

    /**
     * 将数据库脚本同步到本地工具目录。数据库脚本使用固定文件名，避免标题中的特殊字符
     * 影响路径；同步完成后再走统一 reload 流程注册 MCP 工具。
     */
    public synchronized void syncDatabaseScript(String action, Integer id, String content) {
        if (id == null) {
            throw new IllegalArgumentException("数据库脚本 id 不能为空");
        }
        Path target = toolsDir.resolve("db-tool-" + id + ".groovy").normalize();
        if (!toolsDir.equals(target.getParent())) {
            throw new IllegalArgumentException("非法脚本路径");
        }
        try {
            if ("remove".equalsIgnoreCase(action)) {
                Files.deleteIfExists(target);
            } else if (content != null) {
                Path temporary = Files.createTempFile(toolsDir, ".db-tool-" + id + "-", ".tmp");
                try {
                    Files.writeString(temporary, content, StandardCharsets.UTF_8,
                            StandardOpenOption.TRUNCATE_EXISTING);
                    try {
                        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING,
                                StandardCopyOption.ATOMIC_MOVE);
                    } catch (AtomicMoveNotSupportedException ignored) {
                        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                } finally {
                    Files.deleteIfExists(temporary);
                }
            }
            reloadAll();
        } catch (Exception e) {
            throw new IllegalStateException("同步数据库 Groovy 脚本失败: " + id, e);
        }
    }

    /** 对外统一入口：HTTP Webhook 与定时轮询均调用此方法 */
    public void reload() {
        reloadAll();
    }

    /** 当前工具名列表，供 Webhook 返回结果 */
    public List<String> toolNames() {
        return server.listTools().stream().map(McpSchema.Tool::name).toList();
    }

    private void startPoller() {
        poller = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "groovy-tools-poller");
            t.setDaemon(true);
            return t;
        });
        poller.scheduleWithFixedDelay(() -> {
            try {
                reloadAll();
            } catch (Exception e) {
                log.warn("定时轮询校验失败", e);
            }
        }, pollIntervalMs, pollIntervalMs, TimeUnit.MILLISECONDS);
    }

    private synchronized void reloadAll() {
        File[] files = toolsDir.toFile().listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".groovy"));
        if (files == null) {
            return;
        }
        Arrays.sort(files, Comparator.comparing(File::getName));

        // 每次重新创建引擎，避免使用旧脚本编译缓存
        GroovyScriptEngine engine;
        try {
            engine = createGroovyScriptEngine(toolsDir);
        } catch (Exception e) {
            log.error("创建 GroovyScriptEngine 失败", e);
            return;
        }

        Map<String, McpServerFeatures.SyncToolSpecification> desired = new LinkedHashMap<>();
        Map<String, String> fingerprints = new HashMap<>();

        for (File file : files) {
            try {
                Object result = engine.run(file.getName(), createGroovyBinding());
                if (!(result instanceof Map<?, ?> def)) {
                    log.warn("脚本 {} 未返回 Map，跳过", file.getName());
                    continue;
                }

                String name = def.get("name") == null ? null : String.valueOf(def.get("name"));
                if (name == null || name.isBlank()) {
                    log.warn("脚本 {} 缺少 name，跳过", file.getName());
                    continue;
                }

                String description = def.get("description") == null ? "" : String.valueOf(def.get("description"));
                Map<String, Object> inputSchema = def.get("inputSchema") instanceof Map<?, ?> schema
                        ? castMap(schema)
                        : Map.of("type", "object", "properties", Map.of());

                if (!(def.get("handler") instanceof Closure<?> closure)) {
                    log.warn("脚本 {} 缺少 handler 闭包，跳过", file.getName());
                    continue;
                }

                McpSchema.Tool tool = McpSchema.Tool.builder(name)
                        .description(description)
                        .inputSchema(inputSchema)
                        .build();

                BiFunction<McpSyncServerExchange, McpSchema.CallToolRequest, McpSchema.CallToolResult> handler =
                        (exchange, req) -> invoke(closure, req);

                desired.put(name, McpServerFeatures.SyncToolSpecification.builder()
                        .tool(tool)
                        .callHandler(handler)
                        .build());
                fingerprints.put(name, sha256(file.toPath()));
            } catch (Exception e) {
                log.warn("加载脚本 {} 失败，跳过", file.getName(), e);
            }
        }

        // 移除已删除/改名的工具
        for (String name : new ArrayList<>(registered.keySet())) {
            if (!desired.containsKey(name)) {
                safeRemove(name);
            }
        }
        // 仅重建内容变化的工具；MCP SDK 会自动推送 tools/list_changed
        for (Map.Entry<String, McpServerFeatures.SyncToolSpecification> entry : desired.entrySet()) {
            String name = entry.getKey();
            String fingerprint = fingerprints.get(name);
            if (fingerprint.equals(registered.get(name))) {
                continue;
            }
            if (registered.containsKey(name)) {
                safeRemove(name);
            }
            try {
                server.addTool(entry.getValue());
                registered.put(name, fingerprint);
                log.info("已加载 Groovy 工具: {}", name);
            } catch (Exception e) {
                log.warn("注册 Groovy 工具 {} 失败", name, e);
            }
        }
        log.info("当前 MCP 工具列表: {}", server.listTools().stream().map(McpSchema.Tool::name).toList());
    }

    /**
     * Creates the script engine with Selenium 4 packages available without explicit imports.
     *
     * <p>The scripts are loaded from a remote/user-managed directory, so relying on the
     * application classpath alone is not enough for a good editing experience: Groovy does
     * not automatically import Selenium classes.  The import customizer makes common Selenium
     * 4 APIs usable directly, for example {@code new ChromeDriver()} and
     * {@code By.cssSelector("...")}.</p>
     */
    static GroovyScriptEngine createGroovyScriptEngine(Path scriptDirectory) throws Exception {
        GroovyScriptEngine engine = new GroovyScriptEngine(new URL[]{scriptDirectory.toUri().toURL()});

        ImportCustomizer seleniumImports = new ImportCustomizer()
                .addStarImports(
                        "org.openqa.selenium",
                        "org.openqa.selenium.chrome",
                        "org.openqa.selenium.edge",
                        "org.openqa.selenium.firefox",
                        "org.openqa.selenium.ie",
                        "org.openqa.selenium.remote",
                        "org.openqa.selenium.safari",
                        "org.openqa.selenium.support",
                        "org.openqa.selenium.support.ui",
                        "org.openqa.selenium.interactions"
                )
                .addStaticStars("org.openqa.selenium.support.ui.ExpectedConditions");

        CompilerConfiguration configuration = new CompilerConfiguration();
        // GroovyScriptEngine 默认使用系统编码；Windows 中文环境可能按 GBK 读取 UTF-8
        // 的数据库脚本，导致工具描述和字符串出现“浣跨敤...”乱码。
        configuration.setSourceEncoding(StandardCharsets.UTF_8.name());
        configuration.addCompilationCustomizers(seleniumImports);
        engine.setConfig(configuration);
        return engine;
    }

    /**
     * Creates the shared script context.  The class aliases make the common Selenium 4 types
     * available even to scripts that are evaluated from a remote directory and do not declare
     * imports themselves; the compiler imports above cover the rest of the Selenium API.
     */
    static Binding createGroovyBinding() {
        Binding binding = new Binding();
        binding.setVariable("By", By.class);
        binding.setVariable("WebDriver", WebDriver.class);
        binding.setVariable("WebElement", WebElement.class);
        binding.setVariable("JavascriptExecutor", JavascriptExecutor.class);
        binding.setVariable("ChromeDriver", ChromeDriver.class);
        binding.setVariable("ChromeOptions", ChromeOptions.class);
        binding.setVariable("EdgeDriver", EdgeDriver.class);
        binding.setVariable("EdgeOptions", EdgeOptions.class);
        binding.setVariable("FirefoxDriver", FirefoxDriver.class);
        binding.setVariable("FirefoxOptions", FirefoxOptions.class);
        binding.setVariable("Actions", Actions.class);
        binding.setVariable("Select", Select.class);
        binding.setVariable("WebDriverWait", WebDriverWait.class);
        binding.setVariable("ExpectedConditions", ExpectedConditions.class);
        return binding;
    }

    private static String sha256(Path path) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            return UUID.randomUUID().toString(); // 读取失败时强制重建
        }
    }

    private void safeRemove(String name) {
        try {
            server.removeTool(name);
            registered.remove(name);
            log.info("已移除 Groovy 工具: {}", name);
        } catch (Exception e) {
            log.warn("移除 Groovy 工具 {} 失败", name, e);
        }
    }

    private McpSchema.CallToolResult invoke(Closure<?> closure, McpSchema.CallToolRequest req) {
        try {
            Map<String, Object> args = req.arguments() == null ? Map.of() : req.arguments();
            Object out = closure.call(args);
            McpSchema.CallToolResult.Builder builder = McpSchema.CallToolResult.builder()
                    .addTextContent(toText(out));
            if (out instanceof Map<?, ?> map) {
                builder.structuredContent(castMap(map));
            }
            return builder.build();
        } catch (Exception e) {
            log.warn("执行 Groovy 工具 {} 失败", req.name(), e);
            return McpSchema.CallToolResult.builder()
                    .addTextContent("脚本执行失败: " + e.getMessage())
                    .isError(true)
                    .build();
        }
    }

    private String toText(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof CharSequence) {
            return value.toString();
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    private void startWatcher() throws Exception {
        watchService = FileSystems.getDefault().newWatchService();
        toolsDir.register(watchService,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_MODIFY,
                StandardWatchEventKinds.ENTRY_DELETE);

        watcher = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                WatchKey key;
                try {
                    key = watchService.take();
                } catch (Exception e) {
                    break;
                }
                boolean changed = false;
                for (WatchEvent<?> event : key.pollEvents()) {
                    Object context = event.context();
                    if (context != null && context.toString().toLowerCase(Locale.ROOT).endsWith(".groovy")) {
                        changed = true;
                    }
                }
                key.reset();
                if (changed) {
                    try {
                        Thread.sleep(500); // 编辑器保存常连续触发多次事件，做去抖
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    // 丢弃去抖期间堆积的重复事件，只重载一次
                    WatchKey pending;
                    while ((pending = watchService.poll()) != null) {
                        pending.pollEvents();
                        pending.reset();
                    }
                    log.info("检测到 Groovy 脚本变更，重新加载...");
                    reloadAll();
                }
            }
        }, "groovy-tools-watcher");
        watcher.setDaemon(true);
        watcher.start();
    }

    @PreDestroy
    public void stop() {
        if (watchService != null) {
            try {
                watchService.close();
            } catch (Exception ignored) {
            }
        }
        if (watcher != null) {
            watcher.interrupt();
        }
        if (poller != null) {
            poller.shutdownNow();
        }
    }
}
