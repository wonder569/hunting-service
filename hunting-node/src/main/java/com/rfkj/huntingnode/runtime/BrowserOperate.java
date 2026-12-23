package com.rfkj.huntingnode.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rfkj.huntingnode.cdpsdk.CdpException;
import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;
import groovy.lang.Closure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Map;
import java.util.function.Function;

/**
 * Groovy 脚本可用的浏览器操作门面（白名单）：只暴露页面操作与查询方法，
 * 不暴露 CDP 连接 / BrowserSession，脚本无法关闭浏览器、切窗口或操作池中实例。
 * 所有方法都必须在 {@link BrowserManage} 的 with/withSession 闭包内同步调用；
 * 闭包返回后句柄即失效，避免脚本把对象存到外部绕过会话锁。
 *
 * <p>底层通过原生 CDP（{@link ChromeBrowser}）驱动 Chrome，不依赖 Selenium/WebDriver。</p>
 */
public class BrowserOperate {

    private static final Logger log = LoggerFactory.getLogger(BrowserOperate.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final long POLL_INTERVAL_MS = 200;

    /** 在页面内查找第一个可见元素，返回元素或 null。 */
    private static final String FIND_VISIBLE_FN = """
            function (selector) {
              var list = document.querySelectorAll(selector);
              for (var i = 0; i < list.length; i++) {
                var el = list[i];
                var rect = el.getBoundingClientRect();
                if (rect.width <= 0 || rect.height <= 0) continue;
                var style = window.getComputedStyle(el);
                if (!style || style.visibility === 'hidden' || style.display === 'none') continue;
                return el;
              }
              return null;
            }
            """;

    /** 元素在视口中的位置与视口尺寸，用于拟人滚动与点击落点计算。 */
    private static final String RECT_FN = """
            function () {
              var r = this.getBoundingClientRect();
              return { x: r.left, y: r.top, w: r.width, h: r.height,
                       vw: window.innerWidth || document.documentElement.clientWidth || 1280,
                       vh: window.innerHeight || document.documentElement.clientHeight || 720 };
            }
            """;

    private static final String FOCUS_AND_SELECT_FN = """
            function () {
              this.focus();
              if (typeof this.select === 'function') {
                try { this.select(); } catch (e) {}
              } else if (this.isContentEditable) {
                var range = document.createRange();
                range.selectNodeContents(this);
                var selection = window.getSelection();
                if (selection) { selection.removeAllRanges(); selection.addRange(range); }
              } else if (typeof this.setSelectionRange === 'function') {
                try { this.setSelectionRange(0, (this.value || '').length); } catch (e) {}
              }
              return true;
            }
            """;

    private static final String SELECT_OPTION_FN = """
            function (kind, target) {
              var options = this.options || [];
              for (var i = 0; i < options.length; i++) {
                var option = options[i];
                var value = kind === 'text' ? (option.text || option.textContent || '').trim() : option.value;
                var matched = kind === 'text' ? value === String(target).trim() : value === target;
                if (matched) {
                  this.selectedIndex = i;
                  this.dispatchEvent(new Event('input', { bubbles: true }));
                  this.dispatchEvent(new Event('change', { bubbles: true }));
                  return true;
                }
              }
              return false;
            }
            """;

    private final BrowserSession session;
    private final HumanBehavior human;

    private volatile boolean active = true;

    BrowserOperate(BrowserSession session) {
        this(session, HumanBehavior.defaults());
    }

    BrowserOperate(BrowserSession session, HumanBehavior human) {
        this.session = session;
        this.human = human != null ? human : HumanBehavior.defaults();
    }

    /** 闭包结束后由 BrowserManage 调用，使泄漏到外部的句柄不可再使用。 */
    void invalidate() {
        this.active = false;
    }

    private void ensureActive() {
        if (!active) {
            throw new IllegalStateException("浏览器操作句柄已失效：只能在 browserManage.with/withSession 闭包内使用");
        }
    }

    private ChromeBrowser page() {
        ensureActive();
        return session.getPage();
    }

    private static void requireSelector(String selector) {
        if (selector == null || selector.isBlank()) {
            throw new IllegalArgumentException("selector 不能为空");
        }
    }

    private static void requireTimeout(long timeoutSeconds) {
        if (timeoutSeconds < 0) {
            throw new IllegalArgumentException("timeoutSeconds 不能小于 0");
        }
    }

    private static String jsString(String value) {
        try {
            return MAPPER.writeValueAsString(value == null ? "" : value);
        } catch (Exception e) {
            throw new IllegalArgumentException("字符串无法序列化", e);
        }
    }

    /** 打开页面（无协议时自动补 https://），返回最终地址（可能已重定向）。 */
    public String open(String url) {
        String target = url == null ? "" : url.trim();
        if (target.isEmpty()) {
            throw new IllegalArgumentException("url 不能为空");
        }
        if (!target.contains("://")) {
            target = "https://" + target;
        }
        ChromeBrowser p = page();
        human.pauseBeforeAction();
        p.navigate(target);
        return p.currentUrl();
    }

    /**
     * 打开页面并等待业务就绪元素可见（SPA 依赖异步渲染，load 完成不代表页面可操作）。
     * readySelector 为空时退化为普通 open。
     */
    public String open(String url, String readySelector, long timeoutSeconds) {
        open(url);
        if (readySelector != null && !readySelector.isBlank()) {
            page().releaseObject(awaitVisibleObjectId(readySelector, timeoutSeconds));
        }
        return page().currentUrl();
    }

    /** 等待当前文档加载完成（document.readyState == complete）；超时返回 false。 */
    public boolean waitDocumentReady(long timeoutSeconds) {
        requireTimeout(timeoutSeconds);
        return waitUntil(new Closure<Boolean>(this) {
            public Boolean doCall() {
                return isLoadComplete();
            }
        }, timeoutSeconds);
    }

    /** 当前页面地址。 */
    public String currentUrl() {
        return page().currentUrl();
    }

    /** 当前页面标题。 */
    public String title() {
        return page().title();
    }

    private NetworkMonitor networkMonitor() {
        NetworkMonitor monitor = session.getNetworkMonitor();
        return monitor != null && !monitor.isClosed() ? monitor : null;
    }

    private NetworkMonitor requireNetworkMonitor() {
        NetworkMonitor monitor = networkMonitor();
        if (monitor == null) {
            throw new IllegalStateException("CDP 网络监测不可用，请确认 app.browser.network.enabled 已开启");
        }
        return monitor;
    }

    /** 当前在途业务请求数。 */
    public int pendingRequestCount() {
        return requireNetworkMonitor().pendingCount();
    }

    /** 等待在途请求清零并保持配置的静默窗口；超时返回 false。 */
    public boolean waitNetworkIdle(long timeoutSeconds) {
        requireTimeout(timeoutSeconds);
        return requireNetworkMonitor().awaitIdle(Duration.ofSeconds(timeoutSeconds).toMillis(), -1);
    }

    /** 等待在途请求清零并连续保持 quietMillis 静默；超时返回 false。 */
    public boolean waitNetworkIdle(long timeoutSeconds, long quietMillis) {
        requireTimeout(timeoutSeconds);
        if (quietMillis < 0) {
            throw new IllegalArgumentException("quietMillis 不能小于 0");
        }
        return requireNetworkMonitor().awaitIdle(Duration.ofSeconds(timeoutSeconds).toMillis(), quietMillis);
    }

    /** 当前文档是否加载完成（document.readyState == complete）。 */
    public boolean isLoadComplete() {
        Object state = executeScript("return document.readyState");
        return state != null && "complete".equalsIgnoreCase(state.toString().trim());
    }

    /** 执行 JS 脚本（与 WebDriver executeScript 语义一致：脚本体可访问 arguments 并 return）。 */
    public Object executeScript(String script, Object... args) {
        if (script == null || script.isBlank()) {
            throw new IllegalArgumentException("script 不能为空");
        }
        ensureActive();
        String argList;
        try {
            argList = MAPPER.writeValueAsString(args == null ? new Object[0] : args);
        } catch (Exception e) {
            throw new IllegalArgumentException("script 参数无法序列化", e);
        }
        String wrapped = "(function(){\n" + script + "\n}).apply(null, " + argList + ")";
        return page().evaluateValue(wrapped);
    }

    /** 等待元素出现且可见；超时返回 false。 */
    public boolean waitElement(String selector, long timeoutSeconds) {
        requireSelector(selector);
        requireTimeout(timeoutSeconds);
        String objectId = findVisibleObjectId(selector, timeoutSeconds);
        if (objectId == null) {
            log.warn("等待元素超时: selector={}, timeout={}s", selector, timeoutSeconds);
            return false;
        }
        page().releaseObject(objectId);
        return true;
    }

    /**
     * 轮询匹配元素，返回第一个可见元素的对象 ID（避免首个匹配隐藏、后续匹配可见时一直等到超时）。
     */
    private String findVisibleObjectId(String selector, long timeoutSeconds) {
        requireSelector(selector);
        requireTimeout(timeoutSeconds);
        ensureActive();
        String expr = "(" + FIND_VISIBLE_FN + ")(" + jsString(selector) + ")";
        long deadline = System.nanoTime() + Duration.ofSeconds(timeoutSeconds).toNanos();
        while (true) {
            try {
                String objectId = page().evaluateObjectId(expr);
                if (objectId != null) return objectId;
            } catch (RuntimeException e) {
                // 页面跳转/执行上下文销毁等，继续轮询
                log.debug("查找元素失败: selector={}, error={}", selector, e.getMessage());
            }
            if (System.nanoTime() >= deadline) {
                return null;
            }
            sleep(POLL_INTERVAL_MS);
        }
    }

    /** 等待元素可见并返回对象 ID；超时抛 BrowserElementNotFoundException。 */
    private String awaitVisibleObjectId(String selector, long timeoutSeconds) {
        String objectId = findVisibleObjectId(selector, timeoutSeconds);
        if (objectId == null) {
            log.warn("等待元素超时: selector={}, timeout={}s", selector, timeoutSeconds);
            throw new BrowserElementNotFoundException(
                    "元素不可见或不存在: selector=" + selector + ", timeout=" + timeoutSeconds + "s");
        }
        return objectId;
    }

    /** 在可见元素上执行操作并释放远端对象句柄。 */
    private <T> T withVisibleElement(String selector, long timeoutSeconds, Function<String, T> action) {
        String objectId = awaitVisibleObjectId(selector, timeoutSeconds);
        try {
            return action.apply(objectId);
        } finally {
            try {
                page().releaseObject(objectId);
            } catch (Exception ignored) {
            }
        }
    }

    public void click(String selector, long timeoutSeconds) {
        ChromeBrowser p = page();
        withVisibleElement(selector, timeoutSeconds, objectId -> {
            human.pauseBeforeAction();
            scrollIntoViewHuman(p, objectId, timeoutSeconds);
            double[] target = clickTarget(p, objectId);
            humanMoveTo(p, target[0], target[1]);
            human.pauseBeforeClick();
            p.dispatchMouseClick(target[0], target[1], p.getPageLoadTimeoutMs(), human.clickHoldMs());
            return null;
        });
    }

    public void input(String selector, String inputValue, long timeoutSeconds) {
        if (inputValue == null) {
            throw new IllegalArgumentException("inputValue 不能为空（清空请传空字符串）");
        }
        ChromeBrowser p = page();
        withVisibleElement(selector, timeoutSeconds, objectId -> {
            human.pauseBeforeAction();
            if (human.isEnabled()) {
                scrollIntoViewHuman(p, objectId, timeoutSeconds);
                double[] target = clickTarget(p, objectId);
                humanMoveTo(p, target[0], target[1]);
                human.pauseBeforeClick();
                p.dispatchMouseClick(target[0], target[1], p.getPageLoadTimeoutMs(), human.clickHoldMs());
            }
            p.callFunction(objectId, FOCUS_AND_SELECT_FN);
            if (inputValue.isEmpty()) {
                if (human.isEnabled()) {
                    human.keyDelay();
                    p.pressKey("Backspace", "Backspace", 8, human.keyHoldMs());
                } else {
                    p.pressKey("Backspace", "Backspace", 8);
                }
            } else if (human.isEnabled()) {
                for (int i = 0; i < inputValue.length(); ) {
                    int codePoint = inputValue.codePointAt(i);
                    String ch = new String(Character.toChars(codePoint));
                    i += Character.charCount(codePoint);
                    human.keyDelay();
                    p.typeChar(ch, human.keyHoldMs());
                }
            } else {
                p.insertText(inputValue);
            }
            return null;
        });
    }

    public String getText(String selector, long timeoutSeconds) {
        return withVisibleElement(selector, timeoutSeconds, objectId -> {
            Object text = page().callFunction(objectId,
                    "function () { return (this.innerText !== undefined ? this.innerText : this.textContent || '').trim(); }");
            return text == null ? "" : text.toString();
        });
    }

    public String getAttr(String selector, String attrName, long timeoutSeconds) {
        if (attrName == null || attrName.isBlank()) {
            throw new IllegalArgumentException("attrName 不能为空");
        }
        return withVisibleElement(selector, timeoutSeconds, objectId -> {
            Object value = page().callFunction(objectId, """
                    function (name) {
                      var key = String(name).toLowerCase();
                      if (key === 'value' && 'value' in this) return this.value;
                      if (key === 'checked' || key === 'selected') {
                        if (key in this) return this[key] ? 'true' : null;
                      }
                      return this.getAttribute(name);
                    }
                    """, attrName);
            return value == null ? null : value.toString();
        });
    }

    public void scrollIntoView(String selector, long timeoutSeconds) {
        ChromeBrowser p = page();
        withVisibleElement(selector, timeoutSeconds, objectId -> {
            human.pauseBeforeAction();
            scrollIntoViewHuman(p, objectId, timeoutSeconds);
            return null;
        });
    }

    /** 鼠标悬停在元素上（用于展开导航菜单、悬浮触发下拉等）。 */
    public void hover(String selector, long timeoutSeconds) {
        ChromeBrowser p = page();
        withVisibleElement(selector, timeoutSeconds, objectId -> {
            human.pauseBeforeAction();
            scrollIntoViewHuman(p, objectId, timeoutSeconds);
            double[] target = clickTarget(p, objectId);
            humanMoveTo(p, target[0], target[1]);
            human.hoverDwell();
            return null;
        });
    }

    /** 脚本显式随机等待（毫秒区间，不受拟人开关影响）。 */
    public void randomWait(long minMs, long maxMs) {
        if (minMs < 0 || maxMs < 0) {
            throw new IllegalArgumentException("等待时长不能小于 0");
        }
        if (maxMs < minMs) {
            throw new IllegalArgumentException("maxMs 不能小于 minMs");
        }
        human.randomPause(minMs, maxMs);
    }

    // ---------------------------------------------------------------- human-like helpers

    /**
     * 拟人滚动：用受信任的滚轮事件分步滚动，直到元素完整进入视口；
     * 滚轮无法推动页面（如指针下无可滚动区域）时回退到 scrollIntoView。
     */
    private void scrollIntoViewHuman(ChromeBrowser p, String objectId, long timeoutSeconds) {
        if (!human.isEnabled()) {
            p.callFunction(objectId, "function () { this.scrollIntoView({ block: 'center', inline: 'center' }); }");
            return;
        }
        long deadline = System.nanoTime() + Duration.ofSeconds(Math.max(5, timeoutSeconds)).toNanos();
        double lastX = Double.NaN;
        double lastY = Double.NaN;
        int stalled = 0;
        try {
            for (int guard = 0; guard < 120; guard++) {
                double[] rect = rectOf(p, objectId);
                double left = rect[0], top = rect[1], w = rect[2], h = rect[3], vw = rect[4], vh = rect[5];
                double right = left + w, bottom = top + h;
                boolean vVisible = (top >= 8 && bottom <= vh - 8) || (top <= 8 && bottom >= vh - 8);
                boolean hVisible = (left >= 8 && right <= vw - 8) || (left <= 8 && right >= vw - 8);
                if (vVisible && hVisible) {
                    return;
                }
                if (System.nanoTime() >= deadline) {
                    p.callFunction(objectId, "function () { this.scrollIntoView({ block: 'center', inline: 'center' }); }");
                    return;
                }
                int step = Math.max(1, human.scrollStepPx());
                double dx = 0;
                double dy = 0;
                if (!vVisible) {
                    double centerY = top + h / 2;
                    double targetY = vh * human.randomDouble(0.42, 0.58);
                    double want = centerY - targetY;
                    // 元素远在视口外时先按步长推进；靠近目标时减小步长避免过冲
                    dy = Math.abs(want) > step ? Math.signum(want) * step : want;
                    if (Math.abs(dy) < 24) dy = Math.signum(want == 0 ? 1 : want) * 24;
                }
                if (!hVisible) {
                    double centerX = left + w / 2;
                    double targetX = vw * human.randomDouble(0.45, 0.55);
                    double want = centerX - targetX;
                    dx = Math.abs(want) > step ? Math.signum(want) * step : want;
                    if (Math.abs(dx) < 16) dx = Math.signum(want == 0 ? 1 : want) * 16;
                }
                double[] wheelPoint = wheelPoint(p, vw, vh);
                p.dispatchMouseWheel(wheelPoint[0], wheelPoint[1], dx, dy);
                human.scrollStepPause();

                // 连续两次位置几乎不变说明滚轮未生效，回退 JS 滚动保证功能正确
                if (!Double.isNaN(lastY) && Math.abs(top - lastY) < 0.5 && Math.abs(left - lastX) < 0.5) {
                    stalled++;
                    if (stalled >= 2) {
                        p.callFunction(objectId, "function () { this.scrollIntoView({ block: 'center', inline: 'center' }); }");
                        return;
                    }
                } else {
                    stalled = 0;
                }
                lastX = left;
                lastY = top;
            }
            p.callFunction(objectId, "function () { this.scrollIntoView({ block: 'center', inline: 'center' }); }");
        } catch (RuntimeException e) {
            log.debug("wheel scroll failed, fallback to scrollIntoView: {}", e.getMessage());
            try {
                p.callFunction(objectId, "function () { this.scrollIntoView({ block: 'center', inline: 'center' }); }");
            } catch (Exception ignored) {
            }
        }
    }

    /** 元素当前矩形：[left, top, width, height, viewportWidth, viewportHeight]。 */
    private double[] rectOf(ChromeBrowser p, String objectId) {
        Object raw = p.callFunction(objectId, RECT_FN);
        if (!(raw instanceof Map<?, ?> map)) {
            throw new CdpException("无法读取元素位置: " + raw);
        }
        return new double[]{
                num(map.get("x")), num(map.get("y")), num(map.get("w")), num(map.get("h")),
                Math.max(1, num(map.get("vw"))), Math.max(1, num(map.get("vh")))
        };
    }

    private static double num(Object value) {
        return value instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(value));
    }

