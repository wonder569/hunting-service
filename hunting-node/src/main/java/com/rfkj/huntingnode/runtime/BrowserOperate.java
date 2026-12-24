package com.rfkj.huntingnode.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rfkj.huntingnode.cdpsdk.CdpException;
import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;
import com.rfkj.huntingnode.cdpsdk.DownloadMonitor;
import groovy.lang.Closure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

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
 */
public class BrowserOperate {

    private static final Logger log = LoggerFactory.getLogger(BrowserOperate.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final long POLL_INTERVAL_MS = 200;

    /** 锚点未立即就绪时的短暂宽限：等文档/菜单异步渲染，而不是为了等渲染再刷一次整页。 */
    private static final long ANCHOR_GRACE_MS = 2000;

    /** 导航后轮询地址是否稳定的间隔。 */
    private static final long SETTLE_POLL_MS = 200;
    /** 连续多少次读到同一地址才算落定（约 600ms 稳定期）。 */
    private static final int SETTLE_STABLE_READS = 3;
    /** 等待地址稳定的总上限：SPA 客户端跳转再慢也不超过这个窗口。 */
    private static final long SETTLE_MAX_WAIT_MS = 3000;

    /** 站内链接候选上限：避免大页面把整份链接表传回节点。 */
    private static final int LINK_CANDIDATE_CAP = 300;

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

    /** 收集同域可见链接候选（索引 + 绝对地址 + 文本 + 是否含图标）；归一化匹配与打分统一在 Java 侧做。 */
    private static final String LINK_CANDIDATES_FN = """
            function (host, cap) {
              var out = [];
              var list = document.querySelectorAll('a[href]');
              for (var i = 0; i < list.length && out.length < cap; i++) {
                var el = list[i];
                if (el.target && el.target !== '_self') continue;
                if (el.hasAttribute('download')) continue;
                if (el.hasAttribute('disabled') || el.getAttribute('aria-disabled') === 'true') continue;
                var u;
                try { u = new URL(el.href, location.href); } catch (e) { continue; }
                if (u.protocol !== 'http:' && u.protocol !== 'https:') continue;
                if (u.hostname.toLowerCase() !== host) continue;
                var rect = el.getBoundingClientRect();
                if (rect.width <= 0 || rect.height <= 0) continue;
                var style = window.getComputedStyle(el);
                if (!style || style.visibility === 'hidden' || style.display === 'none') continue;
                var label = (el.innerText || el.textContent || '').trim().slice(0, 40);
                out.push({ i: i, href: u.href, label: label, logo: !!el.querySelector('img,svg') });
              }
              return out;
            }
            """;

    /** 按索引取回链接元素并复核地址：两次调用之间 DOM 被重渲染时返回 null，调用方降级到下一策略。 */
    private static final String PICK_LINK_FN = """
            function (index, expectedHref) {
              var list = document.querySelectorAll('a[href]');
              var el = list[index];
              if (!el) return null;
              var u;
              try { u = new URL(el.href, location.href); } catch (e) { return null; }
              if (u.href !== expectedHref) return null;
              var rect = el.getBoundingClientRect();
              if (rect.width <= 0 || rect.height <= 0) return null;
              return el;
            }
            """;

    private final BrowserSession session;
    private final HumanBehavior human;
    private final AnchorPolicy anchor;
    /** 产物本地缓存与下载临时目录；截图/下载落盘位置由它决定。 */
    private final ArtifactStore artifacts;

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
        String target = absoluteUrl(url);
        ChromeBrowser p = page();
        String normalizedTarget = normalizeUrl(target);
        if (atAnchor(p, target, normalizedTarget)) {
            log.debug("锚点已就绪，跳过导航: {}", target);
            return p.currentUrl();
        }
        human.pauseBeforeAction();
        navigateTo(p, target, normalizedTarget);
        rememberSettled(p, normalizedTarget);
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

    /**
     * 强制重新整页加载目标页（open 的旧语义）：用于登录态切换、页面卡死等确实需要冷启动的场景。
     * 常规流程请用 {@link #open(String)}，避免重复刷新同一地址。
     */
    public String openFresh(String url) {
        String target = absoluteUrl(url);
        ChromeBrowser p = page();
        human.pauseBeforeAction();
        p.navigate(target);
        rememberSettled(p, normalizeUrl(target));
        return p.currentUrl();
    }

    // ---------------------------------------------------------------- anchor / navigation

    private static String absoluteUrl(String url) {
        String target = url == null ? "" : url.trim();
        if (target.isEmpty()) {
            throw new IllegalArgumentException("url 不能为空");
        }
        return target.contains("://") ? target : "https://" + target;
    }

    /** 锚点是否已就绪；未就绪但值得等渲染时给一段短宽限，避免为了等菜单再刷一次整页。 */
    private boolean atAnchor(ChromeBrowser p, String target, String normalizedTarget) {
        if (!anchor.isIdempotentOpen()) return false;
        if (anchorReady(p, normalizedTarget)) return true;
        String raw = currentUrlQuietly(p);
        String currentHost = hostOf(raw);
        String settled = session.getBrowser().settledUrl(normalizedTarget);
        // 已在目标地址、已在该目标的落定页（可能还在渲染）、或同域且配置了菜单锚时才值得等；
        // about:blank 与跨域冷启动直接回锚，不白等宽限
        boolean worthWaiting = normalizeUrl(raw).equals(normalizedTarget)
                || (settled != null && settled.equals(pathKey(raw)))
                || (anchor.hasMenuSelector() && !currentHost.isEmpty() && currentHost.equals(hostOf(target)));
        return worthWaiting && awaitAnchorReady(p, normalizedTarget, ANCHOR_GRACE_MS);
    }

    /**
     * 就绪判定：文档加载完成，且——
     * 配置了菜单锚且目标是渠道首页时以"菜单可见"为准（URL 不必等于首页，详情页同样能点菜单）；
     * 否则要求 URL 命中目标，或命中上次打开该目标后落定的 host+path。
     * 落定比对忽略 query：SPA 中转页常带 rt/时间戳这类每次进入都变化的缓存击穿参数，
     * 带上就永远比对不上，导致每次调用都重新导航。目标本身的比对仍保留完整 query。
     * 菜单锚只对首页这个锚点目标生效：打开任意详情页时仍必须 URL 命中，否则会误跳过导航。
     */
    private boolean anchorReady(ChromeBrowser p, String normalizedTarget) {
        if (!isLoadCompleteQuietly(p)) return false;
        if (anchor.hasMenuSelector() && isHomeTarget(normalizedTarget)) {
            return menuVisibleQuietly(p);
        }
        String raw = currentUrlQuietly(p);
        if (normalizeUrl(raw).equals(normalizedTarget)) return true;
        String settled = session.getBrowser().settledUrl(normalizedTarget);
        return settled != null && settled.equals(pathKey(raw));
    }

    private boolean isHomeTarget(String normalizedTarget) {
        String home = session.getBrowser().getHomeUrl();
        return home != null && !home.isBlank() && normalizeUrl(home).equals(normalizedTarget);
    }

    private boolean awaitAnchorReady(ChromeBrowser p, String normalizedTarget, long graceMs) {
        long deadline = System.nanoTime() + Duration.ofMillis(graceMs).toNanos();
        while (true) {
            if (anchorReady(p, normalizedTarget)) return true;
            if (System.nanoTime() >= deadline) return false;
            sleep(POLL_INTERVAL_MS);
        }
    }

    private boolean isLoadCompleteQuietly(ChromeBrowser p) {
        try {
            Object state = p.evaluateValue("document.readyState");
            return state != null && "complete".equalsIgnoreCase(state.toString().trim());
        } catch (RuntimeException e) {
            log.debug("读取 readyState 失败: {}", e.getMessage());
            return false;
        }
    }

    private String currentUrlQuietly(ChromeBrowser p) {
        try {
            String url = p.currentUrl();
            return url == null ? "" : url;
        } catch (RuntimeException e) {
            log.debug("读取当前地址失败: {}", e.getMessage());
            return "";
        }
    }

    private boolean menuVisibleQuietly(ChromeBrowser p) {
        String selector = anchor.getMenuSelector();
        return !selector.isEmpty() && visibleNow(p, selector);
    }

    /** 单次可见性探测：不等待、不打告警日志，读取失败视为不可见。 */
    private boolean visibleNow(ChromeBrowser p, String selector) {
        try {
            String objectId = p.evaluateObjectId("(" + FIND_VISIBLE_FN + ")(" + jsString(selector) + ")");
            if (objectId == null) return false;
            p.releaseObject(objectId);
            return true;
        } catch (RuntimeException e) {
            log.debug("元素可见性探测失败: selector={}, error={}", selector, e.getMessage());
            return false;
        }
    }

    /** 分级回锚：站内链接点击 → 页面内 location.assign → Page.navigate 兜底。 */
    private void navigateTo(ChromeBrowser p, String target, String normalizedTarget) {
        String current = currentUrlQuietly(p);
        boolean blankPage = current.isEmpty() || current.toLowerCase(Locale.ROOT).startsWith("about:");
        if (!blankPage && anchor.isSoftNavigation()) {
            if (tryClickLinkTo(p, normalizedTarget)) {
                return;
            }
            try {
                p.navigateInPage(target);
                return;
            } catch (RuntimeException e) {
                log.debug("页面内导航失败，回退 Page.navigate: url={}, error={}", target, e.getMessage());
            }
        }
        p.navigate(target);
    }

    /**
     * L1：点击站内指向目标的链接。相比 Page.navigate 多带 user activation 与 Referer，
     * SPA 站点这一步甚至不产生 document 请求。找不到可点链接或点击未导航时返回 false，由调用方降级。
     */
    private boolean tryClickLinkTo(ChromeBrowser p, String normalizedTarget) {
        String host = hostOf(normalizedTarget);
        if (host.isEmpty()) return false;
        String before = currentUrlQuietly(p);
        List<Map<String, Object>> candidates = linkCandidates(p, host);
        if (candidates.isEmpty()) return false;
        Map<String, Object> best = pickHomeLink(candidates, normalizedTarget);
        if (best == null) return false;
        String href = String.valueOf(best.get("href"));
        String objectId = null;
        try {
            int index = (int) num(best.get("i"));
            objectId = p.evaluateObjectId("(" + PICK_LINK_FN + ")(" + index + ", " + jsString(href) + ")");
            if (objectId == null) {
                log.debug("站内链接已失效（DOM 重渲染），降级到页面内导航: {}", href);
                return false;
            }
            clickObjectId(p, objectId, 5);
        } catch (RuntimeException e) {
            log.debug("点击站内链接失败，降级到页面内导航: href={}, error={}", href, e.getMessage());
            return false;
        } finally {
            if (objectId != null) {
                try {
                    p.releaseObject(objectId);
                } catch (Exception ignored) {
                }
            }
        }
        if (anchorReady(p, normalizedTarget)) return true;
        String after = currentUrlQuietly(p);
        // 链接地址已复核等于目标：点击后地址变化且仍在目标同域即视为导航成功（可能被站点重定向）
        boolean navigated = !after.isEmpty() && !after.equals(before) && host.equals(hostOf(after));
        if (!navigated) {
            log.debug("点击站内链接未发生导航，降级到页面内导航: {}", href);
        }
        return navigated;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> linkCandidates(ChromeBrowser p, String host) {
        Object raw;
        try {
            raw = p.evaluateValue("(" + LINK_CANDIDATES_FN + ")(" + jsString(host) + ", " + LINK_CANDIDATE_CAP + ")");
        } catch (RuntimeException e) {
            log.debug("读取站内链接候选失败: {}", e.getMessage());
            return List.of();
        }
        if (!(raw instanceof List<?> list)) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                out.add((Map<String, Object>) map);
            }
        }
        return out;
    }

