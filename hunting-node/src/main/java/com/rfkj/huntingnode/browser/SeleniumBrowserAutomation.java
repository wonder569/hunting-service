package com.rfkj.huntingnode.browser;

import com.rfkj.huntingnode.jobs.NodeJobManager;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.Keys;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Selenium 版浏览器门面实现。Selenium 只出现在这个适配器内部，Groovy 脚本只依赖
 * BrowserAutomation / BrowserPage / PageElement。
 */
@Component
public class SeleniumBrowserAutomation implements BrowserAutomation {

    private final BrowserSessionManager sessionManager;
    private final NodeJobManager jobManager;
    private final Duration defaultTimeout;
    private final Duration defaultInterval;

    public SeleniumBrowserAutomation(
            BrowserSessionManager sessionManager,
            NodeJobManager jobManager,
            @Value("${browser.page-timeout-seconds:10}") long timeoutSeconds,
            @Value("${browser.page-poll-interval-ms:200}") long pollIntervalMs) {
        this.sessionManager = sessionManager;
        this.jobManager = jobManager;
        this.defaultTimeout = Duration.ofSeconds(Math.max(1, timeoutSeconds));
        this.defaultInterval = Duration.ofMillis(Math.max(10, pollIntervalMs));
    }

    @Override
    public <T> T withSession(Function<BrowserSession, T> action) {
        BrowserInvocationContext.Context context = BrowserInvocationContext.current();
        if (context == null || context.accountId() == null
                || context.profileKey() == null || context.profileKey().isBlank()) {
            throw new IllegalStateException("浏览器上下文缺失：请通过账号入口调用工具，或显式传入 accountId/profileKey");
        }
        return withSession(context.accountId(), context.profileKey(), action);
    }

    @Override
    public <T> T withSession(Integer accountId, String profileKey, Function<BrowserSession, T> action) {
        if (action == null) {
            throw new IllegalArgumentException("浏览器动作不能为空");
        }
        return sessionManager.withAccount(accountId, profileKey, driver -> {
            SeleniumSession session = new SeleniumSession(driver, jobManager, defaultTimeout, defaultInterval);
            return action.apply(session);
        });
    }

    private static final class SeleniumSession implements BrowserSession {

        private final WebDriver driver;
        private final SeleniumPage page;

        private SeleniumSession(WebDriver driver,
                                NodeJobManager jobManager,
                                Duration timeout,
                                Duration interval) {
            this.driver = driver;
            this.page = new SeleniumPage(driver, jobManager, timeout, interval);
        }

        @Override
        public BrowserPage page() {
            return page;
        }

        @Override
        public WebDriver rawDriver() {
            return driver;
        }
    }

    private static final class SeleniumPage implements BrowserPage {

        private final WebDriver driver;
        private final NodeJobManager jobManager;
        private final Duration defaultTimeout;
        private final Duration defaultInterval;
        private final long ownerThreadId;

        private SeleniumPage(WebDriver driver,
                             NodeJobManager jobManager,
                             Duration defaultTimeout,
                             Duration defaultInterval) {
            this.driver = driver;
            this.jobManager = jobManager;
            this.defaultTimeout = defaultTimeout;
            this.defaultInterval = defaultInterval;
            this.ownerThreadId = Thread.currentThread().getId();
        }

        @Override
        public void open(String url) {
            ensureThread();
            driver.get(url);
        }

        @Override
        public void click(String selector) {
            ensureThread();
            WebElement element = requireElement(selector);
            try {
                element.click();
            } catch (StaleElementReferenceException e) {
                throw new IllegalStateException("页面元素已失效，请重新定位: " + selector, e);
            }
        }

        @Override
        public void type(String selector, String text) {
            ensureThread();
            WebElement element = requireElement(selector);
            try {
                element.clear();
                element.sendKeys(text == null ? "" : text);
            } catch (StaleElementReferenceException e) {
                throw new IllegalStateException("页面元素已失效，请重新定位: " + selector, e);
            }
        }

