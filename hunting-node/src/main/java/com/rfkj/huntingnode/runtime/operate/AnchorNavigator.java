package com.rfkj.huntingnode.runtime.operate;

import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;
import com.rfkj.huntingnode.runtime.browser.BrowserSession;
import com.rfkj.huntingnode.runtime.policy.AnchorPolicy;
import com.rfkj.huntingnode.runtime.policy.HumanBehavior;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 页面锚点与导航：幂等 open 的就绪判定、分级回锚（站内链接 → 页面内跳转 → Page.navigate）与落定地址记录。
 * URL 归一化委托给 {@link PageUrls}，菜单锚可见性委托给 {@link ElementProbe}，站内链接点击委托给 {@link HumanInput}。
 */
final class AnchorNavigator {

    private static final Logger log = LoggerFactory.getLogger(AnchorNavigator.class);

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
    private final HumanInput input;

    AnchorNavigator(BrowserSession session, HumanBehavior human, AnchorPolicy anchor, HumanInput input) {
        this.session = session;
        this.human = human;
        this.anchor = anchor;
        this.input = input;
    }

    /**
     * 确保落在目标页面（无协议时自动补 https://），返回最终地址（可能已重定向）。
     *
     * <p>幂等语义：锚点已就绪则零导航直接返回，不重复整页刷新同一地址。
     * 未就绪时分级回锚：点站内指向目标的链接（有 user activation 与 Referer，最像真人）
     * → 页面内 location.assign（保留 Referer）→ Page.navigate 兜底。</p>
     */
    String open(String url) {
        String target = PageUrls.absoluteUrl(url);
        ChromeBrowser p = session.getPage();
        String normalizedTarget = normalize(target);
        if (atAnchor(p, target, normalizedTarget)) {
            log.debug("锚点已就绪，跳过导航: {}", target);
            return p.currentUrl();
        }
        human.pauseBeforeAction();
        navigateTo(p, target, normalizedTarget);
        rememberSettled(p, normalizedTarget);
        return p.currentUrl();
    }

    /** 强制重新整页加载目标页（open 的旧语义）：用于登录态切换、页面卡死等确实需要冷启动的场景。 */
    String openFresh(String url) {
        String target = PageUrls.absoluteUrl(url);
        ChromeBrowser p = session.getPage();
        human.pauseBeforeAction();
        p.navigate(target);
        rememberSettled(p, normalize(target));
        return p.currentUrl();
    }

    private String normalize(String url) {
        return PageUrls.normalizeUrl(url, anchor.getIgnoredQueryParams());
    }

    private String pathKey(String url) {
        return PageUrls.pathKey(url, anchor.getIgnoredQueryParams());
    }

    /** 锚点是否已就绪；未就绪但值得等渲染时给一段短宽限，避免为了等菜单再刷一次整页。 */
    private boolean atAnchor(ChromeBrowser p, String target, String normalizedTarget) {
        if (!anchor.isIdempotentOpen()) return false;
        if (anchorReady(p, normalizedTarget)) return true;
        String raw = currentUrlQuietly(p);
        String currentHost = PageUrls.hostOf(raw);
        String settled = session.getBrowser().settledUrl(normalizedTarget);
        // 已在目标地址、已在该目标的落定页（可能还在渲染）、或同域且配置了菜单锚时才值得等；
        // about:blank 与跨域冷启动直接回锚，不白等宽限
        boolean worthWaiting = normalize(raw).equals(normalizedTarget)
                || (settled != null && settled.equals(pathKey(raw)))
                || (anchor.hasMenuSelector() && !currentHost.isEmpty() && currentHost.equals(PageUrls.hostOf(target)));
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
        if (normalize(raw).equals(normalizedTarget)) return true;
        String settled = session.getBrowser().settledUrl(normalizedTarget);
        return settled != null && settled.equals(pathKey(raw));
    }

    private boolean isHomeTarget(String normalizedTarget) {
        String home = session.getBrowser().getHomeUrl();
        return home != null && !home.isBlank() && normalize(home).equals(normalizedTarget);
    }

    private boolean awaitAnchorReady(ChromeBrowser p, String normalizedTarget, long graceMs) {
        long deadline = System.nanoTime() + Duration.ofMillis(graceMs).toNanos();
        while (true) {
            if (anchorReady(p, normalizedTarget)) return true;
            if (System.nanoTime() >= deadline) return false;
            OperateSupport.sleep(OperateSupport.POLL_INTERVAL_MS);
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
        return !selector.isEmpty() && ElementProbe.visibleNow(p, selector);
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
        String host = PageUrls.hostOf(normalizedTarget);
        if (host.isEmpty()) return false;
        String before = currentUrlQuietly(p);
        List<Map<String, Object>> candidates = linkCandidates(p, host);
        if (candidates.isEmpty()) return false;
        Map<String, Object> best = pickHomeLink(candidates, normalizedTarget);
        if (best == null) return false;
        String href = String.valueOf(best.get("href"));
        String objectId = null;
        try {
            int index = (int) OperateSupport.num(best.get("i"));
            objectId = p.evaluateObjectId("(" + PICK_LINK_FN + ")(" + index + ", " + OperateSupport.jsString(href) + ")");
            if (objectId == null) {
                log.debug("站内链接已失效（DOM 重渲染），降级到页面内导航: {}", href);
                return false;
            }
            input.click(p, objectId, 5);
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
        boolean navigated = !after.isEmpty() && !after.equals(before) && host.equals(PageUrls.hostOf(after));
        if (!navigated) {
            log.debug("点击站内链接未发生导航，降级到页面内导航: {}", href);
        }
        return navigated;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> linkCandidates(ChromeBrowser p, String host) {
        Object raw;
        try {
            raw = p.evaluateValue("(" + LINK_CANDIDATES_FN + ")(" + OperateSupport.jsString(host)
                    + ", " + LINK_CANDIDATE_CAP + ")");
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
            if (href == null || !normalize(href.toString()).equals(normalizedTarget)) continue;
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
            OperateSupport.sleep(SETTLE_POLL_MS);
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
}