    /** 候选打分：文本含"首页/Home"优先，其次含图标（logo），同分取文档序靠前者。 */
    private Map<String, Object> pickHomeLink(List<Map<String, Object>> candidates, String normalizedTarget) {
        Map<String, Object> best = null;
        int bestScore = Integer.MIN_VALUE;
        for (Map<String, Object> candidate : candidates) {
            Object href = candidate.get("href");
            if (href == null || !normalizeUrl(href.toString()).equals(normalizedTarget)) continue;
            String label = String.valueOf(candidate.get("label")).toLowerCase(Locale.ROOT);
            int score = 0;
            if (label.contains("首页") || label.contains("home")) score += 4;
            if (Boolean.TRUE.equals(candidate.get("logo"))) score += 2;
            if (score > bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        return best;
    }

    /**
     * 记录本次真实导航后的落定地址（只取 host+path，忽略 query），供后续 open 识别"已经在该目标上"。
     *
     * <p>必须等地址稳定后再记录：SPA 常在 load 之后几百毫秒才做客户端跳转
     * （如 51job 根地址 → /Revision/navigate/?rt=时间戳）。load 刚完成就快照会记到跳转前的地址，
     * 下次 open 拿跳转后的地址去比对永远不相等，于是每次调用都重新整页导航。</p>
     */
    private void rememberSettled(ChromeBrowser p, String normalizedTarget) {
        String last = currentUrlQuietly(p);
        int stable = 0;
        long deadline = System.nanoTime() + Duration.ofMillis(SETTLE_MAX_WAIT_MS).toNanos();
        while (System.nanoTime() < deadline) {
            sleep(SETTLE_POLL_MS);
            String now = currentUrlQuietly(p);
            if (now.isEmpty()) continue;
            if (now.equals(last)) {
                stable++;
                if (stable >= SETTLE_STABLE_READS) break;
            } else {
                stable = 0;
                last = now;
            }
        }
        if (last.isEmpty()) return;
        session.getBrowser().rememberSettledUrl(normalizedTarget, pathKey(last));
    }

    /** 落定态比对键：归一化后去掉 query，只留 scheme://host[:port]/path。 */
    private String pathKey(String url) {
        String normalized = normalizeUrl(url);
        int q = normalized.indexOf('?');
        return q < 0 ? normalized : normalized.substring(0, q);
    }

    /**
     * URL 归一化：scheme/host 小写、去默认端口、去 fragment、去路径尾斜杠、
     * 丢弃配置的跟踪参数并把剩余 query 按字典序排序。业务参数一律保留，
     * 因此 ?id=1 与 ?id=2 仍被视为不同页面。无法解析时退化为小写原串。
     */
    private String normalizeUrl(String url) {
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
            String query = normalizeQuery(uri.getRawQuery());
            if (!query.isEmpty()) sb.append('?').append(query);
            return sb.toString();
        } catch (URISyntaxException e) {
            return raw.toLowerCase(Locale.ROOT);
        }
    }

    private String normalizeQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isEmpty()) return "";
        Set<String> ignored = anchor.getIgnoredQueryParams();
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