    /** 点击/悬停落点：元素中心叠加小范围随机偏移，避免永远命中几何中心。 */
    private double[] clickTarget(ChromeBrowser p, String objectId) {
        double[] rect = rectOf(p, objectId);
        double w = rect[2], h = rect[3];
        double maxX = human.isEnabled() ? Math.min(6, w * 0.18) : 0;
        double maxY = human.isEnabled() ? Math.min(5, h * 0.18) : 0;
        double x = rect[0] + w / 2 + (maxX > 0 ? human.randomDouble(-maxX, maxX) : 0);
        double y = rect[1] + h / 2 + (maxY > 0 ? human.randomDouble(-maxY, maxY) : 0);
        return new double[]{x, y};
    }

    /** 滚轮事件坐标：优先复用当前指针位置，未初始化或超出视口时取视口中部。 */
    private double[] wheelPoint(ChromeBrowser p, double vw, double vh) {
        double px = session.getPointerX();
        double py = session.getPointerY();
        if (Double.isNaN(px) || Double.isNaN(py) || px <= 0 || py <= 0 || px >= vw || py >= vh) {
            return new double[]{vw * human.randomDouble(0.4, 0.6), vh * human.randomDouble(0.4, 0.6)};
        }
        return new double[]{px, py};
    }

    /**
     * 拟人鼠标移动：从上次指针位置出发，沿带随机弧度的贝塞尔轨迹分步移动，
     * 步间随机延时；关闭拟人时退化为单次移动。
     */
    private void humanMoveTo(ChromeBrowser p, double targetX, double targetY) {
        if (!human.isEnabled()) {
            p.dispatchMouseMove(targetX, targetY);
            session.setPointer(targetX, targetY);
            return;
        }
        double[] origin = pointerOrigin(p);
        double startX = origin[0], startY = origin[1];
        double dx = targetX - startX;
        double dy = targetY - startY;
        double distance = Math.hypot(dx, dy);
        if (distance < 1.5) {
            p.dispatchMouseMove(targetX, targetY);
            session.setPointer(targetX, targetY);
            return;
        }
        int baseSteps = (int) Math.round(distance / human.randomDouble(16, 26));
        int steps = Math.max(8, Math.min(36, baseSteps + (int) human.randomBetween(0, 3)));
        // 垂直方向随机弧度，避免直线轨迹
        double nx = -dy / distance;
        double ny = dx / distance;
        double bow = distance * human.randomDouble(0.05, 0.16) * (human.randomDouble(0, 1) < 0.5 ? -1 : 1);
        double c1x = startX + dx * human.randomDouble(0.25, 0.38) + nx * bow;
        double c1y = startY + dy * human.randomDouble(0.25, 0.38) + ny * bow;
        double c2x = startX + dx * human.randomDouble(0.65, 0.8) - nx * bow * human.randomDouble(0.15, 0.45);
        double c2y = startY + dy * human.randomDouble(0.65, 0.8) - ny * bow * human.randomDouble(0.15, 0.45);
        double jitterAmp = Math.min(2.5, distance * 0.01);

        for (int i = 1; i <= steps; i++) {
            double t = i / (double) steps;
            // easeInOutQuad：起步与收尾慢，中段快
            double e = t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
            double mt = 1 - e;
            double x = mt * mt * mt * startX + 3 * mt * mt * e * c1x + 3 * mt * e * e * c2x + e * e * e * targetX;
            double y = mt * mt * mt * startY + 3 * mt * mt * e * c1y + 3 * mt * e * e * c2y + e * e * e * targetY;
            if (i < steps) {
                // 越接近目标抖动越小
                double decay = 1 - t * 0.85;
                x += human.randomDouble(-jitterAmp, jitterAmp) * decay;
                y += human.randomDouble(-jitterAmp, jitterAmp) * decay;
            }
            p.dispatchMouseMove(x, y);
            human.mouseStepPause();
        }
        p.dispatchMouseMove(targetX, targetY);
        session.setPointer(targetX, targetY);
    }

