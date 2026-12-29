package com.rfkj.huntingnode.runtime.policy;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 页面锚点策略：把"页面状态"当作浏览器实例的长期资产，逻辑会话只是借用而不是推倒重来。
 *
 * <p>脚本依赖的其实是"落在能点菜单的起点"这个后置条件，而不是"发生了一次 GET 首页"这个动作。
 * 因此 open 改为先校验锚点是否已就绪，不满足才分级回锚（点站内链接 → 页面内 location.assign →
 * Page.navigate 兜底），会话收尾默认不再整页回首页。可在 application.yml 的 app.browser.anchor 下调整。</p>
 */
@Component
public class AnchorPolicy {

    /** open 是否先校验锚点、命中即跳过导航；false 恢复"每次无条件整页导航"的旧行为。 */
    @Value("${app.browser.anchor.idempotent-open:true}")
    private boolean idempotentOpen = true;

    /** 是否允许软回锚（点站内链接 / 页面内 location.assign）；false 时直接走 Page.navigate。 */
    @Value("${app.browser.anchor.soft-navigation:true}")
    private boolean softNavigation = true;

    /**
     * 菜单锚元素 selector：配置后"菜单可见"即视为锚点就绪，URL 不必等于首页，
     * 上一个任务停在详情页时下一个任务可以零导航直接点菜单。留空则退化为 URL + readyState 判定。
     * 应配站点专属的稳定容器，避免通用类名（如 .el-menu）在无关页面误命中。
     */
    @Value("${app.browser.anchor.menu-selector:}")
    private String menuSelector = "";

    /** URL 归一化比较时丢弃的跟踪参数（逗号分隔，大小写不敏感）；业务参数一律保留。 */
    @Value("${app.browser.anchor.ignored-query-params:_t,spm,timestamp,ts,_}")
    private String ignoredQueryParams = "_t,spm,timestamp,ts,_";

    /** 会话收尾是否整页回渠道首页（旧行为）；默认 false，只做关多余标签等轻量清理。 */
    @Value("${app.browser.anchor.reset-on-close:false}")
    private boolean resetOnClose = false;

    private volatile Set<String> ignoredQueryParamSet;

    public boolean isIdempotentOpen() {
        return idempotentOpen;
    }

    public boolean isSoftNavigation() {
        return softNavigation;
    }

    public String getMenuSelector() {
        return menuSelector == null ? "" : menuSelector.trim();
    }

    public boolean hasMenuSelector() {
        return !getMenuSelector().isEmpty();
    }

    public boolean isResetOnClose() {
        return resetOnClose;
    }

    /** 忽略参数集合（小写）：懒解析一次，配置注入后不再变化。 */
    public Set<String> getIgnoredQueryParams() {
        Set<String> local = ignoredQueryParamSet;
        if (local == null) {
            Set<String> parsed = new LinkedHashSet<>();
            String raw = ignoredQueryParams == null ? "" : ignoredQueryParams;
            for (String item : raw.split(",")) {
                String name = item.trim().toLowerCase(Locale.ROOT);
                if (!name.isEmpty()) parsed.add(name);
            }
            local = Set.copyOf(parsed);
            ignoredQueryParamSet = local;
        }
        return local;
    }

    /** 静态默认实例：用于非 Spring 构造场景（如单元测试）。 */
    public static AnchorPolicy defaults() {
        return new AnchorPolicy();
    }
}