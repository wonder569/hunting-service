package com.rfkj.huntingnode.browser;

import com.rfkj.huntingnode.runtime.SeleniumCore;
import groovy.lang.Closure;
import jakarta.annotation.PreDestroy;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.bidi.HasBiDi;
import org.openqa.selenium.bidi.browser.DownloadBehavior;
import org.openqa.selenium.bidi.browser.SetDownloadBehaviorParameters;
import org.openqa.selenium.bidi.module.Script;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.nio.file.Paths;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * 节点上浏览器会话的统一入口。
 *
 * <p>多实例模型：
 * <ul>
 *   <li>每个 Profile 目录对应一个独立的 {@link WebDriver}（独立 Chrome 进程），
 *       不同 Profile 可以并行使用；</li>
 *   <li>同一个 Profile 同一时刻只允许一个动作执行（独占锁），动作结束浏览器保留，
 *       后续同一账号的连续调用直接复用；</li>
 *   <li>账号与 Profile 固定绑定：同一账号不能切换 Profile，不同账号不能共用 Profile；</li>
 *   <li>节点同时打开的浏览器数量受 {@code browser.max-instances} 限制，超出时回收最久未使用的
 *       空闲会话；空闲超过 {@code browser.idle-timeout-seconds} 的会话也会被关闭。</li>
 * </ul>
 * 动作抛异常时丢弃当前会话（下次调用用同一 Profile 重新启动），不影响其他账号的会话。
 */
@Component
public class BrowserSessionManager {

    private static final Logger log = LoggerFactory.getLogger(BrowserSessionManager.class);

    private final BrowserProfilePathResolver profilePathResolver;
    private final int maxInstances;
    private final long idleTimeoutNanos;
    private final Function<String, WebDriver> launcher;

    /** key = Profile 目录绝对路径。 */
    private final ConcurrentHashMap<String, SessionHolder> sessions = new ConcurrentHashMap<>();
    /** accountId -> Profile 目录绝对路径，保证账号与 Profile 固定绑定。 */
    private final ConcurrentHashMap<Integer, String> accountProfiles = new ConcurrentHashMap<>();
    private final Object evictionLock = new Object();

    @Autowired
    public BrowserSessionManager(BrowserProfilePathResolver profilePathResolver,
                                 SeleniumCore seleniumCore,
                                 @Value("${browser.max-instances:3}") int maxInstances,
                                 @Value("${browser.idle-timeout-seconds:600}") long idleTimeoutSeconds,
                                 @Value("${browser.default-browser:}") String browserBinary,
                                 @Value("${browser.headless:false}") boolean headless,
                                 @Value("${browser.bidi-enabled:true}") boolean bidiEnabled,
                                 @Value("${browser.download-dir:${user.home}/.hunting-downloads}") String downloadDir) {
        this(profilePathResolver, maxInstances, idleTimeoutSeconds,
                path -> launchBrowser(seleniumCore, path, browserBinary, headless, bidiEnabled, downloadDir));
    }

    BrowserSessionManager(BrowserProfilePathResolver profilePathResolver,
                          int maxInstances,
                          long idleTimeoutSeconds,
                          Function<String, WebDriver> launcher) {
        this.profilePathResolver = profilePathResolver;
        this.maxInstances = Math.max(1, maxInstances);
        this.idleTimeoutNanos = TimeUnit.SECONDS.toNanos(Math.max(0, idleTimeoutSeconds));
        this.launcher = launcher == null ? path -> launchBrowser(null, path, "", false, true,
                Paths.get(System.getProperty("user.home"), ".hunting-downloads").toString()) : launcher;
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
        if (accountId == null) {
            throw new IllegalArgumentException("accountId 不能为空");
        }
        if (action == null) {
            throw new IllegalArgumentException("浏览器动作不能为空");
        }
        String key = profileDirectory.toString();
        bindAccount(accountId, key);
        SessionHolder holder = sessions.computeIfAbsent(key, ignored -> new SessionHolder(key, profileDirectory));

        holder.lock.lock();
        try {
            if (holder.accountId == null) {
                holder.accountId = accountId;
            } else if (!holder.accountId.equals(accountId)) {
                throw new IllegalStateException("Profile 已被其他账号占用：" + key);
            }
            if (holder.driver != null && !isAlive(holder.driver)) {
                log.warn("浏览器会话已失效，重新启动 accountId={}, profile={}", accountId, profileDirectory);
                discardLocked(holder);
            }
            if (holder.driver == null) {
                ensureCapacity(key);
                holder.driver = launcher.apply(key);
                log.info("启动浏览器会话 accountId={}, profile={}, active={}", accountId, profileDirectory, activeCount());
            }
            holder.lastAccessNanos = System.nanoTime();
            try {
                T result = action.apply(holder.driver);
                holder.lastAccessNanos = System.nanoTime();
                return result;
            } catch (RuntimeException | Error e) {
                // 动作失败后只丢弃当前会话，下个调用会用同一 Profile 重新启动，不影响其他账号。
                discardLocked(holder);
                throw e;
            }
        } finally {
            holder.lock.unlock();
        }
    }

