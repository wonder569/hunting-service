package com.rfkj.huntingnode.browser;

import java.util.List;

/**
 * 页面元素包装。页面跳转或 DOM 重建后元素句柄可能失效，应重新通过 BrowserPage 查找。
 */
public interface PageElement {

    boolean visible();

    String text();

    String attribute(String name);

    void click();

    void type(String text);

    PageElement find(String selector);

    List<PageElement> findAll(String selector);
}
