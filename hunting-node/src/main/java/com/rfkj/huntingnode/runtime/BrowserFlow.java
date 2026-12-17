package com.rfkj.huntingnode.runtime;

import com.rfkj.huntingnode.browser.BrowserAutomation;
import com.rfkj.huntingnode.browser.BrowserPage;
import com.rfkj.huntingnode.browser.BrowserSession;
import com.rfkj.huntingnode.browser.BrowserSessionManager;
import com.rfkj.huntingnode.browser.PageElement;
import groovy.lang.Closure;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 单次 Groovy 工具调用内的浏览器流式操作对象。
 *
 * <p>非 Spring Bean：每次 {@link BrowserManage#start} 新建一个实例，因此
 * {@link #rows} 等状态不会在并发调用间串扰。浏览器实例的创建、Profile 解析、
 * 单节点复用与异常关闭全部委托给 {@code BrowserSessionManager}。</p>
 *
 * <p>脚本写法示例：</p>
 * <pre>{@code
 * def result = browserManage.start(args)
 *     .open('https://rd6.zhaopin.com/resume')
 *     .click('.search-btn')
 *     .input('#keyword', args.keyword)
 *     .click('.submit')
 *     .iterator('.resume-list .item', [
 *         name  : '.name',
 *         salary: '.salary',
 *         link  : 'a.detail@href'
 *     ])
 *     .each { row -> row.source = 'zhaopin' }   // 可直接改 row，结果会带上新字段
 *     .end()
 * return result
 * }</pre>
 */
public class BrowserFlow {

    private final BrowserAutomation browserAutomation;
    private final BrowserSessionManager sessionManager;
    private final Integer accountId;
    private final String profileKey;
    private final List<Map<String, String>> rows = new ArrayList<>();

    BrowserFlow(BrowserAutomation browserAutomation,
                BrowserSessionManager sessionManager,
                Integer accountId,
                String profileKey) {
        this.browserAutomation = browserAutomation;
        this.sessionManager = sessionManager;
        this.accountId = accountId;
        this.profileKey = profileKey;
    }

    public BrowserFlow open(String url) {
        String value = require(url, "url");
        return step(page -> page.open(value));
    }

    public BrowserFlow click(String selector) {
        String value = require(selector, "selector");
        return step(page -> page.click(value));
    }

    public BrowserFlow input(String selector, String value) {
        String target = require(selector, "selector");
        String text = value == null ? "" : value;
        return step(page -> page.type(target, text));
    }

    public BrowserFlow press(String selector, String key) {
        String target = require(selector, "selector");
        String actualKey = require(key, "key");
        return step(page -> page.press(target, actualKey));
    }

    /** 脚本内等待（带取消检查，不要直接 Thread.sleep）。 */
    public BrowserFlow sleep(long millis) {
        if (millis <= 0) {
            return this;
        }
        return step(page -> page.sleep(Duration.ofMillis(millis)));
    }

    /** 当前页面 URL，用于脚本里判断是否发生跳转（如登录页）。 */
    public String url() {
        return query(BrowserPage::currentUrl);
    }

    /** 当前页面标题。 */
    public String title() {
        return query(BrowserPage::title);
    }

    /**
     * 轮询等待当前 URL 包含指定片段，超时返回 false。
     * 典型场景：扫码登录后等待页面从 passport.zhaopin.com 跳回 rd6.zhaopin.com。
     */
    public boolean waitForUrlContains(String fragment, long timeoutSeconds) {
        String part = require(fragment, "fragment");
        long deadline = System.currentTimeMillis() + Math.max(1, timeoutSeconds) * 1000L;
        return query(page -> {
            while (true) {
                String current = page.currentUrl();
                if (current != null && current.contains(part)) {
                    return true;
                }
                if (System.currentTimeMillis() >= deadline) {
                    return false;
                }
                page.sleep(Duration.ofMillis(500));
            }
        });
    }

    /**
     * 轮询等待元素出现并可见，超时返回 false。
     */
    public boolean waitForSelector(String selector, long timeoutSeconds) {
        String target = require(selector, "selector");
        long deadline = System.currentTimeMillis() + Math.max(1, timeoutSeconds) * 1000L;
        return query(page -> {
            while (true) {
                if (page.visible(target)) {
                    return true;
                }
                if (System.currentTimeMillis() >= deadline) {
                    return false;
                }
                page.sleep(Duration.ofMillis(300));
            }
        });
    }

    private <T> T query(Function<BrowserPage, T> reader) {
        return browserAutomation.withSession(accountId, profileKey, session -> reader.apply(session.page()));
    }

    /**
     * 遍历容器节点，按字段映射抽取每一行的值，结果存入 {@link #rows}。
     *
     * <p>字段选择器规则：</p>
     * <ul>
     *   <li>{@code ".name"}：行内子节点文本</li>
     *   <li>{@code "a.detail@href"}：行内子节点属性</li>
     *   <li>{@code "@data-id"}：当前行节点自身属性</li>
     *   <li>{@code ""} 或 {@code "."}：当前行节点自身文本</li>
     * </ul>
     * <p>行内找不到子节点时该字段返回空字符串，不会中断整批抽取。</p>
     */
    public BrowserFlow iterator(String containerSelector, Map<String, ?> fieldSelectors) {
        String container = require(containerSelector, "containerSelector");
        if (fieldSelectors == null || fieldSelectors.isEmpty()) {
            throw new IllegalArgumentException("字段映射不能为空，例如 [name: '.name', link: 'a@href']");
        }
        Map<String, String> fields = new LinkedHashMap<>();
        fieldSelectors.forEach((key, value) -> {
            String name = key == null ? "" : String.valueOf(key).trim();
            if (name.isEmpty()) {
                throw new IllegalArgumentException("字段名不能为空");
            }
            fields.put(name, value == null ? "" : String.valueOf(value));
        });

        List<Map<String, String>> extracted = browserAutomation.withSession(accountId, profileKey, session -> {
            BrowserPage page = session.page();
            List<Map<String, String>> result = new ArrayList<>();
            for (PageElement item : page.elements(container)) {
                Map<String, String> row = new LinkedHashMap<>();
                for (Map.Entry<String, String> field : fields.entrySet()) {
                    row.put(field.getKey(), readField(item, field.getValue()));
                }
                result.add(row);
            }
            return result;
        });

        rows.clear();
        rows.addAll(extracted);
        return this;
    }

    /** 对每一行执行动作；row 是可变 Map，脚本里直接 put/赋值即可补充字段。 */
    public BrowserFlow each(Closure<?> action) {
        if (action == null) {
            throw new IllegalArgumentException("each 动作不能为空");
        }
        for (Map<String, String> row : rows) {
            action.call(row);
        }
        return this;
    }

    /** Java 侧使用的等价入口。 */
    public BrowserFlow each(Consumer<Map<String, String>> action) {
        if (action == null) {
            throw new IllegalArgumentException("each 动作不能为空");
        }
        for (Map<String, String> row : rows) {
            action.accept(row);
        }
        return this;
    }

    /** 已抽取的行数据副本。 */
    public List<Map<String, String>> rows() {
        List<Map<String, String>> copy = new ArrayList<>();
        for (Map<String, String> row : rows) {
            copy.add(new LinkedHashMap<>(row));
        }
        return copy;
    }

    /**
     * 结束流程并返回结果。不会关闭浏览器：浏览器由节点按 Profile 跨调用复用，
     * 只有异常、切换账号或节点显式调用 {@link #close()} 时才退出。
     */
    public Map<String, Object> end() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("code", "200");
        result.put("msg", "success");
        result.put("count", rows.size());
        result.put("rows", rows());
        return result;
    }

    /** 脚本主动登出/切换账号时使用：只关闭当前 Profile 的浏览器并返回结果。 */
    public Map<String, Object> close() {
        if (sessionManager != null) {
            sessionManager.closeBrowser(profileKey);
        }
        return end();
    }

    private BrowserFlow step(Consumer<BrowserPage> action) {
        browserAutomation.withSession(accountId, profileKey, session -> {
            action.accept(session.page());
            return null;
        });
        return this;
    }

    private static String readField(PageElement item, String expression) {
        String expr = expression == null ? "" : expression.trim();
        String attribute = null;
        int at = expr.indexOf('@');
        if (at >= 0) {
            attribute = expr.substring(at + 1).trim();
            expr = expr.substring(0, at).trim();
        }
        PageElement target = item;
        if (!expr.isEmpty() && !".".equals(expr)) {
            List<PageElement> children = item.findAll(expr);
            if (children.isEmpty()) {
                return "";
            }
            target = children.get(0);
        }
        String value = attribute == null ? target.text() : target.attribute(attribute);
        return value == null ? "" : value.trim();
    }

    private static String require(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " 不能为空");
        }
        return value.trim();
    }
}