    private double[] pointerOrigin(ChromeBrowser p) {
        double px = session.getPointerX();
        double py = session.getPointerY();
        if (!Double.isNaN(px) && !Double.isNaN(py)) {
            return new double[]{px, py};
        }
        double vw = 1280;
        double vh = 720;
        try {
            Object vp = p.evaluateValue("({w: window.innerWidth || 1280, h: window.innerHeight || 720})");
            if (vp instanceof Map<?, ?> map) {
                vw = Math.max(1, num(map.get("w")));
                vh = Math.max(1, num(map.get("h")));
            }
        } catch (RuntimeException ignored) {
        }
        return new double[]{vw * human.randomDouble(0.25, 0.75), vh * human.randomDouble(0.25, 0.75)};
    }

    /** 按可见文本选择原生 select 选项；未找到返回 false。 */
    public boolean selectByText(String selector, String text, long timeoutSeconds) {
        if (text == null) {
            throw new IllegalArgumentException("text 不能为空");
        }
        return selectBy(selector, "text", text, timeoutSeconds);
    }

    /** 按 value 属性选择原生 select 选项；未找到返回 false。 */
    public boolean selectByValue(String selector, String value, long timeoutSeconds) {
        if (value == null) {
            throw new IllegalArgumentException("value 不能为空");
        }
        return selectBy(selector, "value", value, timeoutSeconds);
    }

