package com.rfkj.huntingnode.browser;

import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

/**
 * 面向 Groovy 工具脚本的页面操作与状态查询。
 */
public interface BrowserPage {

    void open(String url);

    void click(String selector);

    void type(String selector, String text);

    /** 向元素追加文本（不清空原内容），供逐字符拟人输入使用。 */
    void appendText(String selector, String text);

    void clear(String selector);

    void press(String selector, String key);

    boolean exists(String selector);

    boolean visible(String selector);

    int count(String selector);

    String text(String selector);

    List<String> texts(String selector);

    String attribute(String selector, String name);

    PageElement element(String selector);

    List<PageElement> elements(String selector);

    /**
     * 等待任意布尔条件成立，例如 {@code page.waitUntil({ page.exists("#result") }, ...)}。
     * 轮询过程中会检查作业取消标记。
     */
    <T> T waitUntil(Supplier<T> condition, Duration timeout, Duration interval);

    Object js(String script, Object... args);

    String title();

    String currentUrl();

    /** 带取消检查的等待，避免脚本直接 Thread.sleep 无法响应取消。 */
    void sleep(Duration duration);
}
