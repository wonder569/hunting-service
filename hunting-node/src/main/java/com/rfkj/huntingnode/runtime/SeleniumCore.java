package com.rfkj.huntingnode.runtime;

import com.rfkj.huntingnode.utils.DriverExtractor;
import com.rfkj.huntingnode.utils.ProfilePathRules;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.openqa.selenium.*;
import org.openqa.selenium.bidi.HasBiDi;
import org.openqa.selenium.bidi.browser.DownloadBehavior;
import org.openqa.selenium.bidi.browser.SetDownloadBehaviorParameters;
import org.openqa.selenium.bidi.module.Script;
import org.openqa.selenium.chrome.ChromeDriverService;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.interactions.Actions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

@Data
@Slf4j
@Component
public class SeleniumCore {

    @Value("${browser.default-browser:}")
    private String browserExePath;
    private ChromeDriverService service;
    private static final Random RANDOM = new Random();



    @PostConstruct
    void init() {
        try {
            File driverFile = DriverExtractor.extract("lib/chromedriver.exe", "chromedriver.exe");

            service = new ChromeDriverService.Builder()
                    .usingDriverExecutable(driverFile)
                    .usingAnyFreePort()
                    .build();
            service.start();

        } catch (IOException e) {
            throw new UncheckedIOException("chromedriver 初始化失败", e); // 不要抛受检异常
        }
    }

    public ChromeDriverService getDriverService() {
        return service;
    }

