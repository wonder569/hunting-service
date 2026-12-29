package com.rfkj.huntingnode.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rfkj.huntingnode.cdpsdk.CdpException;
import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;
import com.rfkj.huntingnode.cdpsdk.DownloadMonitor;
import groovy.lang.Closure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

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

    /** 元素截图用：隐藏滚动条，避免滚动出现/消失时布局宽度跳动导致切片横向错位。 */
    private static final String CAPTURE_HIDE_SCROLLBAR_ID = "__hunting_capture_hide_scrollbar";

    /** 元素截图用：元素文档坐标（视口坐标 + 滚动偏移）与文档/视口尺寸。 */
    private static final String CAPTURE_GEOMETRY_FN = """
            function () {
              var r = this.getBoundingClientRect();
              var se = document.scrollingElement || document.documentElement;
              return { x: r.left + (window.scrollX || 0), y: r.top + (window.scrollY || 0),
                       w: r.width, h: r.height,
                       vw: window.innerWidth || document.documentElement.clientWidth || 1280,
                       vh: window.innerHeight || document.documentElement.clientHeight || 720,
                       docH: Math.max(se ? se.scrollHeight : 0, document.body ? document.body.scrollHeight : 0) };
            }
            """;

    /**
     * 元素截图用：当前滚动位置与遮挡容器的 fixed/sticky 元素最大底部（CSS 像素）。
     * 只统计横向与元素有交叠、且当前在视口内可见的固定层，避免把右侧浮钮/底部条误算进来。
     */
    private static final String CAPTURE_SLICE_STATE_FN = """
            function () {
              var er = this.getBoundingClientRect();
              var overlayBottom = 0;
              var all = document.querySelectorAll('*');
              for (var i = 0; i < all.length; i++) {
                var e = all[i];
                var st = window.getComputedStyle(e);
                if (!st || (st.position !== 'fixed' && st.position !== 'sticky')) continue;
                var r = e.getBoundingClientRect();
                if (r.width === 0 || r.height === 0) continue;
                if (r.right <= er.left + 20 || r.left >= er.right - 20) continue;
                if (r.bottom <= 0 || r.top >= window.innerHeight) continue;
                if (st.visibility === 'hidden' || st.display === 'none' || parseFloat(st.opacity) === 0) continue;
                if (r.bottom > overlayBottom) overlayBottom = r.bottom;
              }
              return { scrollY: window.scrollY || 0,
                       vw: window.innerWidth || document.documentElement.clientWidth || 1280,
                       vh: window.innerHeight || document.documentElement.clientHeight || 720,
                       overlayBottom: Math.ceil(overlayBottom) };
            }
            """;

    /** 截图切片稳定等待：滚动后等吸顶/懒加载布局落定再抓帧。 */
    private static final long CAPTURE_SETTLE_MS = 350;

    /** 单个截图切片：一张整视口 PNG 及其负责的页面纵向区间（CSS 像素）。 */
    private record CaptureSlice(byte[] png, double scrollY, double vw, double vh,
                                double bandStart, double bandEnd) {
    }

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
     * 当前页的 readySelector 已可见时不导航；readySelector 为空时退化为普通 open。
     */
    public String open(String url, String readySelector, long timeoutSeconds) {
        if (readySelector == null || readySelector.isBlank()) {
            return open(url);
        }
        String target = absoluteUrl(url);
        requireTimeout(timeoutSeconds);
        ChromeBrowser p = page();
        if (visibleNow(p, readySelector)) {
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

    public void clickInParent(String innerSelector, String outSelector, String targetSelector) {
        requireSelector(innerSelector);
        requireSelector(outSelector);
        requireSelector(targetSelector);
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
                """.formatted(jsString(innerSelector), jsString(outSelector), jsString(targetSelector));
        String objectId = p.evaluateObjectId(locateTarget);
        if (objectId == null) {
            throw new BrowserElementNotFoundException("无法在最近的匹配父元素内唯一定位可见目标: innerSelector="
                    + innerSelector + ", outSelector=" + outSelector + ", targetSelector=" + targetSelector);
        }
        try {
            clickObjectId(p, objectId, 0, locateTarget);
        } finally {
            p.releaseObject(objectId);
        }
    }

    /** 在已取到的可见元素上执行拟人点击：滚动入视口 → 曲线移动 → 随机落点 → 按住抬起。 */
    private void clickObjectId(ChromeBrowser p, String objectId, long timeoutSeconds) {
        clickObjectId(p, objectId, timeoutSeconds, null);
    }

    private void clickObjectId(ChromeBrowser p, String objectId, long timeoutSeconds, String locateTarget) {
        human.pauseBeforeAction();
        scrollIntoViewHuman(p, objectId, timeoutSeconds);
        double[] target = clickTarget(p, objectId);
        humanMoveTo(p, target[0], target[1]);
        human.pauseBeforeClick();
        // 虚拟列表可能在滚动或移动期间复用节点，点击前重新核对归属与落点。
        if (locateTarget != null && !Boolean.TRUE.equals(p.callFunction(objectId, """
                function (x, y) {
                  return this === %s && this.contains(document.elementFromPoint(x, y));
                }
                """.formatted(locateTarget), target[0], target[1]))) {
            throw new BrowserElementNotFoundException("点击前目标已变化或被遮挡");
        }
        p.dispatchMouseClick(target[0], target[1], human.clickHoldMs());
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
                p.dispatchMouseClick(target[0], target[1], human.clickHoldMs());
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
        ChromeBrowser p = page();
        double[] viewport = viewportOf(p);
        double vw = viewport[0];
        double vh = viewport[1];
        long deadline = System.nanoTime() + Duration.ofMillis(total).toNanos();
        while (System.nanoTime() < deadline) {
            human.driftPause();
            if (System.nanoTime() >= deadline) break;
            double px = session.getPointerX();
            double py = session.getPointerY();
            if (Double.isNaN(px) || Double.isNaN(py) || px <= 0 || py <= 0 || px >= vw || py >= vh) {
                px = vw * human.randomDouble(0.35, 0.65);
                py = vh * human.randomDouble(0.35, 0.65);
            }
            int move = Math.max(1, human.driftMovePx());
            double nx = clamp(px + human.randomDouble(-move, move), 1, vw - 1);
            double ny = clamp(py + human.randomDouble(-move, move), 1, vh - 1);
            humanMoveTo(p, nx, ny);
            if (human.driftWheel()) {
                int step = Math.max(1, human.driftWheelPx());
                double[] point = wheelPoint(p, vw, vh);
                // 阅读时上下都可能滚，方向随机
                p.dispatchMouseWheel(point[0], point[1], 0, human.randomDouble(0, 1) < 0.5 ? -step : step);
            }
        }
    }

    private static void requireWaitRange(long minMs, long maxMs) {
        if (minMs < 0 || maxMs < 0) {
            throw new IllegalArgumentException("等待时长不能小于 0");
        }
        if (maxMs < minMs) {
            throw new IllegalArgumentException("maxMs 不能小于 minMs");
        }
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    /** 当前视口尺寸（CSS 像素），读不到时退回 1280×720。 */
    private double[] viewportOf(ChromeBrowser p) {
        try {
            Object vp = p.evaluateValue("({w: window.innerWidth || 1280, h: window.innerHeight || 720})");
            if (vp instanceof Map<?, ?> map) {
                return new double[]{Math.max(1, num(map.get("w"))), Math.max(1, num(map.get("h")))};
            }
        } catch (RuntimeException e) {
            log.debug("读取视口尺寸失败，退回默认值: {}", e.getMessage());
        }
        return new double[]{1280, 720};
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
                return new double[]{num(map.get("x")), num(map.get("y"))};
            }
        } catch (RuntimeException e) {
            log.debug("读取页面滚动偏移失败，按 0 处理: {}", e.getMessage());
        }
        return new double[]{0, 0};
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
        double[] viewport = viewportOf(p);
        return new double[]{viewport[0] * human.randomDouble(0.25, 0.75),
                viewport[1] * human.randomDouble(0.25, 0.75)};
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
     * 命中测试：返回视口坐标 (x, y) 处的最顶层元素描述 + 祖先链（每层 tag/id/class/text 摘要）。
     * 用于定位“某个可见位置到底是什么元素、能点什么”。
     */
    private static final String INSPECT_AT_FN = """
            function (x, y, maxText) {
              var el = document.elementFromPoint(x, y);
              if (!el) return null;
              function brief(node) {
                if (!node || node.nodeType !== 1) return null;
                var text = (node.innerText !== undefined ? node.innerText : (node.textContent || '')).replace(/\\s+/g, ' ').trim();
                if (text.length > maxText) text = text.slice(0, maxText) + '…';
                return { tag: String(node.tagName).toLowerCase(), id: node.id || null,
                         className: (node.getAttribute && node.getAttribute('class')) || null, text: text || null };
              }
              var chain = [];
              var cur = el;
              while (cur && cur.nodeType === 1 && chain.length < 12) { chain.push(brief(cur)); cur = cur.parentElement; }
              var rect = el.getBoundingClientRect();
              return { hit: brief(el), ancestors: chain, x: x, y: y,
                       rect: { x: Math.round(rect.left), y: Math.round(rect.top), w: Math.round(rect.width), h: Math.round(rect.height) } };
            }
            """;

    /** DOM 探针属性白名单（JS 数组字面量）：query 复用；与 DOM_SNAPSHOT_FN 内的 KEEP_ATTRS 保持一致。 */
    private static final String KEEP_ATTRS_JS = "['id', 'class', 'href', 'src', 'value', 'type', 'name', 'placeholder', 'role', 'aria-label', 'title', 'alt']";

    /** 精简 DOM 树：剪除无语义元素与注释，属性白名单，只保留可见/交互元素，控制输出体积。 */
    private static final String DOM_SNAPSHOT_FN = """
            function (rootSelector, maxDepth, maxText, maxNodes) {
              // 无语义、无参考价值的元素：整棵剪掉（不遍历其子树）
              var SKIP = { SCRIPT:1, STYLE:1, NOSCRIPT:1, TEMPLATE:1, IMG:1, SVG:1, CANVAS:1, VIDEO:1, AUDIO:1, PICTURE:1, IFRAME:1, HEAD:1, LINK:1, META:1, BR:1, HR:1 };
              // 交互元素：深度超出 maxDepth 后仍继续下沉
              var INTERACTIVE = { A:1, BUTTON:1, INPUT:1, TEXTAREA:1, SELECT:1, OPTION:1, LABEL:1, FORM:1 };
              // 属性白名单：仅保留定位/语义关键属性，丢弃 data-* 等动态数据
              var KEEP_ATTRS = { role:1, 'class':1, id:1, name:1, type:1, value:1, placeholder:1,
                                 href:1, src:1, alt:1, title:1, 'aria-label':1 };
              var root = document.body;
              if (rootSelector) { var m = document.querySelector(rootSelector); if (m) root = m; }
              var count = 0;
              function visible(el) {
                if (!el || el.nodeType !== 1) return false;
                var r = el.getBoundingClientRect();
                if (r.width <= 0 || r.height <= 0) return false;
                var s = el.ownerDocument && el.ownerDocument.defaultView ? el.ownerDocument.defaultView.getComputedStyle(el) : null;
                return !s || (s.visibility !== 'hidden' && s.display !== 'none');
              }
              function collectAttrs(el) {
                var out = {};
                if (!el.attributes) return out;
                for (var i = 0; i < el.attributes.length; i++) {
                  var a = el.attributes[i];
                  var k = a.name;
                  if (!KEEP_ATTRS[k]) continue;
                  var v = a.value;
                  if (v != null && v !== '') out[k] = String(v).slice(0, 120);
                }
                // input/textarea 的当前值单独补进 value，避免漏掉用户输入态
                var tag = String(el.tagName).toLowerCase();
                if ((tag === 'input' || tag === 'textarea') && el.value != null && el.value !== '') {
                  out.value = String(el.value).slice(0, 120);
                }
                return out;
              }
              function walk(node, depth, out) {
                if (!node || count >= maxNodes) return;
                if (node.nodeType !== 1) return;   // 过滤注释(8)、文本(3)等非元素节点
                var el = node;
                var upperTag = String(el.tagName || '').toUpperCase();
                if (SKIP[upperTag]) return null;   // 剪除无语义元素及其整棵子树
                var tag = upperTag.toLowerCase();
                if (!visible(el)) return null;     // 不可见元素：整棵剪掉，不再下钻其子树
                var isInteractive = !!INTERACTIVE[upperTag] || !!el.getAttribute('role')
                    || el.getAttribute('tabindex') != null;
                var keep = depth <= maxDepth || isInteractive;
                var nodeInfo = null;
                if (keep) {
                  count++;
                  var text = '';
                  var childEls = el.children ? el.children.length : 0;
                  var directText = '';
                  for (var k = 0; k < el.childNodes.length; k++) { var n = el.childNodes[k]; if (n.nodeType === 3) directText += n.nodeValue; }
                  if (childEls === 0 || upperTag === 'A' || upperTag === 'BUTTON') {
                    text = (el.innerText !== undefined ? el.innerText : (el.textContent || '')).replace(/\\s+/g, ' ').trim();
                  } else {
                    text = directText.replace(/\\s+/g, ' ').trim();
                  }
                  if (text.length > maxText) text = text.slice(0, maxText) + '…';
                  var r = el.getBoundingClientRect();
                  nodeInfo = { tag: tag, id: el.id || null, className: (el.getAttribute && el.getAttribute('class')) || null,
                               text: text || null,
                               attrs: collectAttrs(el),
                               rect: { x: Math.round(r.left), y: Math.round(r.top), w: Math.round(r.width), h: Math.round(r.height) },
                               children: [] };
                }
                if (depth < maxDepth || isInteractive) {
                  for (var j = 0; j < el.children.length; j++) {
                    var child = walk(el.children[j], depth + 1, nodeInfo && nodeInfo.children ? nodeInfo.children : null);
                    if (child && !nodeInfo) { out.push(child); } else if (child && nodeInfo) { nodeInfo.children.push(child); }
                  }
                }
                return nodeInfo;
              }
              var top = [];
              for (var i = 0; i < root.children.length; i++) { var c = walk(root.children[i], 0, top); if (c) top.push(c); }
              return { url: location.href, title: document.title, truncated: count >= maxNodes, nodes: top };
            }
            """;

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
        return page().evaluateValue("(" + DOM_SNAPSHOT_FN + ")(" + jsString(sel) + ", " + depth + ", " + text + ", " + nodes + ")");
    }

    /** DOM 探针：返回匹配选择器的所有可见元素描述列表（无匹配时为空列表）。 */
    public Object query(String selector) {
        requireSelector(selector);
        ensureActive();
        return page().evaluateValue("(function (sel, maxText) {"
                + " var list = document.querySelectorAll(sel); var out = [];"
                + " for (var i = 0; i < list.length && out.length < 50; i++) {"
                + "   var el = list[i]; var r = el.getBoundingClientRect();"
                + "   var s = el.ownerDocument && el.ownerDocument.defaultView ? el.ownerDocument.defaultView.getComputedStyle(el) : null;"
                + "   if (!(r.width > 0 && r.height > 0 && s && s.visibility !== 'hidden' && s.display !== 'none')) continue;"
                + "   var text = (el.innerText !== undefined ? el.innerText : (el.textContent || '')).replace(/\\s+/g, ' ').trim();"
                + "   if (text.length > maxText) text = text.slice(0, maxText) + '…';"
                + "   var attrs = {};"
                + "   " + KEEP_ATTRS_JS + ".forEach(function (k) {"
                + "     var v = el.getAttribute(k); if (v != null && v !== '') attrs[k] = String(v).slice(0, 120);"
                + "   });"
                + "   out.push({ index: i, tag: String(el.tagName).toLowerCase(), id: el.id || null, className: attrs['class'] || null,"
                + "     text: text || null, attrs: attrs,"
                + "     rect: { x: Math.round(r.left), y: Math.round(r.top), w: Math.round(r.width), h: Math.round(r.height) } });"
                + " }"
                + " return out; })(" + jsString(selector) + ", 60)");
    }

    /** DOM 探针：命中测试——返回视口坐标 (x, y) 处最顶层元素描述与祖先链。 */
    public Object inspectAt(double x, double y) {
        ensureActive();
        return page().evaluateValue("(" + INSPECT_AT_FN + ")(" + x + ", " + y + ", 60)");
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
     *
     * <p>为什么不用 {@code Page.captureScreenshot} 的 clip：clip 在页面存在缩放（DPR ≠ 1）
     * 或使用 captureBeyondViewport 时会出现坐标偏移（实测 51job 简历页整体左移一个 padding），
     * 且 {@code screenshotRegion} 超出视口部分需要靠 captureBeyondViewport 重排页面。
     * 这里改为只抓整视口截图再裁剪拼接：</p>
     * <ol>
     *   <li>临时隐藏滚动条，避免滚动前后布局宽度跳动；</li>
     *   <li>按视口步进滚动，每屏抓一张整视口截图；</li>
     *   <li>每屏动态测量遮挡元素的 fixed/sticky 浮层（如吸顶头部）最大底部，只取浮层以下、
     *       且不与上一片重叠的页面区间，避免拼缝处出现导航条或内容被盖；</li>
     *   <li>用 ImageIO 按 CSS 尺寸裁剪每片并纵向拼成最终 PNG；结束后恢复原滚动位置。</li>
     * </ol>
     *
     * <p>局限：元素被自身或祖先的 overflow 裁剪、且内部滚动容器不在页面滚动链上时，
     * 只能截到当前可见部分（与旧实现一致）。</p>
     *
     * @param selector       CSS 选择器（取第一个可见元素）
     * @param timeoutSeconds 等待元素可见的超时秒数
     * @return PNG 字节（非 base64）
     * @throws BrowserElementNotFoundException 元素不可见或不存在
     */
    public byte[] screenshotElement(String selector, long timeoutSeconds) {
        ChromeBrowser p = page();
        return withVisibleElement(selector, timeoutSeconds, objectId -> captureElementStitched(p, selector, objectId));
    }

    /**
     * 滚动拼接元素截图：元素文档坐标 → 逐屏抓图 → 剔除固定浮层遮挡 → 按 CSS 矩形裁剪拼接。
     * 全过程临时隐藏滚动条并恢复原滚动位置。
     */
    private byte[] captureElementStitched(ChromeBrowser p, String selector, String objectId) {
        double[] originalScroll = scrollOffsetOf(p);
        boolean injected = false;
        try {
            Object injectedRaw = p.evaluateValue("(function () {"
                    + " if (document.getElementById('" + CAPTURE_HIDE_SCROLLBAR_ID + "')) return false;"
                    + " var s = document.createElement('style');"
                    + " s.id = '" + CAPTURE_HIDE_SCROLLBAR_ID + "';"
                    + " s.textContent = 'html::-webkit-scrollbar{display:none!important}';"
                    + " (document.head || document.documentElement).appendChild(s);"
                    + " return true; })()");
            injected = Boolean.TRUE.equals(injectedRaw);
            if (injected) {
                sleep(150);
            }

            Map<?, ?> geometry = asMap(p.callFunction(objectId, CAPTURE_GEOMETRY_FN), "读取元素几何信息失败");
            double x = num(geometry.get("x"));
            double y = num(geometry.get("y"));
            double w = num(geometry.get("w"));
            double h = num(geometry.get("h"));
            double vh = Math.max(1, num(geometry.get("vh")));
            double docH = num(geometry.get("docH"));
            if (w <= 0 || h <= 0) {
                throw new CdpException("元素尺寸为 0，无法截图: width=" + w + ", height=" + h);
            }
            double top = Math.max(0, Math.floor(y));
            double bottom = Math.ceil(y + h);
            double maxScroll = Math.max(0, docH - vh);

            // 先把元素顶部放到视口上部（留 200px 余量），若被吸顶浮层盖住再往回退
            double scroll = clamp(top - 200, 0, maxScroll);
            scrollPageTo(p, scroll);
            sleep(CAPTURE_SETTLE_MS);
            Map<?, ?> state = asMap(p.callFunction(objectId, CAPTURE_SLICE_STATE_FN), "读取遮挡信息失败");
            for (int adjust = 0; adjust < 3; adjust++) {
                double overlay = num(state.get("overlayBottom"));
                double currentScroll = num(state.get("scrollY"));
                if (overlay <= 0 || top - currentScroll >= overlay + 2) break;
                double next = clamp(currentScroll - (overlay + 2 - (top - currentScroll)), 0, maxScroll);
                if (next >= currentScroll - 0.5) break;
                scrollPageTo(p, next);
                sleep(CAPTURE_SETTLE_MS);
                state = asMap(p.callFunction(objectId, CAPTURE_SLICE_STATE_FN), "读取遮挡信息失败");
            }

            List<CaptureSlice> slices = new ArrayList<>();
            double covered = 0;
            for (int index = 0; index < 40; index++) {
                state = asMap(p.callFunction(objectId, CAPTURE_SLICE_STATE_FN), "读取遮挡信息失败");
                double currentScroll = num(state.get("scrollY"));
                double vw = Math.max(1, num(state.get("vw")));
                double currentVh = Math.max(1, num(state.get("vh")));
                double overlay = num(state.get("overlayBottom"));
                byte[] png = p.screenshot();

                double bandStart = index == 0 ? top : Math.max(top, Math.max(covered, currentScroll + overlay + 2));
                double bandEnd = Math.min(bottom, currentScroll + currentVh);
                if (bandStart > covered + 0.5 && index > 0) {
                    log.warn("元素截图切片存在间隙: selector={}, covered={}, bandStart={}（浮层高度变化）",
                            selector, covered, bandStart);
                }
                if (bandEnd > bandStart + 0.5) {
                    slices.add(new CaptureSlice(png, currentScroll, vw, currentVh, bandStart, bandEnd));
                    covered = Math.max(covered, bandEnd);
                } else {
                    log.debug("元素截图切片无有效区域: scroll={}, overlay={}, band=[{}, {}]",
                            currentScroll, overlay, bandStart, bandEnd);
                }
                if (covered >= bottom - 0.5) {
                    break;
                }
                if (currentScroll >= maxScroll - 0.5) {
                    log.warn("元素截图已滚到底仍有未覆盖区域（元素可能被内部滚动容器裁剪）: covered={}, bottom={}",
                            covered, bottom);
                    break;
                }
                // 下一屏滚动到"本片已覆盖位置 - 浮层高度"：刚好把新视口可用区域顶到 covered，不重不漏
                double nextScroll = Math.floor(covered - overlay - 2);
                if (nextScroll <= currentScroll + 1) {
                    nextScroll = Math.min(maxScroll, currentScroll + Math.max(200, currentVh - overlay - 10));
                }
                scrollPageTo(p, Math.min(maxScroll, nextScroll));
                sleep(CAPTURE_SETTLE_MS);
            }
            if (slices.isEmpty()) {
                throw new CdpException("元素截图未采集到有效切片");
            }
            return stitchSlices(slices, x, top, w, bottom);
        } finally {
            try {
                if (injected) {
                    p.evaluateValue("(function () {"
                            + " var s = document.getElementById('" + CAPTURE_HIDE_SCROLLBAR_ID + "');"
                            + " if (s && s.parentNode) s.parentNode.removeChild(s);"
                            + " return true; })()");
                }
                scrollPageTo(p, originalScroll[0], originalScroll[1]);
            } catch (RuntimeException e) {
                log.debug("恢复滚动位置/移除截图样式失败: {}", e.getMessage());
            }
        }
    }

    /** 瞬时滚动到页面指定纵坐标（禁用平滑滚动，保证截图位置可控）。 */
    private static void scrollPageTo(ChromeBrowser p, double top) {
        scrollPageTo(p, 0, top);
    }

    /** 瞬时滚动到页面指定坐标（禁用平滑滚动，保证截图位置可控）。 */
    private static void scrollPageTo(ChromeBrowser p, double left, double top) {
        p.evaluateValue("(function () {"
                + " window.scrollTo({ top: " + jsNumber(Math.max(0, top))
                + ", left: " + jsNumber(Math.max(0, left)) + ", behavior: 'instant' });"
                + " return window.scrollY || 0; })()");
    }

    private static String jsNumber(double value) {
        return Double.toString(value);
    }

    private static Map<?, ?> asMap(Object value, String message) {
        if (value instanceof Map<?, ?> map) {
            return map;
        }
        throw new CdpException(message + ": " + value);
    }

    /** 裁剪各切片并按页面纵向坐标拼成最终 PNG；输出像素比例 = 截图像素 / CSS 像素。 */
    private static byte[] stitchSlices(List<CaptureSlice> slices, double x, double top, double w, double bottom) {
        try {
            BufferedImage first = ImageIO.read(new ByteArrayInputStream(slices.get(0).png()));
            if (first == null) {
                throw new CdpException("截图数据无法解码为 PNG");
            }
            double scale = first.getWidth() / slices.get(0).vw();
            int canvasWidth = Math.max(1, (int) Math.round(w * scale));
            int canvasHeight = Math.max(1, (int) Math.round((bottom - top) * scale));
            BufferedImage canvas = new BufferedImage(canvasWidth, canvasHeight, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = canvas.createGraphics();
            try {
                g.setColor(Color.WHITE);
                g.fillRect(0, 0, canvasWidth, canvasHeight);
                for (int i = 0; i < slices.size(); i++) {
                    CaptureSlice slice = slices.get(i);
                    BufferedImage img = i == 0 ? first : ImageIO.read(new ByteArrayInputStream(slice.png()));
                    if (img == null) {
                        continue;
                    }
                    double k = img.getWidth() / slice.vw();
                    int srcLeft = clampInt((int) Math.round(x * k), 0, img.getWidth());
                    int srcRight = clampInt((int) Math.round((x + w) * k), 0, img.getWidth());
                    int srcTop = clampInt((int) Math.round((slice.bandStart - slice.scrollY) * k), 0, img.getHeight());
                    int srcBottom = clampInt((int) Math.round((slice.bandEnd - slice.scrollY) * k), 0, img.getHeight());
                    if (srcRight <= srcLeft || srcBottom <= srcTop) {
                        continue;
                    }
                    int dstTop = (int) Math.round((slice.bandStart - top) * scale);
                    int dstBottom = (int) Math.round((slice.bandEnd - top) * scale);
                    g.drawImage(img, 0, dstTop, canvasWidth, dstBottom,
                            srcLeft, srcTop, srcRight, srcBottom, null);
                }
            } finally {
                g.dispose();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(canvas, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new CdpException("元素截图拼接失败: " + e.getMessage(), e);
        }
    }

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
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