    private void bindAccount(Integer accountId, String key) {
        String bound = accountProfiles.putIfAbsent(accountId, key);
        if (bound != null && !bound.equals(key)) {
            throw new IllegalStateException("同一账号只能使用固定的 Profile，禁止切换：accountId=" + accountId);
        }
    }

    private int activeCount() {
        int count = 0;
        for (SessionHolder holder : sessions.values()) {
            if (holder.driver != null) {
                count++;
            }
        }
        return count;
    }

    /** 调用方已持有当前会话 holder 的锁（此时它还没有 driver），在容量不足时回收最久未使用的空闲会话。 */
    private void ensureCapacity(String currentKey) {
        synchronized (evictionLock) {
            evictIdleLocked();
            while (activeCount() >= maxInstances) {
                if (!evictLeastRecentlyUsedLocked(currentKey)) {
                    throw new IllegalStateException("节点浏览器实例已达上限 " + maxInstances + "，且没有可回收的空闲会话");
                }
            }
        }
    }

    private boolean evictLeastRecentlyUsedLocked(String currentKey) {
        List<SessionHolder> candidates = sessions.values().stream()
                .filter(holder -> !holder.key.equals(currentKey) && holder.driver != null)
                .sorted(Comparator.comparingLong(holder -> holder.lastAccessNanos))
                .toList();
        for (SessionHolder holder : candidates) {
            if (holder.lock.tryLock()) {
                try {
                    if (holder.driver != null) {
                        log.info("回收最久未使用的浏览器会话 profile={}", holder.profileDirectory);
                        discardLocked(holder);
                        return true;
                    }
                } finally {
                    holder.lock.unlock();
                }
            }
        }
        return false;
    }

    private void evictIdleLocked() {
        if (idleTimeoutNanos <= 0) {
            return;
        }
        for (SessionHolder holder : sessions.values()) {
            if (holder.driver == null) {
                continue;
            }
            long now = System.nanoTime();
            if (now - holder.lastAccessNanos < idleTimeoutNanos) {
                continue;
            }
            if (holder.lock.tryLock()) {
                try {
                    if (holder.driver != null && System.nanoTime() - holder.lastAccessNanos >= idleTimeoutNanos) {
                        log.info("关闭空闲浏览器会话 profile={}", holder.profileDirectory);
                        discardLocked(holder);
                    }
                } finally {
                    holder.lock.unlock();
                }
            }
        }
    }

    /** 供工具脚本在登出/切换前主动关闭当前 Profile 的浏览器。 */
    public void closeBrowser(String profileKeyOrPath) {
        Path profileDirectory = profilePathResolver.resolve(profileKeyOrPath);
        SessionHolder holder = sessions.get(profileDirectory.toString());
        if (holder == null) {
            return;
        }
        holder.lock.lock();
        try {
            discardLocked(holder);
        } finally {
            holder.lock.unlock();
        }
    }

    /** 关闭节点上的全部浏览器会话。 */
    public void closeAllBrowsers() {
        for (SessionHolder holder : sessions.values()) {
            holder.lock.lock();
            try {
                discardLocked(holder);
            } finally {
                holder.lock.unlock();
            }
        }
    }

    /** 兼容旧脚本：关闭节点上的全部浏览器会话。 */
    public void closeCurrentBrowser() {
        closeAllBrowsers();
    }