        @Override
        public void clear(String selector) {
            ensureThread();
            WebElement element = requireElement(selector);
            try {
                element.clear();
            } catch (StaleElementReferenceException e) {
                throw new IllegalStateException("页面元素已失效，请重新定位: " + selector, e);
            }
        }

        @Override
        public void press(String selector, String key) {
            ensureThread();
            WebElement element = requireElement(selector);
            try {
                element.sendKeys(keySequence(key));
            } catch (StaleElementReferenceException e) {
                throw new IllegalStateException("页面元素已失效，请重新定位: " + selector, e);
            }
        }

        @Override
        public boolean exists(String selector) {
            ensureThread();
            return !findElements(selector).isEmpty();
        }

        @Override
        public boolean visible(String selector) {
            ensureThread();
            for (WebElement element : findElements(selector)) {
                try {
                    if (element.isDisplayed()) {
                        return true;
                    }
                } catch (StaleElementReferenceException ignored) {
                    // DOM 刷新时继续看下一个元素
                }
            }
            return false;
        }

        @Override
        public int count(String selector) {
            ensureThread();
            return findElements(selector).size();
        }

        @Override
        public String text(String selector) {
            ensureThread();
            WebElement element = firstElement(selector);
            if (element == null) {
                return null;
            }
            return safeText(element);
        }

        @Override
        public List<String> texts(String selector) {
            ensureThread();
            List<String> result = new ArrayList<>();
            for (WebElement element : findElements(selector)) {
                result.add(safeText(element));
            }
            return result;
        }

        @Override
        public String attribute(String selector, String name) {
            ensureThread();
            WebElement element = firstElement(selector);
            if (element == null) {
                return null;
            }
            try {
                return element.getAttribute(name);
            } catch (StaleElementReferenceException e) {
                throw new IllegalStateException("页面元素已失效，请重新定位: " + selector, e);
            }
        }

        @Override
        public PageElement element(String selector) {
            ensureThread();
            return new SeleniumElement(requireElement(selector), selector);
        }

        @Override
        public List<PageElement> elements(String selector) {
            ensureThread();
            List<PageElement> result = new ArrayList<>();
            for (WebElement element : findElements(selector)) {
                result.add(new SeleniumElement(element, selector));
            }
            return result;
        }

        @Override
        public <T> T waitUntil(Supplier<T> condition, Duration timeout, Duration interval) {
            ensureThread();
            if (condition == null) {
                throw new IllegalArgumentException("等待条件不能为空");
            }
            Duration actualTimeout = timeout == null || timeout.isZero() || timeout.isNegative()
                    ? defaultTimeout : timeout;
            Duration actualInterval = interval == null || interval.isZero() || interval.isNegative()
                    ? defaultInterval : interval;
            long deadline = System.nanoTime() + actualTimeout.toNanos();
            while (true) {
                checkCancelled();
                T value = condition.get();
                if (value instanceof Boolean bool) {
                    if (bool) {
                        return value;
                    }
                } else if (value != null) {
                    return value;
                }
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    throw new IllegalStateException("等待页面条件超时：" + actualTimeout);
                }
                long sleepNanos = Math.min(actualInterval.toNanos(), remaining);
                sleepNanos(sleepNanos);
            }
        }

        @Override
        public Object js(String script, Object... args) {
            ensureThread();
            JavascriptExecutor executor = (JavascriptExecutor) driver;
            return executor.executeScript(script, args == null ? new Object[0] : args);
        }

        @Override
        public String title() {
            ensureThread();
            return driver.getTitle();
        }

        @Override
        public String currentUrl() {
            ensureThread();
            return driver.getCurrentUrl();
        }

        @Override
        public void sleep(Duration duration) {
            ensureThread();
            if (duration == null || duration.isZero() || duration.isNegative()) {
                return;
            }
            sleepNanos(duration.toNanos());
        }

        private void ensureThread() {
            if (Thread.currentThread().getId() != ownerThreadId) {
                throw new IllegalStateException("浏览器会话只能在单个作业线程内使用，禁止跨线程共享 BrowserPage");
            }
        }

        private void checkCancelled() {
            if (jobManager != null && jobManager.isCancelled()) {
                throw new IllegalStateException("作业已取消");
            }
        }

