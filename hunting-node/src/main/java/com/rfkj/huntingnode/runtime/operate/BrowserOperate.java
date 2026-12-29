package com.rfkj.huntingnode.runtime.operate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;
import com.rfkj.huntingnode.cdpsdk.DownloadMonitor;
import com.rfkj.huntingnode.runtime.artifact.ArtifactStore;
import com.rfkj.huntingnode.runtime.browser.BrowserSession;
import com.rfkj.huntingnode.runtime.browser.NetworkMonitor;
import com.rfkj.huntingnode.runtime.policy.AnchorPolicy;
import com.rfkj.huntingnode.runtime.policy.HumanBehavior;
import groovy.lang.Closure;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Groovy 脚本可用的浏览器操作门面（白名单）：只暴露页面操作与查询方法，
 * 不暴露 CDP 连接 / BrowserSession，脚本无法关闭浏览器或操作池中实例；
 * 标签页列举与切换在白名单内（listTabs / switchTab），切换后页面操作与网络监测都跟随新标签页。
 * 所有方法都必须在 {@link BrowserManage} 的 with/withSession 闭包内同步调用；
 * 闭包返回后句柄即失效，避免脚本把对象存到外部绕过会话锁。
 *
 * <p>底层通过原生 CDP（{@link ChromeBrowser}）驱动 Chrome，不依赖 Selenium/WebDriver。</p>
 *
 * <p>{@link #open(String)} 是幂等的"确保落在该页面"语义：锚点已就绪就零导航直接返回，
 * 不满足才分级回锚（点站内链接 → 页面内 location.assign → Page.navigate 兜底），
 * 避免每次任务都重复整页刷新同一地址这一明显自动化特征。确实需要冷启动时用 {@link #openFresh(String)}。</p>
 *
 * <p>实现按职责拆到同包协作类，本类只做白名单门面与参数校验：
 * {@link AnchorNavigator} 锚点/导航、{@link HumanInput} 拟人输入、{@link ElementProbe} 可见性探测、
 * {@link ElementCapture} 元素截图拼接、{@link DomInspector} DOM 探针、{@link PageUrls} URL 归一化、
 * {@link OperateSupport} 共用小工具。</p>
 */
public class BrowserOperate {

    private static final Logger log = LoggerFactory.getLogger(BrowserOperate.class);
    private static final ObjectMapper MAPPER = OperateSupport.MAPPER;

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
    private final AnchorPolicy anchor;
    /** 产物本地缓存与下载临时目录；截图/下载落盘位置由它决定。 */
    private final ArtifactStore artifacts;
    private final HumanInput input;
    private final AnchorNavigator navigator;

    private volatile boolean active = true;

    BrowserOperate(BrowserSession session) {
        this(session, HumanBehavior.defaults(), AnchorPolicy.defaults(), ArtifactStore.defaults());
    }

    BrowserOperate(BrowserSession session, HumanBehavior human) {
        this(session, human, AnchorPolicy.defaults(), ArtifactStore.defaults());
    }

    BrowserOperate(BrowserSession session, HumanBehavior human, AnchorPolicy anchor) {
        this(session, human, anchor, ArtifactStore.defaults());
    }

    BrowserOperate(BrowserSession session, HumanBehavior human, AnchorPolicy anchor, ArtifactStore artifacts) {
        this.session = session;
        this.human = human != null ? human : HumanBehavior.defaults();
        this.anchor = anchor != null ? anchor : AnchorPolicy.defaults();
        this.artifacts = artifacts != null ? artifacts : ArtifactStore.defaults();
        this.input = new HumanInput(this.session, this.human);
        this.navigator = new AnchorNavigator(this.session, this.human, this.anchor, this.input);
    }

    /** 闭包结束后由 BrowserManage 调用，使泄漏到外部的句柄不可再使用。 */
    void invalidate() {
        this.active = false;
    }

    private void ensureActive() {
        com.rfkj.huntingnode.tasks.execution.TaskExecution task =
                com.rfkj.huntingnode.tasks.execution.TaskExecution.current();
        if (task != null) {
            task.checkCancelled();
        }
        if (!active) {
            throw new IllegalStateException("浏览器操作句柄已失效：只能在 browserManage.with/withSession 闭包内使用");
        }
    }

    private ChromeBrowser page() {
        ensureActive();
        return session.getPage();
    }

    private static String requireScript(String script) {
        if (script == null || script.isBlank()) {
            throw new IllegalArgumentException("script 不能为空");
        }
        return script;
    }

    private static String serializeArgs(Object... args) {
        try {
            return MAPPER.writeValueAsString(args == null ? new Object[0] : args);
        } catch (Exception e) {
            throw new IllegalArgumentException("script 参数无法序列化", e);
        }
    }

    // ---------------------------------------------------------------- 导航

    /**
     * 确保落在目标页面（无协议时自动补 https://），返回最终地址（可能已重定向）。
     *
     * <p>幂等语义：锚点已就绪则零导航直接返回，不重复整页刷新同一地址。
     * 未就绪时分级回锚：点站内指向目标的链接（有 user activation 与 Referer，最像真人）
     * → 页面内 location.assign（保留 Referer）→ Page.navigate 兜底。</p>
     *
     * <p>确实需要重新冷启动（登录态切换、页面卡死）时用 {@link #openFresh(String)}。</p>
     */
    public String open(String url) {
        ensureActive();
        return navigator.open(url);
    }

    /**
     * 打开页面并等待业务就绪元素可见（SPA 依赖异步渲染，load 完成不代表页面可操作）。
     * 当前页的 readySelector 已可见时不导航；readySelector 为空时退化为普通 open。
     */
    public String open(String url, String readySelector, long timeoutSeconds) {
        if (readySelector == null || readySelector.isBlank()) {
            return open(url);
        }
        String target = PageUrls.absoluteUrl(url);
        OperateSupport.requireTimeout(timeoutSeconds);
        ChromeBrowser p = page();
        if (ElementProbe.visibleNow(p, readySelector)) {
            return p.currentUrl();
        }
        open(target);
        page().releaseObject(awaitVisibleObjectId(readySelector, timeoutSeconds));
        return page().currentUrl();
    }

    /**
     * 强制重新整页加载目标页（open 的旧语义）：用于登录态切换、页面卡死等确实需要冷启动的场景。
     * 常规流程请用 {@link #open(String)}，避免重复刷新同一地址。
     */
    public String openFresh(String url) {
        ensureActive();
        return navigator.openFresh(url);
    }

    // ---------------------------------------------------------------- 等待与脚本

    /** 等待当前文档加载完成（document.readyState == complete）；超时返回 false。 */
    public boolean waitDocumentReady(long timeoutSeconds) {
        OperateSupport.requireTimeout(timeoutSeconds);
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

    /** 当前阻塞空闲判定的在途请求数：只算 XHR/Fetch，长连接与长轮询等长请求不计入。 */
    public int pendingRequestCount() {
        return requireNetworkMonitor().pendingCount();
    }

    /** 等待网络空闲：最后一个 XHR/Fetch 结束后连续保持配置的静默窗口、期间无新请求；超时返回 false。 */
    public boolean waitNetworkIdle(long timeoutSeconds) {
        OperateSupport.requireTimeout(timeoutSeconds);
        return requireNetworkMonitor().awaitIdle(Duration.ofSeconds(timeoutSeconds).toMillis(), -1);
    }

    /** 等待网络空闲：最后一个 XHR/Fetch 结束后连续保持 quietMillis 静默、期间无新请求；超时返回 false。 */
    public boolean waitNetworkIdle(long timeoutSeconds, long quietMillis) {
        OperateSupport.requireTimeout(timeoutSeconds);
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
        ensureActive();
        String wrapped = "(function(){\n" + requireScript(script) + "\n}).apply(null, " + serializeArgs(args) + ")";
        return page().evaluateValue(wrapped);
    }

    /**
     * 执行异步 JS 脚本：脚本体可以写 await 逻辑或直接 return 一个 Promise，
     * 等 Promise 落定后再取值，超时使用页面加载超时。
     * 同步 executeScript 遇到 Promise 只会得到空对象，需要 await 的场景一律用本方法。
     */
    public Object executeAsyncScript(String script, Object... args) {
        ensureActive();
        String wrapped = "(async function(){\n" + requireScript(script) + "\n}).apply(null, " + serializeArgs(args) + ")";
        ChromeBrowser p = page();
        return p.evaluateAwait(wrapped, p.getPageLoadTimeoutMs());
    }

    /**
     * 在会话内惰性遍历虚拟列表。readWindow 读取当前窗口，keyOf 返回稳定业务键；
     * advance 负责滚动和等待渲染，收到从 1 开始的连续推进次数，返回 false 表示没有更多窗口。
     */
    public <T> Iterator<T> virtualListIterator(int maxCount, int maxEmptyAdvances,
                                              Function<BrowserOperate, List<T>> readWindow,
                                              Function<T, ?> keyOf, Predicate<Integer> advance) {
        ensureActive();
        if (maxCount < 0 || maxEmptyAdvances <= 0) {
            throw new IllegalArgumentException("maxCount 不能小于 0，maxEmptyAdvances 必须大于 0");
        }
        Objects.requireNonNull(readWindow, "readWindow");
        Objects.requireNonNull(keyOf, "keyOf");
        Objects.requireNonNull(advance, "advance");
        Thread owner = Thread.currentThread();
        return new Iterator<>() {
            private final Set<Object> seen = new HashSet<>();
            private T pending;
            private int produced;
            private boolean exhausted;

            @Override
            public boolean hasNext() {
                if (Thread.currentThread() != owner) {
                    throw new IllegalStateException("虚拟列表迭代器只能在创建线程使用");
                }
                ensureActive();
                if (pending != null) return true;
                if (exhausted || produced >= maxCount) return false;
                for (int advances = 0; ; advances++) {
                    ensureActive();
                    for (T item : readWindow.apply(BrowserOperate.this)) {
                        Object key = keyOf.apply(item);
                        if (key != null && seen.add(key)) {
                            pending = Objects.requireNonNull(item);
                            return true;
                        }
                    }
                    if (advances >= maxEmptyAdvances || !advance.test(advances + 1)) {
                        exhausted = true;
                        return false;
                    }
                }
            }

            @Override
            public T next() {
                if (!hasNext()) throw new NoSuchElementException();
                T item = pending;
                pending = null;
                produced++;
                return item;
            }
        };
    }

    // ---------------------------------------------------------------- 元素定位与操作

    /** 等待元素出现且可见；超时返回 false。 */
    public boolean waitElement(String selector, long timeoutSeconds) {
        OperateSupport.requireSelector(selector);
        OperateSupport.requireTimeout(timeoutSeconds);
        String objectId = findVisibleObjectId(selector, timeoutSeconds);
        if (objectId == null) {
            log.warn("等待元素超时: selector={}, timeout={}s", selector, timeoutSeconds);
            return false;
        }
        page().releaseObject(objectId);
        return true;
    }

    /**
     * 元素当前是否可见：单次探测，不等待、不打告警日志。
     * 适合放进 waitUntil 当轮询条件——waitElement 超时会告警，高频轮询会刷屏。
     */
    public boolean isVisible(String selector) {
        OperateSupport.requireSelector(selector);
        return ElementProbe.visibleNow(page(), selector);
    }

    /**
     * 轮询匹配元素，返回第一个可见元素的对象 ID（避免首个匹配隐藏、后续匹配可见时一直等到超时）。
     */
    private String findVisibleObjectId(String selector, long timeoutSeconds) {
        ensureActive();
        return ElementProbe.findVisibleObjectId(this::page, selector, timeoutSeconds);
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
            input.click(p, objectId, timeoutSeconds);
            return null;
        });
    }

    public void clickInParent(String innerSelector, String outSelector, String targetSelector) {
        OperateSupport.requireSelector(innerSelector);
        OperateSupport.requireSelector(outSelector);
        OperateSupport.requireSelector(targetSelector);
        ChromeBrowser p = page();
        String locateTarget = """
                (() => {
                  const anchors = document.querySelectorAll(%s);
                  if (anchors.length !== 1) return null;
                  const parent = anchors[0].parentElement?.closest(%s);
                  const targets = parent?.querySelectorAll(%s);
                  if (targets?.length !== 1) return null;
                  const target = targets[0];
                  const rect = target.getBoundingClientRect();
                  const style = window.getComputedStyle(target);
                  return rect.width > 0 && rect.height > 0 && style.visibility === 'visible' ? target : null;
                })()
                """.formatted(OperateSupport.jsString(innerSelector), OperateSupport.jsString(outSelector),
                OperateSupport.jsString(targetSelector));
        String objectId = p.evaluateObjectId(locateTarget);
        if (objectId == null) {
            throw new BrowserElementNotFoundException("无法在最近的匹配父元素内唯一定位可见目标: innerSelector="
                    + innerSelector + ", outSelector=" + outSelector + ", targetSelector=" + targetSelector);
        }
        try {
            input.click(p, objectId, 0, locateTarget);
        } finally {
            p.releaseObject(objectId);
        }
    }

    public void input(String selector, String inputValue, long timeoutSeconds) {
        if (inputValue == null) {
            throw new IllegalArgumentException("inputValue 不能为空（清空请传空字符串）");
        }
        ChromeBrowser p = page();
        withVisibleElement(selector, timeoutSeconds, objectId -> {
            input.typeInto(p, objectId, inputValue, timeoutSeconds);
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
            input.scrollIntoView(p, objectId, timeoutSeconds);
            return null;
        });
    }

    /** 鼠标悬停在元素上（用于展开导航菜单、悬浮触发下拉等）。 */
    public void hover(String selector, long timeoutSeconds) {
        ChromeBrowser p = page();
        withVisibleElement(selector, timeoutSeconds, objectId -> {
            input.hover(p, objectId, timeoutSeconds);
            return null;
        });
    }

    // ---------------------------------------------------------------- 显式随机等待

    /** 脚本显式随机等待（毫秒区间，不受拟人开关影响）。 */
    public void randomWait(long minMs, long maxMs) {
        requireWaitRange(minMs, maxMs);
        human.randomPause(minMs, maxMs);
    }

    /**
     * 重尾停留：模拟真人阅读/扫视的时长分布（对数正态，偶尔远超区间上限）。
     * 与 {@link #randomWait} 一样是脚本显式调用，不受拟人开关影响。
     *
     * <p>长停留一律用本方法，{@code randomWait} 只留给短间隔——
     * 均匀分布的长停留重复几十次本身就是可识别的节奏指纹。</p>
     */
    public void dwell(long minMs, long maxMs) {
        requireWaitRange(minMs, maxMs);
        HumanBehavior.sleep(human.dwellMs(minMs, maxMs));
    }

    /**
     * 阅读期微动作：停留期间做小幅鼠标漂移，偶尔滚一两格滚轮，全程不点击。
     * 真人看页面时指针不会一直冻在上次点击的落点上。
     *
     * <p>总时长按重尾分布采样（与 {@link #dwell} 同一套分布）；
     * 关闭拟人时退化为纯等待，不产生任何输入事件。</p>
     */
    public void idleDrift(long minMs, long maxMs) {
        requireWaitRange(minMs, maxMs);
        long total = human.dwellMs(minMs, maxMs);
        if (!human.isEnabled()) {
            HumanBehavior.sleep(total);
            return;
        }
        input.idleDrift(page(), total);
    }

    private static void requireWaitRange(long minMs, long maxMs) {
        if (minMs < 0 || maxMs < 0) {
            throw new IllegalArgumentException("等待时长不能小于 0");
        }
        if (maxMs < minMs) {
            throw new IllegalArgumentException("maxMs 不能小于 minMs");
        }
    }

    // ---------------------------------------------------------------- 表单 / 页面控制 / 标签页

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

    /** 当前所有标签页的 targetId（顺序即浏览器返回顺序，可用于 switchTab）。 */
    public List<String> listTabs() {
        return page().listTabs();
    }

    /** 当前正在操作的标签页 targetId。 */
    public String currentTab() {
        return page().getTargetId();
    }

    /**
     * 切换到指定标签页（targetId 来自 listTabs），返回切换后的地址。
     * 切换后所有页面操作与在途请求监测都作用于新标签页；会话结束时的上下文重置仍以当前标签页为主页。
     */
    public String switchTab(String targetId) {
        if (targetId == null || targetId.isBlank()) {
            throw new IllegalArgumentException("targetId 不能为空");
        }
        ChromeBrowser p = page();
        human.pauseBeforeAction();
        p.switchToTab(targetId);
        return p.currentUrl();
    }

    /** 按序号切换标签页（0 起，序号对应 listTabs 的顺序）；越界抛 IllegalArgumentException。 */
    public String switchTab(int index) {
        List<String> tabs = listTabs();
        if (index < 0 || index >= tabs.size()) {
            throw new IllegalArgumentException("标签页序号越界: index=" + index + ", tabs=" + tabs.size());
        }
        return switchTab(tabs.get(index));
    }

    /**
     * 关闭指定标签页（targetId 来自 listTabs），用于及时收掉详情页签避免堆积。
     * 不能关闭当前正在操作的页签——先 switchTab 到要保留的页签再关。
     *
     * @return true 表示确实关掉了；目标不存在或就是当前页签时返回 false（不抛异常）
     */
    public boolean closeTab(String targetId) {
        if (targetId == null || targetId.isBlank()) {
            throw new IllegalArgumentException("targetId 不能为空");
        }
        ensureActive();
        return page().closeTab(targetId);
    }

    /** 当前页面 HTML 源码。 */
    public String pageSource() {
        String html = page().evaluateString("document.documentElement ? document.documentElement.outerHTML : ''");
        return html == null ? "" : html;
    }

    // ---------------------------------------------------------------- DOM 探针（供 AI 观察页面）

    /**
     * DOM 探针：返回页面的精简 DOM 树（剪除无语义元素，只保留可见与交互元素），供 AI 理解页面结构后编写选择器。
     *
     * @param rootSelector 可选，只探测该选择器下的子树；null/空则从 body 开始
     * @param maxDepth     最大遍历深度（默认 50）；交互元素不受深度限制
     * @param maxText      单个元素文本截断长度（默认 60）
     * @param maxNodes     最大节点数（默认 300），超出即截断并置 truncated=true
     */
    public Object domSnapshot(String rootSelector, Integer maxDepth, Integer maxText, Integer maxNodes) {
        ensureActive();
        int depth = maxDepth == null ? 50 : Math.max(1, Math.min(200, maxDepth));
        int text = maxText == null ? 60 : Math.max(8, Math.min(200, maxText));
        int nodes = maxNodes == null ? 300 : Math.max(10, Math.min(2000, maxNodes));
        String sel = (rootSelector == null || rootSelector.isBlank()) ? "" : rootSelector.trim();
        return DomInspector.snapshot(page(), sel, depth, text, nodes);
    }

    /** DOM 探针：返回匹配选择器的所有可见元素描述列表（无匹配时为空列表）。 */
    public Object query(String selector) {
        OperateSupport.requireSelector(selector);
        ensureActive();
        return DomInspector.query(page(), selector);
    }

    /** DOM 探针：命中测试——返回视口坐标 (x, y) 处最顶层元素描述与祖先链。 */
    public Object inspectAt(double x, double y) {
        ensureActive();
        return DomInspector.inspectAt(page(), x, y);
    }

    // ---------------------------------------------------------------- 产物采集

    /**
     * 视口截图，返回 PNG 字节。二进制不要直接塞进工具结果——
     * 交给 {@code artifacts.upload(png, 'image/png', name)} 换成引用后再返回。
     */
    public byte[] screenshot() {
        return page().screenshot();
    }

    /** 整页截图（含需要滚动才能看到的区域），长页面耗时明显高于视口截图。 */
    public byte[] screenshotFullPage() {
        return page().screenshotFullPage();
    }

    /**
     * 元素截图：按元素 CSS 尺寸滚动拼接成一张 PNG，支持高度超过一屏的容器。
     * 拼接细节与局限见 {@link ElementCapture}。
     *
     * @param selector       CSS 选择器（取第一个可见元素）
     * @param timeoutSeconds 等待元素可见的超时秒数
     * @return PNG 字节（非 base64）
     * @throws BrowserElementNotFoundException 元素不可见或不存在
     */
    public byte[] screenshotElement(String selector, long timeoutSeconds) {
        ChromeBrowser p = page();
        return withVisibleElement(selector, timeoutSeconds, objectId -> ElementCapture.capture(p, selector, objectId));
    }

    /**
     * 点击触发下载并等文件落盘，返回下载文件的绝对路径。
     * 拿到路径后用 {@code artifacts.uploadFile(path, null, name)} 上传，
     * 上传完成会顺带清理本次下载临时目录。
     *
     * <p>下载目录是本次调用独占的空目录，避免 Chrome 对同名文件追加 " (1)" 导致取错文件。
     * timeoutSeconds 同时用于等元素可见与等下载完成，两段各自计时。</p>
     *
     * @throws BrowserElementNotFoundException 元素不可见
     * @throws com.rfkj.huntingnode.cdpsdk.CdpException 下载超时、被取消或完成后找不到文件
     */
    public String downloadByClick(String selector, long timeoutSeconds) {
        OperateSupport.requireTimeout(timeoutSeconds);
        ChromeBrowser p = page();
        Path dir = artifacts.newDownloadDir();
        try (DownloadMonitor monitor = p.openDownloadMonitor(dir, artifacts.downloadsRoot())) {
            withVisibleElement(selector, timeoutSeconds, objectId -> {
                input.click(p, objectId, timeoutSeconds);
                return null;
            });
            DownloadMonitor.Completed completed =
                    monitor.awaitCompleted(Duration.ofSeconds(timeoutSeconds).toMillis());
            return completed.path().toString();
        }
    }

    // ---------------------------------------------------------------- 条件等待与状态读取

    /**
     * 通用条件等待：轮询脚本闭包，返回 true 视为满足；
     * 闭包内抛异常视为条件未满足继续重试。超时返回 false；中断时恢复中断标志并抛异常。
     */
    public boolean waitUntil(Closure<Boolean> condition, long timeoutSeconds) {
        if (condition == null) {
            throw new IllegalArgumentException("condition 不能为空");
        }
        OperateSupport.requireTimeout(timeoutSeconds);
        ensureActive();
        long deadline = System.nanoTime() + Duration.ofSeconds(timeoutSeconds).toNanos();
        while (true) {
            ensureActive();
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
                Thread.sleep(OperateSupport.POLL_INTERVAL_MS);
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
            log.debug("CDP getAllCookies 失败，回退到 document.cookie: {}", e.getMessage());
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
}