    private boolean selectBy(String selector, String kind, String value, long timeoutSeconds) {
        return withVisibleElement(selector, timeoutSeconds, objectId -> {
            human.pauseBeforeAction();
            Object result = page().callFunction(objectId, SELECT_OPTION_FN, kind, value);
            boolean ok = Boolean.TRUE.equals(result);
            if (!ok) {
                log.warn("下拉框未找到选项: selector={}, {}={}", selector, kind, value);
            }
            return ok;
        });
    }

    /** 刷新当前页面，返回刷新后的地址。 */
    public String refresh() {
        ChromeBrowser p = page();
        human.pauseBeforeAction();
        p.reload();
        return p.currentUrl();
    }

    /** 后退一页，返回后退后的地址。 */
    public String back() {
        ChromeBrowser p = page();
        human.pauseBeforeAction();
        p.goBack();
        return p.currentUrl();
    }

    /** 当前页面 HTML 源码。 */
    public String pageSource() {
        String html = page().evaluateString("document.documentElement ? document.documentElement.outerHTML : ''");
        return html == null ? "" : html;
    }

    /**
     * 通用条件等待：轮询脚本闭包，返回 true 视为满足；
     * 闭包内抛异常视为条件未满足继续重试。超时返回 false；中断时恢复中断标志并抛异常。
     */
    public boolean waitUntil(Closure<Boolean> condition, long timeoutSeconds) {
        if (condition == null) {
            throw new IllegalArgumentException("condition 不能为空");
        }
        requireTimeout(timeoutSeconds);
        ensureActive();
        long deadline = System.nanoTime() + Duration.ofSeconds(timeoutSeconds).toNanos();
        while (true) {
            try {
                if (Boolean.TRUE.equals(condition.call())) {
                    return true;
                }
            } catch (RuntimeException ignored) {
                // 条件依赖的元素尚未就绪等情况，继续轮询
            }
            if (System.nanoTime() >= deadline) {
                log.warn("等待条件超时: timeout={}s", timeoutSeconds);
                return false;
            }
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("等待条件时被中断", e);
            }
        }
    }

    /** 元素是否被选中（checkbox / radio / option）。 */
    public boolean isChecked(String selector, long timeoutSeconds) {
        return withVisibleElement(selector, timeoutSeconds, objectId -> {
            Object checked = page().callFunction(objectId,
                    "function () { if (this.type === 'checkbox' || this.type === 'radio') return !!this.checked;"
                            + " if (this.tagName === 'OPTION') return !!this.selected;"
                            + " return this.getAttribute('aria-checked') === 'true'; }");
            return Boolean.TRUE.equals(checked);
        });
    }

    /** 元素是否可用（未 disabled）。 */
    public boolean isEnabled(String selector, long timeoutSeconds) {
        return withVisibleElement(selector, timeoutSeconds, objectId -> {
            Object enabled = page().callFunction(objectId,
                    "function () { return !this.disabled && this.getAttribute('aria-disabled') !== 'true'; }");
            return Boolean.TRUE.equals(enabled);
        });
    }

    /** 读取指定名称 Cookie 的值，不存在返回 null。 */
    public String getCookie(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name 不能为空");
        }
        ensureActive();
        try {
            ObjectNode params = MAPPER.createObjectNode();
            var result = page().sendPage("Network.getAllCookies", params);
            for (var cookie : result.path("cookies")) {
                if (name.equals(cookie.path("name").asText())) {
                    return cookie.path("value").asText();
                }
            }
            return null;
        } catch (RuntimeException e) {
            log.debug("CDP getAllCookies failed, fallback to document.cookie: {}", e.getMessage());
            return readCookieViaJs(name);
        }
    }

    private String readCookieViaJs(String name) {
        Object value = executeScript("""
                var parts = (document.cookie || '').split(';');
                for (var i = 0; i < parts.length; i++) {
                  var idx = parts[i].indexOf('=');
                  if (idx < 0) continue;
                  if (parts[i].substring(0, idx).trim() === arguments[0]) {
                    return parts[i].substring(idx + 1).trim();
                  }
                }
                return null;
                """, name);
        return value == null ? null : value.toString();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待时被中断", e);
        }
    }
}