        private void sleepNanos(long nanos) {
            long millis = Math.max(1L, nanos / 1_000_000L);
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("浏览器等待被中断", e);
            }
            checkCancelled();
        }

        private List<WebElement> findElements(String selector) {
            return driver.findElements(By.cssSelector(selector));
        }

        private WebElement firstElement(String selector) {
            List<WebElement> elements = findElements(selector);
            if (elements.isEmpty()) {
                return null;
            }
            for (WebElement element : elements) {
                try {
                    if (element.isDisplayed()) {
                        return element;
                    }
                } catch (StaleElementReferenceException ignored) {
                    // 继续找下一个
                }
            }
            return elements.get(0);
        }

        private WebElement requireElement(String selector) {
            return waitUntil(() -> {
                for (WebElement element : findElements(selector)) {
                    try {
                        if (element.isDisplayed()) {
                            return element;
                        }
                    } catch (StaleElementReferenceException ignored) {
                        // DOM 刷新时继续查询
                    }
                }
                return null;
            }, defaultTimeout, defaultInterval);
        }

        private String safeText(WebElement element) {
            try {
                return element.getText();
            } catch (StaleElementReferenceException e) {
                throw new IllegalStateException("页面元素已失效，请重新定位", e);
            }
        }

        private CharSequence keySequence(String key) {
            if (key == null) {
                return "";
            }
            return switch (key.trim().toUpperCase(Locale.ROOT)) {
                case "ENTER", "RETURN" -> Keys.ENTER;
                case "TAB" -> Keys.TAB;
                case "ESC", "ESCAPE" -> Keys.ESCAPE;
                case "BACKSPACE", "BACK_SPACE" -> Keys.BACK_SPACE;
                case "DELETE" -> Keys.DELETE;
                case "SPACE" -> Keys.SPACE;
                case "UP", "ARROW_UP" -> Keys.ARROW_UP;
                case "DOWN", "ARROW_DOWN" -> Keys.ARROW_DOWN;
                case "LEFT", "ARROW_LEFT" -> Keys.ARROW_LEFT;
                case "RIGHT", "ARROW_RIGHT" -> Keys.ARROW_RIGHT;
                case "HOME" -> Keys.HOME;
                case "END" -> Keys.END;
                default -> key;
            };
        }
    }

    private static final class SeleniumElement implements PageElement {

        private final WebElement element;
        private final String selector;

        private SeleniumElement(WebElement element, String selector) {
            this.element = element;
            this.selector = selector;
        }

        @Override
        public boolean visible() {
            try {
                return element.isDisplayed();
            } catch (StaleElementReferenceException e) {
                return false;
            }
        }

        @Override
        public String text() {
            try {
                return element.getText();
            } catch (StaleElementReferenceException e) {
                throw stale();
            }
        }

        @Override
        public String attribute(String name) {
            try {
                return element.getAttribute(name);
            } catch (StaleElementReferenceException e) {
                throw stale();
            }
        }

        @Override
        public void click() {
            try {
                element.click();
            } catch (StaleElementReferenceException e) {
                throw stale();
            }
        }

        @Override
        public void type(String text) {
            try {
                element.clear();
                element.sendKeys(text == null ? "" : text);
            } catch (StaleElementReferenceException e) {
                throw stale();
            }
        }

        @Override
        public PageElement find(String selector) {
            List<WebElement> elements = findAllElements(selector);
            if (elements.isEmpty()) {
                throw new IllegalStateException("子元素不存在: " + selector);
            }
            return new SeleniumElement(elements.get(0), selector);
        }

        @Override
        public List<PageElement> findAll(String selector) {
            List<PageElement> result = new ArrayList<>();
            for (WebElement child : findAllElements(selector)) {
                result.add(new SeleniumElement(child, selector));
            }
            return result;
        }

        private List<WebElement> findAllElements(String selector) {
            try {
                return element.findElements(By.cssSelector(selector));
            } catch (StaleElementReferenceException e) {
                throw stale();
            }
        }

        private IllegalStateException stale() {
            return new IllegalStateException("页面元素已失效，请重新定位: " + selector);
        }
    }
}