    public ChromeOptions getDefaultOptions(String account,String channel) {
        String userProfile = ProfilePathRules.profileKey(account,channel);
        Path huntingDir = Paths.get(System.getProperty("user.home"), ".hunting");
        Path downloadDir = Paths.get(System.getProperty("user.home"), ".hunting-downloads");
        try {
            Files.createDirectories(huntingDir); // 不存在则创建，已存在不报错
            Files.createDirectories(downloadDir); // 不存在则创建，已存在不报错
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        System.out.println(huntingDir);
        ChromeOptions options = new ChromeOptions();
        options.setBinary(browserExePath);
        options.addArguments(
                "--disable-blink-features=AutomationControlled",
                "--lang=zh-CN",
                "--no-sandbox",
                "--disable-dev-shm-usage",
                "--window-size=1440,1200",
                "--no-first-run",
                "--no-default-browser-check",
                "--user-data-dir=" + huntingDir.toString(),
                "--profile-directory=" + userProfile);
        options.setExperimentalOption("prefs", java.util.Map.of(
                "download.default_directory", downloadDir.toAbsolutePath().toString(),
                "download.prompt_for_download", false));
        // 开启 WebDriver BiDi（WebSocket 协议），用于注入反自动化 preload 脚本。
        options.setCapability("webSocketUrl", true);
        return options;
    }


    public static boolean isDriverAlive(WebDriver driver) {
        try {
            driver.getWindowHandles(); // 会话失效会抛 NoSuchSessionException / UnreachableBrowserException
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }


    @PreDestroy
    void destroy() {
        if (service != null) {
            service.stop();
        }
    }


    /**
     * 复用已存在的 Profile 目录时，chromeOptions.prefs 可能不会覆盖旧的 Preferences，
     * 这里再通过 BiDi 强制设置下载目录，保证下载到指定目录。
     */
    public static void applyDownloadDir(WebDriver driver, Path downloadDir) {
        if (!(driver instanceof HasBiDi)) {
            return;
        }
        try {
            new org.openqa.selenium.bidi.module.Browser(driver)
                    .setDownloadBehavior(new SetDownloadBehaviorParameters(DownloadBehavior.allowed(downloadDir)));
        } catch (RuntimeException e) {
            log.warn("通过 BiDi 设置下载目录失败，回退使用 prefs: {}", e.getMessage());
        }
    }

    /**
     * 通过 BiDi 的 script.addPreloadScript 在任意页面脚本执行前注入反自动化补丁，
     * 覆盖 navigator.webdriver、语言、plugins、permissions、WebGL 等常见指纹。
     * 注入失败不影响正常驱动。
     */
    public static void applyBiDiStealth(WebDriver driver) {
        if (!(driver instanceof HasBiDi)) {
            log.warn("当前 WebDriver 不支持 BiDi，跳过反自动化脚本注入");
            return;
        }
        new Script(driver).addPreloadScript(STEALTH_PRELOAD_SCRIPT);
    }




    /**
     * 拟人化输入：逐字符输入 + 随机间隔
     * @param clearFirst 是否先清空输入框
     */
    public static void type(WebDriver driver, WebElement element, String text, boolean clearFirst) {
        // 1. 滚动到视口 + 点击聚焦
        scrollIntoView(driver, element);
        humanClick(driver, element);

        // 2. 可选清空（用键盘全选删除比 clear() 更像人）
        if (clearFirst) {
            element.sendKeys(Keys.chord(Keys.CONTROL, "a"));
            sleep(50, 150);
            element.sendKeys(Keys.DELETE);
            sleep(100, 200);
        }

        // 3. 逐字符输入
        Actions actions = new Actions(driver);
        for (char c : text.toCharArray()) {
            // 字符间随机延迟：普通字符 50~200ms，空格/标点稍慢
            int delay = isSlowChar(c)
                    ? ThreadLocalRandom.current().nextInt(150, 400)
                    : ThreadLocalRandom.current().nextInt(50, 200);

            actions.sendKeys(String.valueOf(c))
                    .pause(Duration.ofMillis(delay));
        }
        actions.perform();

        // 4. 输入后随机停顿（模拟人检查输入）
        sleep(200, 600);
    }

    /** 简化重载：默认清空 */
    public static void type(WebDriver driver, WebElement element, String text) {
        type(driver, element, text, true);
    }

    private static boolean isSlowChar(char c) {
        // 空格、标点、大写字母（需要 Shift）稍慢
        return c == ' ' || ".,;:!?@#-_".indexOf(c) >= 0 || Character.isUpperCase(c);
    }

    private static void scrollIntoView(WebDriver driver, WebElement element) {
        ((JavascriptExecutor) driver)
                .executeScript("arguments[0].scrollIntoView({block:'center'});", element);
    }

    private static void sleep(int minMs, int maxMs) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextInt(minMs, maxMs + 1));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static void typeWithMistakes(WebDriver driver, WebElement element, String text) {
        scrollIntoView(driver, element);
        humanClick(driver, element);

        Actions actions = new Actions(driver);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);

            // 3% 概率打错一个字符（打相邻键）
            if (ThreadLocalRandom.current().nextInt(100) < 3 && c != ' ') {
                char wrong = (char) (c + ThreadLocalRandom.current().nextInt(-2, 3));
                actions.sendKeys(String.valueOf(wrong))
                        .pause(Duration.ofMillis(ThreadLocalRandom.current().nextInt(100, 250)))
                        .sendKeys(Keys.BACK_SPACE)
                        .pause(Duration.ofMillis(ThreadLocalRandom.current().nextInt(80, 180)));
            }

            actions.sendKeys(String.valueOf(c))
                    .pause(Duration.ofMillis(ThreadLocalRandom.current().nextInt(50, 200)));
        }
        actions.perform();
    }

    /**
     * 在元素可见区域内随机位置点击
     */
    public static void humanClick(WebDriver driver, WebElement element) {
        // 1. 确保元素可见
        if (!element.isDisplayed()) {
            throw new IllegalStateException("Element not displayed");
        }

        // 2. 获取元素尺寸
        Dimension size = element.getSize();
        int w = size.getWidth();
        int h = size.getHeight();

        // 3. 元素内随机偏移（留 15% 边距，避开边框/圆角）
        int offsetX = ThreadLocalRandom.current().nextInt(
                (int) (w * 0.15), Math.max((int) (w * 0.85), (int) (w * 0.15) + 1));
        int offsetY = ThreadLocalRandom.current().nextInt(
                (int) (h * 0.15), Math.max((int) (h * 0.85), (int) (h * 0.15) + 1));

        // 4. 移动 + 随机停顿 + 点击
        Actions actions = new Actions(driver);
        actions.moveToElement(element, offsetX, offsetY)  // Selenium 4: 以元素左上角为原点
                .pause(randomDelay(100, 400))              // 动作前随机停顿 (ms)
                .click()
                .pause(randomDelay(200, 600))              // 动作后随机停顿 (ms)
                .perform();
    }

    private static java.time.Duration randomDelay(int minMs, int maxMs) {
        return java.time.Duration.ofMillis(
                ThreadLocalRandom.current().nextInt(minMs, maxMs + 1));
    }

    public static String require(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " 不能为空");
        }
        return value.trim();
    }

    /** BiDi preload script（functionDeclaration），在页面任何脚本之前运行。 */
    private static final String STEALTH_PRELOAD_SCRIPT = """
            () => {
              const define = (target, prop, getter) => {
                try { Object.defineProperty(target, prop, { get: getter, configurable: true }); } catch (e) {}
              };
              define(Navigator.prototype, 'webdriver', () => false);
              if (!navigator.languages || navigator.languages.length === 0) {
                define(Navigator.prototype, 'languages', () => ['zh-CN', 'zh', 'en']);
                define(Navigator.prototype, 'language', () => 'zh-CN');
              }
              if (!window.chrome) {
                window.chrome = { app: { isInstalled: false }, runtime: {}, csi: () => {}, loadTimes: () => {} };
              }
              if (navigator.plugins && navigator.plugins.length === 0) {
                const plugins = [
                  { name: 'PDF Viewer', filename: 'internal-pdf-viewer', description: 'Portable Document Format' },
                  { name: 'Chrome PDF Viewer', filename: 'internal-pdf-viewer', description: 'Portable Document Format' },
                  { name: 'Chromium PDF Viewer', filename: 'internal-pdf-viewer', description: 'Portable Document Format' }
                ];
                define(Navigator.prototype, 'plugins', () => plugins);
              }
              if (navigator.permissions && navigator.permissions.query) {
                const originalQuery = navigator.permissions.query.bind(navigator.permissions);
                navigator.permissions.query = (parameters) => {
                  if (parameters && parameters.name === 'notifications') {
                    return Promise.resolve({ state: Notification.permission, onchange: null });
                  }
                  return originalQuery(parameters);
                };
              }
              const patchWebGL = (Ctor) => {
                if (!Ctor || !Ctor.prototype || !Ctor.prototype.getParameter) return;
                const original = Ctor.prototype.getParameter;
                Ctor.prototype.getParameter = function (parameter) {
                  if (parameter === 37445) return 'Google Inc. (Intel)';
                  if (parameter === 37446) return 'ANGLE (Intel, Intel(R) UHD Graphics 630 Direct3D11 vs_5_0 ps_5_0, D3D11)';
                  return original.call(this, parameter);
                };
              };
              patchWebGL(window.WebGLRenderingContext);
              patchWebGL(window.WebGL2RenderingContext);
            }
            """;

}