    private static String hostOf(String url) {
        if (url == null || url.isBlank()) return "";
        try {
            String host = new URI(encodeIllegal(url.trim())).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (URISyntaxException e) {
            return "";
        }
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

    /** 当前阻塞空闲判定的在途请求数：只算 XHR/Fetch，长连接与长轮询等长请求不计入。 */
    public int pendingRequestCount() {
        return requireNetworkMonitor().pendingCount();
    }

    /** 等待网络空闲：最后一个 XHR/Fetch 结束后连续保持配置的静默窗口、期间无新请求；超时返回 false。 */
    public boolean waitNetworkIdle(long timeoutSeconds) {
        requireTimeout(timeoutSeconds);
        return requireNetworkMonitor().awaitIdle(Duration.ofSeconds(timeoutSeconds).toMillis(), -1);
    }

    /** 等待网络空闲：最后一个 XHR/Fetch 结束后连续保持 quietMillis 静默、期间无新请求；超时返回 false。 */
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
     * 元素当前是否可见：单次探测，不等待、不打告警日志。
     * 适合放进 waitUntil 当轮询条件——waitElement 超时会告警，高频轮询会刷屏。
     */
    public boolean isVisible(String selector) {
        requireSelector(selector);
        return visibleNow(page(), selector);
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
            clickObjectId(p, objectId, timeoutSeconds);
            return null;
        });
    }

