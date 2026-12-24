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
import java.util.Base64;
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

    /** 页面内导航后探测"主框架是否真的开始加载"的窗口：未启动说明被 beforeunload/CSP 拦下，尽快失败。 */
    private static final long NAV_START_PROBE_MS = 2_000;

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
    private final long pageLoadTimeoutMs;

    /** 当前附加的页面 Target 与 flatten sessionId：切标签页时整体替换。 */
    private volatile String targetId;
    private volatile String sessionId;
    /** 主框架 id：只有主框架开始加载才算一次导航，iframe 加载不应触发导航等待。 */
    private volatile String mainFrameId = "";
    /** 点击后探测“是否发生导航”的窗口；SPA 路由跳转可能晚于默认 150ms 才发起。 */
    private volatile long clickNavProbeMs = 150;
    /** Network 域是否已启用：切标签页后需要在新会话上重新启用，否则在途请求监测会失效。 */
    private volatile boolean networkEnabled;

    private volatile boolean closed;

    /** 主框架 id 跟踪订阅：close() 时取消，避免连接复用场景下留下监听器。 */
    private final Runnable mainFrameTracker;

    private ChromeBrowser(Process process, CdpConnection connection, String targetId,
                          String sessionId, long pageLoadTimeoutMs) {
        this.process = process;
        this.connection = connection;
        this.targetId = targetId;
        this.sessionId = sessionId;
        this.pageLoadTimeoutMs = pageLoadTimeoutMs;
        // 跨进程导航后主框架 id 可能变化：用 frameNavigated（无 parentId 即主框架）持续校正，
        // 否则 LoadWaiter 会拿旧 id 过滤掉真正的导航，点击后不再等待加载。
        this.mainFrameTracker = connection.addListener(node -> {
            // 必须显式取字段：构造参数 sessionId 会遮蔽字段，直接写 sessionId 会把初始会话固化进闭包
            if (!ChromeBrowser.this.sessionId.equals(node.path("sessionId").asText())) return;
            if (!"Page.frameNavigated".equals(node.path("method").asText())) return;
            JsonNode frame = node.path("params").path("frame");
            if (!frame.path("parentId").asText("").isEmpty()) return;
            String id = frame.path("id").asText("");
            if (!id.isEmpty()) mainFrameId = id;
        });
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

        CdpConnection connection = null;
        try {
            int port = awaitDevToolsPort(process, portFile);
            String wsPath = awaitDevToolsWsPath(portFile);
            connection = CdpConnection.connect(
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
            browser.mainFrameId = resolveMainFrameId(browser);
            try {
                ObjectNode script = MAPPER.createObjectNode();
                script.put("source", STEALTH_JS);
                browser.sendPage("Page.addScriptToEvaluateOnNewDocument", script);
            } catch (Exception e) {
                log.debug("注入初始化脚本失败: {}", e.getMessage());
            }
            browser.activateMain();
            // 端口是 --remote-debugging-port=0 随机分配的，只落在 Profile 的 DevToolsActivePort 里，
            // 打出来便于人工用 DevTools 接上去看现场（排查布局/截图问题时尤其有用）
            log.info("CDP 调试就绪 ==> pid={}, port={}, profile={}",
                    process.pid(), port, profileDir.toAbsolutePath());
            log.info("CDP 调试入口 ==> http://127.0.0.1:{}/json/list , ws://127.0.0.1:{}{}",
                    port, port, wsPath);
            return browser;
        } catch (RuntimeException e) {
            // 先关连接再杀进程：否则 WebSocket 与 HttpClient 线程会随失败的启动一起泄漏。
            closeQuietly(connection);
            terminateProcess(process);
            throw e;
        }
    }

    /** 取主框架 id；失败时留空，LoadWaiter 退化为接受任意 frame 开始加载的旧行为。 */
    private static String resolveMainFrameId(ChromeBrowser browser) {
        try {
            JsonNode tree = browser.sendPage("Page.getFrameTree", MAPPER.createObjectNode());
            return tree.path("frameTree").path("frame").path("id").asText("");
        } catch (Exception e) {
            log.debug("获取主框架 id 失败: {}", e.getMessage());
            return "";
        }
    }

    private static void closeQuietly(CdpConnection connection) {
        if (connection == null) return;
        try {
            connection.close();
        } catch (Exception ignored) {
        }
    }

    /**
     * 结束浏览器进程树：Chrome 会派生 renderer / gpu 等子进程，必须在杀父进程之前收集
     * descendants，否则子进程被重新挂到别的父进程下就再也枚举不到，会留下孤儿进程。
     */
    private static void terminateProcess(Process process) {
        if (process == null) return;
        List<ProcessHandle> children;
        try {
            children = process.descendants().toList();
        } catch (Exception e) {
            children = List.of();
        }
        try {
            process.destroyForcibly();
        } catch (Exception ignored) {
        }
        for (ProcessHandle child : children) {
            try {
                child.destroyForcibly();
            } catch (Exception ignored) {
            }
        }
        try {
            // 等进程真正退出，避免 Profile 目录仍被占用导致下次启动失败
            process.waitFor(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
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

    /**
     * 选择初始页面 Target：优先复用启动时打开的 about:blank 空白页；
     * 找不到就显式新建，避免附加到 Profile 会话恢复出来的历史标签页上。
     */
    private static String findOrCreatePageTarget(CdpConnection connection) {
        JsonNode targets = connection.send("Target.getTargets", null, null, COMMAND_TIMEOUT).path("targetInfos");
        for (JsonNode target : targets) {
            if (!"page".equals(target.path("type").asText())) continue;
            String url = target.path("url").asText("");
            if ("about:blank".equals(url)) {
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

    /** 点击后探测导航的窗口毫秒数；SPA 站点可调大（如 300~500）以免漏判跳转。 */
    public long getClickNavProbeMs() {
        return clickNavProbeMs;
    }

    public void setClickNavProbeMs(long clickNavProbeMs) {
        this.clickNavProbeMs = Math.max(0, clickNavProbeMs);
    }

    /** 启用 Network 域（在途请求监测需要）。 */
    public void enableNetwork() {
        sendPage("Network.enable", MAPPER.createObjectNode());
        networkEnabled = true;
    }

    /**
     * 浏览器是否已不可用：自身已关闭、CDP 连接断开（含 onError/onClose）或进程已退出，
     * 任一成立即为真。上层据此丢弃实例，而不是继续往死连接上发命令。
     */
    public boolean isClosed() {
        return closed || connection.isClosed() || !process.isAlive();
    }

    private void ensureOpen() {
        if (isClosed()) throw new IllegalStateException("browser closed");
    }

    // ---------------------------------------------------------------- evaluate

    private JsonNode evaluateNode(String expression, boolean returnByValue) {
        return evaluateNode(expression, returnByValue, false, COMMAND_TIMEOUT);
    }

    private JsonNode evaluateNode(String expression, boolean returnByValue, boolean awaitPromise, Duration timeout) {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("expression", expression);
        params.put("returnByValue", returnByValue);
        params.put("awaitPromise", awaitPromise);
        // 只调用 Runtime.evaluate，不调用 Runtime.enable，减少可被页面探测的 CDP 开关
        JsonNode result = sendPage("Runtime.evaluate", params, timeout);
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
        JsonNode result = evaluateNode(expression, true);
        // awaitPromise=false 时 Promise 会被序列化成 {}，静默返回空值比报错更难排查
        if ("Promise".equals(result.path("className").asText(""))) {
            throw new CdpException("表达式返回 Promise，同步取值只会得到空对象；请改用 evaluateAwait / executeAsyncScript");
        }
        return toJava(result);
    }

    /** 执行表达式并等待 Promise 落定后取值（awaitPromise=true），超时用页面加载超时。 */
    public Object evaluateAwait(String expression) {
        return evaluateAwait(expression, pageLoadTimeoutMs);
    }

    /** 执行表达式并等待 Promise 落定后取值；Promise reject 会作为 JS 异常抛出。 */
    public Object evaluateAwait(String expression, long timeoutMs) {
        return toJava(evaluateNode(expression, true, true, Duration.ofMillis(timeoutMs)));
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

    /**
     * 页面内导航（location.assign）：以当前页为 Referer 来源，Sec-Fetch-Site 是
     * same-origin / same-site / cross-site，而不是 Page.navigate 的 none，更接近真人点链接。
     * 仅 hash 变化属同文档导航，不触发 load 事件，赋值后即返回。
     *
     * <p>注意：Runtime.evaluate 没有 user activation，因此不会带 Sec-Fetch-User: ?1；
     * 需要该特征时应改用真实点击站内链接。</p>
     */
    public void navigateInPage(String url) {
        navigateInPage(url, pageLoadTimeoutMs);
    }

    public void navigateInPage(String url, long timeoutMs) {
        ensureOpen();
        String before = currentUrl();
        String literal = jsQuote(url);
        if (!before.isEmpty() && withoutFragment(before).equals(withoutFragment(url))) {
            evaluateValue("location.assign(" + literal + ")");
            return;
        }
        LoadWaiter waiter = new LoadWaiter();
        try {
            try {
                evaluateValue("location.assign(" + literal + ")");
            } catch (RuntimeException e) {
                // 导航提交后旧执行上下文被销毁，取返回值失败属正常现象，继续等加载
                log.debug("页面内导航已触发，读取返回值失败: {}", e.getMessage());
            }
            // 主框架迟迟不开始加载说明导航被拦下（beforeunload 取消 / CSP navigate-to），
            // 尽快失败让调用方回退 Page.navigate，而不是白等一个完整加载超时。
            long probeDeadline = System.currentTimeMillis() + NAV_START_PROBE_MS;
            while (!waiter.started.get() && System.currentTimeMillis() < probeDeadline) {
                sleep(50);
            }
            if (!waiter.started.get()) {
                throw new CdpException("页面内导航未触发: " + url);
            }
            waiter.awaitLoad(timeoutMs, true, "页面内导航超时: " + url);
        } finally {
            waiter.close();
        }
    }

    private static String withoutFragment(String url) {
        if (url == null) return "";
        int idx = url.indexOf('#');
        return idx < 0 ? url : url.substring(0, idx);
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

    // ---------------------------------------------------------------- artifacts

    /** 视口截图（PNG 字节）。产物不进 JSON，由上层上传后以引用返回。 */
    public byte[] screenshot() {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("format", "png");
        return captureScreenshot(params);
    }

    /**
     * 整页截图：按 CSS 内容尺寸裁剪并允许超出视口捕获。
     * 优先用 cssContentSize（CSS 像素），旧版协议退回 contentSize。
     */
    public byte[] screenshotFullPage() {
        JsonNode metrics = sendPage("Page.getLayoutMetrics", MAPPER.createObjectNode());
        JsonNode size = metrics.path("cssContentSize");
        if (size.isMissingNode() || size.isNull()) {
            size = metrics.path("contentSize");
        }
        double width = size.path("width").asDouble(0);
        double height = size.path("height").asDouble(0);
        ObjectNode params = MAPPER.createObjectNode();
        params.put("format", "png");
        params.put("captureBeyondViewport", true);
        if (width > 0 && height > 0) {
            params.set("clip", screenshotClip(0, 0, width, height));
        }
        return captureScreenshot(params);
    }

    /**
     * 按 CSS 像素矩形裁剪截图，clip 的 scale 固定 1。
     * 注意：页面存在缩放（DPR≠1 或浏览器缩放）时 clip 坐标会整体偏移，且超屏需 captureBeyondViewport 重排；
     * 元素完整截图请使用 {@code BrowserOperate.screenshotElement} 的视口抓帧拼接实现。
     */
    public byte[] screenshotRegion(double x, double y, double width, double height) {
        if (width <= 0 || height <= 0) {
            throw new CdpException("截图区域宽高必须大于 0: width=" + width + ", height=" + height);
        }
        ObjectNode params = MAPPER.createObjectNode();
        params.put("format", "png");
        params.put("captureBeyondViewport", true);
        params.set("clip", screenshotClip(x, y, width, height));
        return captureScreenshot(params);
    }

    private ObjectNode screenshotClip(double x, double y, double width, double height) {
        ObjectNode clip = MAPPER.createObjectNode();
        clip.put("x", x);
        clip.put("y", y);
        clip.put("width", width);
        clip.put("height", height);
        clip.put("scale", 1);
        return clip;
    }

    private byte[] captureScreenshot(ObjectNode params) {
        ensureOpen();
        // 长页面整页截图可能超过默认 30s 命令超时，单独放宽
        JsonNode result = sendPage("Page.captureScreenshot", params, Duration.ofSeconds(60));
        String data = result.path("data").asText("");
        if (data.isEmpty()) {
            throw new CdpException("截图失败：Page.captureScreenshot 未返回 data");
        }
        try {
            return Base64.getDecoder().decode(data);
        } catch (IllegalArgumentException e) {
            throw new CdpException("截图 base64 解码失败", e);
        }
    }

    /**
     * 打开一次下载监测：下载目录指到本次调用独占的空目录，返回的 monitor 用完必须 close，
     * close 会把目录指回 baseDirectory 而不是 Chrome 默认行为（默认会弹"另存为"卡死自动化）。
     */
    public DownloadMonitor openDownloadMonitor(Path directory, Path baseDirectory) {
        ensureOpen();
        return new DownloadMonitor(this, directory, baseDirectory);
    }

    // ---------------------------------------------------------------- input

    public void dispatchMouseClick(double x, double y, long navTimeoutMs) {
        dispatchMouseClick(x, y, navTimeoutMs, 0);
    }

    /**
     * 点击指定坐标：按下与抬起之间保持 pressDurationMs（拟人按压时长），
     * 随后在实例配置的探测窗口内判断是否触发整页导航并等待加载完成。
     */
    public void dispatchMouseClick(double x, double y, long navTimeoutMs, long pressDurationMs) {
        dispatchMouseClick(x, y, navTimeoutMs, pressDurationMs, clickNavProbeMs);
    }

    /**
     * 点击指定坐标，并显式指定导航探测窗口 navProbeMs：
     * SPA 路由跳转往往晚于默认 150ms 才发起，窗口太短会漏判导航、提前返回。
     */
    public void dispatchMouseClick(double x, double y, long navTimeoutMs, long pressDurationMs, long navProbeMs) {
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
            long probeDeadline = System.currentTimeMillis() + Math.max(0, navProbeMs);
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

    /**
     * 关闭指定标签页。不允许关闭当前正在操作的标签页——那会让会话失去附着目标，
     * 要关当前页得先 switchToTab 到别的页签。
     *
     * @return true 表示确实发出了关闭命令；目标不存在或就是当前页时返回 false
     */
    public boolean closeTab(String targetIdToClose) {
        ensureOpen();
        if (targetIdToClose == null || targetIdToClose.isBlank()) {
            throw new IllegalArgumentException("targetId 不能为空");
        }
        if (targetIdToClose.equals(targetId)) return false;
        if (!listTabs().contains(targetIdToClose)) return false;
        ObjectNode params = MAPPER.createObjectNode();
        params.put("targetId", targetIdToClose);
        connection.send("Target.closeTarget", params, null, COMMAND_TIMEOUT);
        return true;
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

    /** 当前所有 page 标签页的 targetId（顺序即 Chrome 返回顺序）。 */
    public List<String> listTabs() {
        return getWindowHandles();
    }

    /**
     * 切换到指定标签页：附加新 Target 并接管后续所有页面命令。
     * 新会话上重新启用 Page 域、按需启用 Network 域、重注入初始化脚本并刷新主框架 id，
     * 成功后分离旧会话；中途失败则回滚到旧会话，不留半切换状态。
     *
     * @return 新的 flatten sessionId
     */
    public String switchToTab(String newTargetId) {
        ensureOpen();
        if (newTargetId == null || newTargetId.isBlank()) {
            throw new IllegalArgumentException("targetId 不能为空");
        }
        if (newTargetId.equals(targetId)) return sessionId;

        ObjectNode attach = MAPPER.createObjectNode();
        attach.put("targetId", newTargetId);
        attach.put("flatten", true);
        String newSid = connection.send("Target.attachToTarget", attach, null, COMMAND_TIMEOUT)
                .path("sessionId").asText();
        if (newSid == null || newSid.isBlank()) {
            throw new CdpException("附加页面 Target 失败: " + newTargetId);
        }

        String oldTargetId = targetId;
        String oldSid = sessionId;
        String oldMainFrameId = mainFrameId;
        targetId = newTargetId;
        sessionId = newSid;
        try {
            sendPage("Page.enable", MAPPER.createObjectNode());
            if (networkEnabled) {
                sendPage("Network.enable", MAPPER.createObjectNode());
            }
            mainFrameId = resolveMainFrameId(this);
            try {
                ObjectNode script = MAPPER.createObjectNode();
                script.put("source", STEALTH_JS);
                sendPage("Page.addScriptToEvaluateOnNewDocument", script);
            } catch (Exception e) {
                log.debug("注入初始化脚本失败: {}", e.getMessage());
            }
            activateMain();
        } catch (RuntimeException e) {
            targetId = oldTargetId;
            sessionId = oldSid;
            mainFrameId = oldMainFrameId;
            detachQuietly(newSid);
            throw e;
        }
        detachQuietly(oldSid);
        return newSid;
    }

    private void detachQuietly(String sid) {
        if (sid == null || sid.isBlank()) return;
        try {
            ObjectNode params = MAPPER.createObjectNode();
            params.put("sessionId", sid);
            connection.send("Target.detachFromTarget", params, null, COMMAND_TIMEOUT);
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
            mainFrameTracker.run();
        } catch (Exception ignored) {
        }
        try {
            connection.send("Browser.close", null, null, Duration.ofSeconds(2));
        } catch (Exception ignored) {
        }
        closeQuietly(connection);
        // 统一走进程树清理：Browser.close 已让进程退出时 descendants 为空、destroyForcibly 是空操作；
        // 没退出则连子进程一起强杀，并等待真正退出，避免孤儿 renderer 与 Profile 目录被占用。
        terminateProcess(process);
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
                    // iframe 加载同样会发这个事件；只有主框架开始加载才算一次导航，
                    // 否则广告/埋点 iframe 会让点击误判为跳转并白等一个加载超时。
                    String frameId = node.path("params").path("frameId").asText("");
                    String main = mainFrameId;
                    if (main.isEmpty() || main.equals(frameId)) {
                        started.set(true);
                    }
                } else if ("Page.loadEventFired".equals(method)) {
                    // loadEventFired 本身就是主框架事件，无需再过滤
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