    @PreDestroy
    public void destroy() {
        closeAllBrowsers();
    }

    private boolean isAlive(WebDriver driver) {
        try {
            driver.getWindowHandles(); // 会话失效会抛 NoSuchSessionException / UnreachableBrowserException
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void discardLocked(SessionHolder holder) {
        WebDriver current = holder.driver;
        holder.driver = null;
        if (current == null) {
            return;
        }
        try {
            current.quit();
        } catch (RuntimeException e) {
            log.warn("关闭浏览器会话失败 profile={}", holder.profileDirectory, e);
        }
    }

    private static WebDriver launchBrowser(SeleniumCore seleniumCore,
                                           String profilePath,
                                           String binary,
                                           boolean headless,
                                           boolean bidiEnabled,
                                           String downloadDirPath) {
        try {
            Files.createDirectories(Path.of(profilePath));
        } catch (IOException e) {
            throw new IllegalStateException("创建浏览器 Profile 目录失败: " + profilePath, e);
        }
        ChromeOptions options = new ChromeOptions();
        if (StringUtils.hasText(binary)) {
            options.setBinary(binary);
        }
        // 开启 WebDriver BiDi（WebSocket 协议），用于注入反自动化 preload 脚本。
        options.setCapability("webSocketUrl", bidiEnabled);
        if (headless) {
            options.addArguments("--headless=new");
        }
        options.setExperimentalOption("excludeSwitches", List.of("enable-automation"));
        options.setExperimentalOption("useAutomationExtension", false);
        Path downloadDir = Paths.get(downloadDirPath).toAbsolutePath().normalize();
        try {
            Files.createDirectories(downloadDir);
        } catch (IOException e) {
            throw new IllegalStateException("创建下载目录失败: " + downloadDir, e);
        }
        Map<String, Object> prefs = new HashMap<>();
        prefs.put("intl.accept_languages", "zh-CN,zh,en");
        prefs.put("download.default_directory", downloadDir.toString());
        prefs.put("download.prompt_for_download", false);
        prefs.put("download.directory_upgrade", true);
        options.setExperimentalOption("prefs", prefs);
        options.addArguments(
                "--disable-blink-features=AutomationControlled",
                "--lang=zh-CN",
                "--no-sandbox",
                "--disable-dev-shm-usage",
                "--window-size=1440,1200",
                "--no-first-run",
                "--no-default-browser-check",
                "--user-data-dir=" + profilePath);
        // 使用节点本地解压/配置好的 ChromeDriverService，避免 Selenium Manager 联网下载驱动。
        WebDriver driver = seleniumCore != null && seleniumCore.getDriverService() != null
                ? new ChromeDriver(seleniumCore.getDriverService(), options)
                : new ChromeDriver(options);
        applyBiDiStealth(driver);
        applyDownloadDir(driver, downloadDir);
        return driver;
    }

    /**
     * 复用已存在的 Profile 目录时，chromeOptions.prefs 可能不会覆盖旧的 Preferences，
     * 这里再通过 BiDi 强制设置下载目录，保证下载到指定目录。
     */
    private static void applyDownloadDir(WebDriver driver, Path downloadDir) {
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
    private static void applyBiDiStealth(WebDriver driver) {
        if (!(driver instanceof HasBiDi hasBiDi)) {
            log.warn("当前 WebDriver 不支持 BiDi，跳过反自动化脚本注入");
            return;
        }
        try {
            hasBiDi.getBiDi();
            new Script(driver).addPreloadScript(STEALTH_PRELOAD_SCRIPT);
            log.info("已通过 BiDi preload script 注入反自动化脚本");
        } catch (RuntimeException e) {
            log.warn("BiDi 反自动化脚本注入失败，继续使用普通会话: {}", e.getMessage());
        }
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

    private static final class SessionHolder {
        final String key;
        final Path profileDirectory;
        final ReentrantLock lock = new ReentrantLock();
        volatile WebDriver driver;
        volatile Integer accountId;
        volatile long lastAccessNanos = System.nanoTime();

        SessionHolder(String key, Path profileDirectory) {
            this.key = key;
            this.profileDirectory = profileDirectory;
        }
    }
}