    /** 在已取到的可见元素上执行拟人点击：滚动入视口 → 曲线移动 → 随机落点 → 按住抬起。 */
    private void clickObjectId(ChromeBrowser p, String objectId, long timeoutSeconds) {
        human.pauseBeforeAction();
        scrollIntoViewHuman(p, objectId, timeoutSeconds);
        double[] target = clickTarget(p, objectId);
        humanMoveTo(p, target[0], target[1]);
        human.pauseBeforeClick();
        p.dispatchMouseClick(target[0], target[1], p.getPageLoadTimeoutMs(), human.clickHoldMs());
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

    /**
     * 页面当前滚动偏移（CSS 像素），用于把视口坐标换算成文档坐标。
     * 读不到时按 0 处理：未滚动的页面本来就是 0，截图区域不会因此错位。
     */
    private double[] scrollOffsetOf(ChromeBrowser p) {
        try {
            Object raw = p.evaluateValue("({x: window.scrollX || 0, y: window.scrollY || 0})");
            if (raw instanceof Map<?, ?> map) {
                return new double[]{numOrZero(map.get("x")), numOrZero(map.get("y"))};
            }
        } catch (RuntimeException e) {
            log.debug("读取页面滚动偏移失败，按 0 处理: {}", e.getMessage());
        }
        return new double[]{0, 0};
    }

    private static double numOrZero(Object value) {
        return value instanceof Number n ? n.doubleValue() : 0;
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

    /** 当前页面 HTML 源码。 */
    public String pageSource() {
        String html = page().evaluateString("document.documentElement ? document.documentElement.outerHTML : ''");
        return html == null ? "" : html;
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
     * 元素截图：先拟人滚动到元素，再按其 CSS 像素矩形裁剪。
     * 元素不在 DOM 或超时不可见时抛 {@link BrowserElementNotFoundException}。
     *
     * <p>注意：{@code captureBeyondViewport=true} 的 clip 用的是<b>文档坐标</b>，
     * 而 getBoundingClientRect 给的是视口坐标，必须补上页面滚动偏移。
     * 元素被祖先容器的 overflow 裁剪时，截图只包含实际绘制出来的部分——
     * 内层滚动容器里被滚出去的内容不会出现在图里，这种页面要改用整页截图或分段拼接。</p>
     */
    public byte[] screenshotElement(String selector, long timeoutSeconds) {
        ChromeBrowser p = page();
        return withVisibleElement(selector, timeoutSeconds, objectId -> {
            scrollIntoViewHuman(p, objectId, timeoutSeconds);
            double[] rect = rectOf(p, objectId);
            double[] scroll = scrollOffsetOf(p);
            return p.screenshotRegion(rect[0] + scroll[0], rect[1] + scroll[1], rect[2], rect[3]);
        });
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
        requireTimeout(timeoutSeconds);
        ChromeBrowser p = page();
        Path dir = artifacts.newDownloadDir();
        try (DownloadMonitor monitor = p.openDownloadMonitor(dir, artifacts.downloadsRoot())) {
            withVisibleElement(selector, timeoutSeconds, objectId -> {
                clickObjectId(p, objectId, timeoutSeconds);
                return null;
            });
            DownloadMonitor.Completed completed =
                    monitor.awaitCompleted(Duration.ofSeconds(timeoutSeconds).toMillis());
            return completed.path().toString();
        }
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
