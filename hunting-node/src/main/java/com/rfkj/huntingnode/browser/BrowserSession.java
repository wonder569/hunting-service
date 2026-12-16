package com.rfkj.huntingnode.browser;

import org.openqa.selenium.WebDriver;

/**
 * 一次工具调用内的浏览器会话。
 */
public interface BrowserSession {

    BrowserPage page();

    /**
     * 过渡期逃生口：复杂脚本仍可直接使用 Selenium，但 driver 由平台创建和关闭，
     * 且只能在当前 withSession 回调内使用。
     */
    WebDriver rawDriver();
}
