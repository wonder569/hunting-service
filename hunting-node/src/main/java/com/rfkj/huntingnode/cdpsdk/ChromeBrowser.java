package com.rfkj.huntingnode.cdpsdk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 直接通过 CDP 驱动原生 Chrome：
 * <ul>
 *   <li>以 {@code --remote-debugging-port=0} 启动系统 Chrome / Edge，从 Profile 目录的
 *       DevToolsActivePort 读取实际端口，不占用固定端口；</li>
 *   <li>不经 chromedriver，不开启 {@code --enable-automation}，页面无 WebDriver 特征；</li>
 *   <li>所有页面命令走 browser 级 WebSocket + flatten sessionId，支持多标签页。</li>
 * </ul>
 */
public class ChromeBrowser implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ChromeBrowser.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final long CDP_CONNECT_TIMEOUT_MS = 15_000;
    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(30);

    /** 页面加载前注入：保证 navigator.webdriver 不会暴露自动化特征（正常浏览器为 false） */
    private static final String STEALTH_JS = """
            (function () {
              try {
                if (navigator.webdriver) {
                  Object.defineProperty(navigator, 'webdriver', { get: function () { return false; }, configurable: true });
                }
              } catch (e) {}
            })();
            """;

    private final Process process;
    private final CdpConnection connection;
    private final String targetId;
    private final String sessionId;
    private final long pageLoadTimeoutMs;

    private volatile boolean closed;

    private ChromeBrowser(Process process, CdpConnection connection, String targetId,
                          String sessionId, long pageLoadTimeoutMs) {
        this.process = process;
        this.connection = connection;
        this.targetId = targetId;
        this.sessionId = sessionId;
        this.pageLoadTimeoutMs = pageLoadTimeoutMs;
    }

    public static ChromeBrowser launch(String chromeBinary, Path profileDir, long pageLoadTimeoutMs) {
        return launch(chromeBinary, profileDir, pageLoadTimeoutMs, List.of());
    }

    /**
     * 启动 Chrome 并建立 CDP 会话；extraArgs 为附加启动参数（如测试用的 {@code --headless=new}）。
     */
    public static ChromeBrowser launch(String chromeBinary, Path profileDir, long pageLoadTimeoutMs,
                                       List<String> extraArgs) {
        try {
            Files.createDirectories(profileDir);
        } catch (IOException e) {
            throw new IllegalStateException("创建浏览器 Profile 目录失败: " + profileDir, e);
        }
        Path portFile = profileDir.resolve("DevToolsActivePort");
        try {
            Files.deleteIfExists(portFile);
        } catch (IOException e) {
            log.debug("清理旧 DevToolsActivePort 失败: {}", e.getMessage());
        }

        List<String> command = new ArrayList<>();
        command.add(chromeBinary);
        command.add("--remote-debugging-port=0");
        command.add("--remote-allow-origins=*");
        command.add("--user-data-dir=" + profileDir.toAbsolutePath());
        command.add("--no-first-run");
        command.add("--no-default-browser-check");
        // 不传 --enable-automation / --disable-blink-features 等会触发“不受支持的命令行标记”提示条
        // 禁用自动更新/后台网络（与便携版 README 一致）
        command.add("--disable-background-networking");
        command.add("--disable-component-update");
        command.add("--safebrowsing-disable-auto-update");
        command.add("--disable-default-apps");
        command.add("--disable-sync");
        command.add("--disable-domain-reliability");
        command.add("--metrics-recording-only");
        command.add("--disable-features=OptimizationHints,NetworkTimeServiceQuerying");
        command.add("--window-size=1920,1080");
        if (extraArgs != null) {
            command.addAll(extraArgs);
        }
        command.add("about:blank");

        Process process;
        try {
            process = new ProcessBuilder(command)
                    .directory(profileDir.toFile())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
        } catch (IOException e) {
            throw new IllegalStateException("启动 Chrome 失败: " + chromeBinary, e);
        }

        try {
            int port = awaitDevToolsPort(process, portFile);
            String wsPath = awaitDevToolsWsPath(portFile);
            CdpConnection connection = CdpConnection.connect(
                    URI.create("ws://127.0.0.1:" + port + wsPath),
                    Duration.ofMillis(CDP_CONNECT_TIMEOUT_MS));

            String pageTargetId = findOrCreatePageTarget(connection);
            ObjectNode attach = MAPPER.createObjectNode();
            attach.put("targetId", pageTargetId);
            attach.put("flatten", true);
            String sid = connection.send("Target.attachToTarget", attach, null, COMMAND_TIMEOUT)
                    .path("sessionId").asText();
            if (sid == null || sid.isBlank()) {
                throw new CdpException("附加页面 Target 失败: " + pageTargetId);
            }

            ChromeBrowser browser = new ChromeBrowser(process, connection, pageTargetId, sid, pageLoadTimeoutMs);
            // 启用 Page 域用于等待 loadEventFired / frameStartedLoading
            browser.sendPage("Page.enable", MAPPER.createObjectNode());
            try {
                ObjectNode script = MAPPER.createObjectNode();
                script.put("source", STEALTH_JS);
                browser.sendPage("Page.addScriptToEvaluateOnNewDocument", script);
            } catch (Exception e) {
                log.debug("注入初始化脚本失败: {}", e.getMessage());
            }
            browser.activateMain();
            return browser;
        } catch (RuntimeException e) {
            try {
                process.destroyForcibly();
            } catch (Exception ignored) {
            }
            throw e;
        }
    }

    private static int awaitDevToolsPort(Process process, Path portFile) {
        long deadline = System.currentTimeMillis() + CDP_CONNECT_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            if (Files.isRegularFile(portFile)) {
                try {
                    List<String> lines = Files.readAllLines(portFile, StandardCharsets.UTF_8);
                    if (!lines.isEmpty()) {
                        String first = lines.get(0).trim();
                        if (!first.isEmpty()) {
                            return Integer.parseInt(first);
                        }
                    }
                } catch (Exception ignored) {
                    // 文件可能正在写入，重试
                }
            }
            if (!process.isAlive()) {
                throw new IllegalStateException("Chrome 启动后立即退出, exitCode=" + process.exitValue());
            }
            sleep(100);
        }
        throw new IllegalStateException("等待 Chrome 调试端口超时: " + portFile);
    }

    private static String awaitDevToolsWsPath(Path portFile) {
        long deadline = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < deadline) {
            try {
                List<String> lines = Files.readAllLines(portFile, StandardCharsets.UTF_8);
                if (lines.size() >= 2 && !lines.get(1).isBlank()) {
                    return lines.get(1).trim();
                }
            } catch (Exception ignored) {
            }
            sleep(50);
        }
        return "/devtools/browser";
    }

    private static String findOrCreatePageTarget(CdpConnection connection) {
        JsonNode targets = connection.send("Target.getTargets", null, null, COMMAND_TIMEOUT).path("targetInfos");
        for (JsonNode target : targets) {
            if ("page".equals(target.path("type").asText())) {
                return target.path("targetId").asText();
            }
        }
        ObjectNode create = MAPPER.createObjectNode();
        create.put("url", "about:blank");
        return connection.send("Target.createTarget", create, null, COMMAND_TIMEOUT)
                .path("targetId").asText();
    }

    // ---------------------------------------------------------------- commands

    public JsonNode sendPage(String method, ObjectNode params) {
        return sendPage(method, params, COMMAND_TIMEOUT);
    }

    public JsonNode sendPage(String method, ObjectNode params, Duration timeout) {
        ensureOpen();
        return connection.send(method, params, sessionId, timeout);
    }

    public CdpConnection getConnection() {
        return connection;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getTargetId() {
        return targetId;
    }

    public long getPageLoadTimeoutMs() {
        return pageLoadTimeoutMs;
    }

    /** 启用 Network 域（在途请求监测需要）。 */
    public void enableNetwork() {
        sendPage("Network.enable", MAPPER.createObjectNode());
    }

    private void ensureOpen() {
        if (closed) throw new IllegalStateException("browser closed");
    }

    // ---------------------------------------------------------------- evaluate

    private JsonNode evaluateNode(String expression, boolean returnByValue) {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("expression", expression);
        params.put("returnByValue", returnByValue);
        params.put("awaitPromise", false);
        // 只调用 Runtime.evaluate，不调用 Runtime.enable，减少可被页面探测的 CDP 开关
        JsonNode result = sendPage("Runtime.evaluate", params);
        checkException(result);
        return result.path("result");
    }

    private void checkException(JsonNode result) {
        JsonNode exceptionDetails = result.get("exceptionDetails");
        if (exceptionDetails == null || exceptionDetails.isNull()) return;
        String message = exceptionDetails.path("exception").path("description").asText(null);
        if (message == null || message.isBlank()) {
            message = exceptionDetails.path("text").asText("JS 执行异常");
        }
        throw new CdpException(message);
    }

    private Object toJava(JsonNode remoteObject) {
        if (remoteObject == null || remoteObject.isMissingNode() || remoteObject.isNull()) return null;
        String type = remoteObject.path("type").asText("");
        if ("undefined".equals(type)) return null;
        if ("object".equals(type) && "null".equals(remoteObject.path("subtype").asText(""))) return null;
        JsonNode value = remoteObject.get("value");
        if (value == null || value.isNull()) return null;
        return MAPPER.convertValue(value, Object.class);
    }

    /** 执行表达式并返回 JSON 可序列化的值（returnByValue）。 */
    public Object evaluateValue(String expression) {
        return toJava(evaluateNode(expression, true));
    }

    public String evaluateString(String expression) {
        Object value = evaluateValue(expression);
        return value == null ? null : value.toString();
    }

    /** 执行表达式并返回远端对象 ID（元素等），失败返回 null。 */
    public String evaluateObjectId(String expression) {
        JsonNode result = evaluateNode(expression, false);
        String objectId = result.path("objectId").asText(null);
        return objectId == null || objectId.isBlank() ? null : objectId;
    }

    public void releaseObject(String objectId) {
        if (objectId == null || objectId.isBlank()) return;
        try {
            ObjectNode params = MAPPER.createObjectNode();
            params.put("objectId", objectId);
            sendPage("Runtime.releaseObject", params);
        } catch (Exception ignored) {
        }
    }

    /** 在远端对象（元素）上执行函数，返回 JSON 可序列化结果。 */
    public Object callFunction(String objectId, String functionDeclaration, Object... args) {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("objectId", objectId);
        params.put("functionDeclaration", functionDeclaration);
        ArrayNode arguments = params.putArray("arguments");
        if (args != null) {
            for (Object arg : args) {
                ObjectNode item = arguments.addObject();
                if (arg == null) {
                    item.putNull("value");
                } else {
                    item.set("value", MAPPER.valueToTree(arg));
                }
            }
        }
        params.put("returnByValue", true);
        params.put("awaitPromise", false);
        JsonNode result = sendPage("Runtime.callFunctionOn", params);
        checkException(result);
        return toJava(result.path("result"));
    }

    // ---------------------------------------------------------------- page ops

    public String currentUrl() {
        String url = evaluateString("String(location.href)");
        return url == null ? "" : url;
    }

    public String title() {
        String title = evaluateString("String(document.title)");
        return title == null ? "" : title;
    }

    /**
     * 打开页面并等待 load 完成（与 WebDriver 的 get 语义一致）。
     */
    public void navigate(String url) {
        navigate(url, pageLoadTimeoutMs);
    }

    public void navigate(String url, long timeoutMs) {
        ensureOpen();
        LoadWaiter waiter = new LoadWaiter();
        try {
            ObjectNode params = MAPPER.createObjectNode();
            params.put("url", url);
            JsonNode result = sendPage("Page.navigate", params, Duration.ofMillis(timeoutMs));
            String errorText = result.path("errorText").asText("");
            if (!errorText.isBlank()) {
                throw new CdpException("页面打开失败: " + errorText + " (" + url + ")");
            }
            // 同文档导航（如仅 hash 变化）不会触发 loaderId / load 事件
            if (result.path("loaderId").asText("").isBlank()) {
                return;
            }
            waiter.awaitLoad(timeoutMs, true, "页面加载超时: " + url);
        } finally {
            waiter.close();
        }
    }

    public void reload() {
        reload(pageLoadTimeoutMs);
    }

    public void reload(long timeoutMs) {
        ensureOpen();
        LoadWaiter waiter = new LoadWaiter();
        try {
            sendPage("Page.reload", MAPPER.createObjectNode(), Duration.ofMillis(timeoutMs));
            waiter.awaitLoad(timeoutMs, true, "页面刷新超时");
        } finally {
            waiter.close();
        }
    }

    public void goBack() {
        goBack(pageLoadTimeoutMs);
    }

    public void goBack(long timeoutMs) {
        ensureOpen();
        JsonNode history = sendPage("Page.getNavigationHistory", MAPPER.createObjectNode());
        int currentIndex = history.path("currentIndex").asInt(-1);
        JsonNode entries = history.path("entries");
        if (currentIndex <= 0 || entries.size() < currentIndex) {
            return;
        }
        JsonNode entry = entries.get(currentIndex - 1);
        String targetUrl = entry.path("url").asText("");
        ObjectNode params = MAPPER.createObjectNode();
        params.put("entryId", entry.path("id").asInt());
        sendPage("Page.navigateToHistoryEntry", params, Duration.ofMillis(timeoutMs));

        // 历史回退可能命中 bfcache（不触发 loadEventFired），以 URL + readyState 判定就绪
        String targetLiteral = jsQuote(targetUrl);
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try {
                Object ready = evaluateValue(
                        "document.readyState === 'complete' && location.href === " + targetLiteral);
                if (Boolean.TRUE.equals(ready)) return;
            } catch (Exception ignored) {
                // 上下文切换中，继续轮询
            }
            sleep(100);
        }
        throw new CdpException("页面后退超时 (" + timeoutMs + "ms)");
    }

    private static String jsQuote(String value) {
        try {
            return MAPPER.writeValueAsString(value == null ? "" : value);
        } catch (Exception e) {
            return "\"\"";
        }
    }

    // ---------------------------------------------------------------- input

    public void dispatchMouseClick(double x, double y, long navTimeoutMs) {
        dispatchMouseClick(x, y, navTimeoutMs, 0);
    }

    /**
     * 点击指定坐标：按下与抬起之间保持 pressDurationMs（拟人按压时长），
     * 随后短探测是否触发整页导航并等待加载完成。
     */
    public void dispatchMouseClick(double x, double y, long navTimeoutMs, long pressDurationMs) {
        ensureOpen();
        LoadWaiter waiter = new LoadWaiter();
        try {
            dispatchMouse("mouseMoved", x, y, false);
            dispatchMouse("mousePressed", x, y, true);
            if (pressDurationMs > 0) {
                sleep(pressDurationMs);
            }
            dispatchMouse("mouseReleased", x, y, false);
            // 点击可能触发整页跳转：短探测是否进入导航，进入后等 load 完成
            long probeDeadline = System.currentTimeMillis() + 150;
            while (!waiter.started.get() && System.currentTimeMillis() < probeDeadline) {
                sleep(10);
            }
            if (waiter.started.get()) {
                try {
                    waiter.awaitLoad(navTimeoutMs, false, null);
                } catch (Exception e) {
                    log.warn("点击后等待页面加载失败: url={}, msg={}", safeCurrentUrl(), e.getMessage());
                }
            }
        } finally {
            waiter.close();
        }
    }

    public void dispatchMouseMove(double x, double y) {
        ensureOpen();
        dispatchMouse("mouseMoved", x, y, false);
    }

    /** 滚轮滚动（正 deltaY 向下、正 deltaX 向右），产生受信任的 wheel 事件。 */
    public void dispatchMouseWheel(double x, double y, double deltaX, double deltaY) {
        ensureOpen();
        ObjectNode params = MAPPER.createObjectNode();
        params.put("type", "mouseWheel");
        params.put("x", x);
        params.put("y", y);
        params.put("deltaX", deltaX);
        params.put("deltaY", deltaY);
        sendPage("Input.dispatchMouseEvent", params);
    }

    private void dispatchMouse(String type, double x, double y, boolean pressed) {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("type", type);
        params.put("x", x);
        params.put("y", y);
        if (!"mouseMoved".equals(type)) {
            params.put("button", "left");
            params.put("clickCount", 1);
        }
        if (pressed) {
            params.put("buttons", 1);
        }
        sendPage("Input.dispatchMouseEvent", params);
    }

    public void insertText(String text) {
        ensureOpen();
        ObjectNode params = MAPPER.createObjectNode();
        params.put("text", text);
        sendPage("Input.insertText", params);
    }

    /**
     * 模拟单字符输入：ASCII 可打印字符走 keyDown/keyUp（带 text），按住 holdMs；
     * 非 ASCII（如中文）使用 insertText 提交。
     */
    public void typeChar(String ch, long holdMs) {
        ensureOpen();
        if (ch == null || ch.isEmpty()) return;
        if (ch.length() == 1 && ch.charAt(0) >= 0x20 && ch.charAt(0) <= 0x7e) {
            char c = ch.charAt(0);
            String key = String.valueOf(c);
            String code = "";
            int vk = 0;
            int modifiers = 0;
            if (c >= 'a' && c <= 'z') {
                code = "Key" + Character.toUpperCase(c);
                vk = Character.toUpperCase(c);
            } else if (c >= 'A' && c <= 'Z') {
                code = "Key" + c;
                vk = c;
                modifiers = 8;
            } else if (c >= '0' && c <= '9') {
                code = "Digit" + c;
                vk = c;
            } else if (c == ' ') {
                code = "Space";
                vk = 32;
            }
            ObjectNode down = keyEvent("keyDown", key, code, vk, modifiers);
            down.put("text", key);
            down.put("unmodifiedText", key);
            sendPage("Input.dispatchKeyEvent", down);
            if (holdMs > 0) {
                sleep(holdMs);
            }
            sendPage("Input.dispatchKeyEvent", keyEvent("keyUp", key, code, vk, modifiers));
        } else {
            if (holdMs > 0) {
                sleep(holdMs);
            }
            insertText(ch);
        }
    }

    public void pressKey(String key, String code, int virtualKeyCode) {
        pressKey(key, code, virtualKeyCode, 0);
    }

    public void pressKey(String key, String code, int virtualKeyCode, long holdMs) {
        ensureOpen();
        sendPage("Input.dispatchKeyEvent", keyEvent("rawKeyDown", key, code, virtualKeyCode, 0));
        if (holdMs > 0) {
            sleep(holdMs);
        }
        sendPage("Input.dispatchKeyEvent", keyEvent("keyUp", key, code, virtualKeyCode, 0));
    }

    private static ObjectNode keyEvent(String type, String key, String code, int virtualKeyCode, int modifiers) {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("type", type);
        params.put("key", key);
        params.put("code", code);
        params.put("windowsVirtualKeyCode", virtualKeyCode);
        params.put("nativeVirtualKeyCode", virtualKeyCode);
        if (modifiers != 0) {
            params.put("modifiers", modifiers);
        }
        return params;
    }

    // ---------------------------------------------------------------- tabs

    public List<String> getWindowHandles() {
        ensureOpen();
        List<String> handles = new ArrayList<>();
        JsonNode targets = connection.send("Target.getTargets", null, null, COMMAND_TIMEOUT).path("targetInfos");
        for (JsonNode target : targets) {
            if ("page".equals(target.path("type").asText())) {
                handles.add(target.path("targetId").asText());
            }
        }
        return handles;
    }

    /** 关闭除主标签页外的所有 page 标签页。 */
    public void closeOtherTabs() {
        ensureOpen();
        JsonNode targets = connection.send("Target.getTargets", null, null, COMMAND_TIMEOUT).path("targetInfos");
        for (JsonNode target : targets) {
            if (!"page".equals(target.path("type").asText())) continue;
            String id = target.path("targetId").asText();
            if (id.equals(targetId)) continue;
            try {
                ObjectNode params = MAPPER.createObjectNode();
                params.put("targetId", id);
                connection.send("Target.closeTarget", params, null, COMMAND_TIMEOUT);
            } catch (Exception ignored) {
            }
        }
    }

    public void activateMain() {
        ensureOpen();
        try {
            ObjectNode params = MAPPER.createObjectNode();
            params.put("targetId", targetId);
            connection.send("Target.activateTarget", params, null, COMMAND_TIMEOUT);
        } catch (Exception ignored) {
        }
    }

    private String safeCurrentUrl() {
        try {
            return currentUrl();
        } catch (Exception e) {
            return "";
        }
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        try {
            connection.send("Browser.close", null, null, Duration.ofSeconds(2));
        } catch (Exception ignored) {
        }
        try {
            connection.close();
        } catch (Exception ignored) {
        }
        try {
            if (!process.waitFor(3, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        } catch (Exception e) {
            process.destroyForcibly();
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待时被中断", e);
        }
    }

    /**
     * 监听当前页面会话的加载事件：记录是否开始导航，并提供等待 load 完成的 Future。
     */
    private final class LoadWaiter implements AutoCloseable {

        private final AtomicBoolean started = new AtomicBoolean(false);
        private final CompletableFuture<Void> loaded = new CompletableFuture<>();
        private final Runnable unsubscribe;

        LoadWaiter() {
            this.unsubscribe = connection.addListener(node -> {
                if (!sessionId.equals(node.path("sessionId").asText())) return;
                String method = node.path("method").asText();
                if ("Page.frameStartedLoading".equals(method)) {
                    started.set(true);
                } else if ("Page.loadEventFired".equals(method)) {
                    loaded.complete(null);
                }
            });
        }

        void awaitLoad(long timeoutMs, boolean throwOnTimeout, String timeoutMessage) {
            try {
                loaded.get(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                if (throwOnTimeout) {
                    throw new CdpException(timeoutMessage + " (" + timeoutMs + "ms)");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CdpException("等待页面加载被中断", e);
            } catch (Exception e) {
                // 连接关闭等异常，交给调用方后续命令感知
            }
        }

        @Override
        public void close() {
            unsubscribe.run();
        }
    }
}
