package com.rfkj.huntingnode.browser;

import groovy.lang.Closure;
import jakarta.annotation.PreDestroy;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Function;

/**
 * 节点上唯一的浏览器会话入口。
 *
 * <p>约束：
 * <ul>
 *   <li>一个节点同一时间只允许一个浏览器实例、一个账号、一个任务使用浏览器；</li>
 *   <li>Profile 目录固定为 {@code ${browser.profile-root}/${accountNumber}_${channelKey}}，
 *       由服务端按统一规则生成的 Profile 标识解析，不再是任意路径；</li>
 *   <li>同一账号的连续工具调用复用同一个浏览器；切换到其他 Profile 时先关闭旧浏览器，
 *       再用新 Profile 启动。</li>
 * </ul>
 * 任务级的独占由服务端节点租约保证，本类在节点侧再做一次单实例保护。
 */
@Component
public class BrowserSessionManager {

    private static final Logger log = LoggerFactory.getLogger(BrowserSessionManager.class);

    private final BrowserProfilePathResolver profilePathResolver;
    private final Object browserLock = new Object();

    private WebDriver driver;
    private Integer currentAccountId;
    private Path currentProfileDirectory;

    public BrowserSessionManager(BrowserProfilePathResolver profilePathResolver) {
        this.profilePathResolver = profilePathResolver;
    }

    /**
     * 在指定账号的浏览器会话内执行动作。Groovy 工具中的用法：
     * {@code browser.withSession { page -> ... }}；旧脚本仍可使用
     * {@code sessionManager.withAccount(accountId, profileKey) { driver -> ... }}。
     */
    public Object withAccount(Integer accountId, String profileKeyOrPath, Closure<?> action) {
        if (action == null) {
            throw new IllegalArgumentException("浏览器动作不能为空");
        }
        return withAccount(accountId, profileKeyOrPath, (Function<WebDriver, Object>) driver -> action.call(driver));
    }

    <T> T withAccount(Integer accountId, String profileKeyOrPath, Function<WebDriver, T> action) {
        if (accountId == null) {
            throw new IllegalArgumentException("accountId 不能为空");
        }
        if (action == null) {
            throw new IllegalArgumentException("浏览器动作不能为空");
        }
        Path profileDirectory = profilePathResolver.resolve(profileKeyOrPath);
        return withResolvedProfile(accountId, profileDirectory, action);
    }

    /** 按账号 + 渠道 URL 直接解析并进入会话。 */
    public Object withAccount(Integer accountId,
                              String accountNumber,
                              String channelUrl,
                              Closure<?> action) {
        if (action == null) {
            throw new IllegalArgumentException("浏览器动作不能为空");
        }
        Path profileDirectory = profilePathResolver.resolveByAccountAndChannel(accountNumber, channelUrl);
        return withResolvedProfile(accountId, profileDirectory, driver -> action.call(driver));
    }

    <T> T withAccount(Integer accountId,
                      String accountNumber,
                      String channelUrl,
                      Function<WebDriver, T> action) {
        if (accountId == null) {
            throw new IllegalArgumentException("accountId 不能为空");
        }
        if (action == null) {
            throw new IllegalArgumentException("浏览器动作不能为空");
        }
        Path profileDirectory = profilePathResolver.resolveByAccountAndChannel(accountNumber, channelUrl);
        return withResolvedProfile(accountId, profileDirectory, action);
    }

    private <T> T withResolvedProfile(Integer accountId, Path profileDirectory, Function<WebDriver, T> action) {
        synchronized (browserLock) {
            if (driver != null && (!accountId.equals(currentAccountId)
                    || !profileDirectory.equals(currentProfileDirectory))) {
                closeBrowser();
            }
            if (driver == null) {
                try {
                    Files.createDirectories(profileDirectory);
                } catch (IOException e) {
                    throw new IllegalStateException("创建浏览器 Profile 目录失败", e);
                }
                driver = launchBrowser(profileDirectory.toString());
                currentAccountId = accountId;
                currentProfileDirectory = profileDirectory;
                log.info("启动浏览器会话 accountId={}, profile={}", accountId, profileDirectory);
            }
            try {
                return action.apply(driver);
            } catch (RuntimeException | Error e) {
                // 动作失败后丢弃当前会话，下个调用会用同一 Profile 重新启动，避免脏页面影响后续操作。
                closeBrowser();
                throw e;
            }
        }
    }

    /** 供工具脚本在登出/切换前主动关闭浏览器。 */
    public void closeCurrentBrowser() {
        synchronized (browserLock) {
            closeBrowser();
        }
    }

    @PreDestroy
    public void destroy() {
        closeCurrentBrowser();
    }

    private WebDriver launchBrowser(String profilePath) {
        ChromeOptions options = new ChromeOptions();
        String binary = System.getProperty("hunting.browser.binary");
        if (StringUtils.hasText(binary)) {
            options.setBinary(binary);
        }
        options.setCapability("webSocketUrl",
                Boolean.parseBoolean(System.getProperty("hunting.selenium.bidi", "true")));
        if (Boolean.parseBoolean(System.getProperty("hunting.browser.headless", "false"))) {
            options.addArguments("--headless=new");
        }
        options.addArguments(
                "--no-sandbox",
                "--disable-dev-shm-usage",
                "--window-size=1440,1200",
                "--no-first-run",
                "--no-default-browser-check",
                "--user-data-dir=" + profilePath);
        return new ChromeDriver(options);
    }

    private void closeBrowser() {
        if (driver == null) {
            return;
        }
        try {
            driver.quit();
        } catch (RuntimeException e) {
            log.warn("关闭浏览器会话失败 accountId={}", currentAccountId, e);
        } finally {
            driver = null;
            currentAccountId = null;
            currentProfileDirectory = null;
        }
    }
}
