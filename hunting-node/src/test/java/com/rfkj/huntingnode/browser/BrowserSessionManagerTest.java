package com.rfkj.huntingnode.browser;

import com.rfkj.huntingnode.runtime.SeleniumCore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openqa.selenium.WebDriver;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BrowserSessionManagerTest {

    @TempDir
    Path tempDir;

    private final List<WebDriver> launched = new CopyOnWriteArrayList<>();

    private BrowserSessionManager newManager(int maxInstances, long idleTimeoutSeconds) {
        BrowserProfilePathResolver resolver = new BrowserProfilePathResolver(tempDir.resolve("profiles").toString());
        AtomicInteger seq = new AtomicInteger();
        return new BrowserSessionManager(resolver, maxInstances, idleTimeoutSeconds, key -> {
            WebDriver driver = mock(WebDriver.class);
            when(driver.getWindowHandles()).thenReturn(Set.of("window-" + seq.incrementAndGet()));
            launched.add(driver);
            return driver;
        });
    }

    private static Function<WebDriver, Object> run(Runnable action) {
        return driver -> {
            action.run();
            return null;
        };
    }

    @Test
    void differentAccountsGetIndependentBrowsersThatStayOpen() {
        BrowserSessionManager manager = newManager(3, 600);
        List<WebDriver> seen = new ArrayList<>();

        manager.withAccount(1, "acc1", "https://a.example.com", run(() -> seen.add(launched.get(0))));
        manager.withAccount(2, "acc2", "https://b.example.com", run(() -> seen.add(launched.get(1))));

        assertEquals(2, launched.size());
        assertFalse(seen.get(0) == seen.get(1));
        verify(launched.get(0), never()).quit();
        verify(launched.get(1), never()).quit();
    }

    @Test
    void sameAccountReusesBrowserAcrossCalls() {
        BrowserSessionManager manager = newManager(3, 600);
        List<WebDriver> seen = new ArrayList<>();

        manager.withAccount(1, "acc1", "https://a.example.com", run(() -> seen.add(launched.get(0))));
        manager.withAccount(1, "acc1", "https://a.example.com", run(() -> seen.add(launched.get(0))));

        assertEquals(1, launched.size());
        assertEquals(2, seen.size());
        assertTrue(seen.get(0) == seen.get(1));
    }

    @Test
    void rejectsSameAccountSwitchingProfile() {
        BrowserSessionManager manager = newManager(3, 600);
        manager.withAccount(1, "acc1", "https://a.example.com", run(() -> { }));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> manager.withAccount(1, "acc1", "https://b.example.com", run(() -> { })));
        assertTrue(error.getMessage().contains("固定"));
    }

    @Test
    void rejectsDifferentAccountUsingSameProfile() {
        BrowserSessionManager manager = newManager(3, 600);
        manager.withAccount(1, "acc1", "https://a.example.com", run(() -> { }));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> manager.withAccount(2, "acc1", "https://a.example.com", run(() -> { })));
        assertTrue(error.getMessage().contains("占用"));
    }

    @Test
    void evictsLeastRecentlyUsedWhenCapacityExceeded() {
        BrowserSessionManager manager = newManager(1, 600);
        manager.withAccount(1, "acc1", "https://a.example.com", run(() -> { }));
        assertEquals(1, launched.size());

        manager.withAccount(2, "acc2", "https://b.example.com", run(() -> { }));

        assertEquals(2, launched.size());
        verify(launched.get(0)).quit();
        verify(launched.get(1), never()).quit();
    }

    @Test
    void failureDiscardsOnlyAffectedSession() {
        BrowserSessionManager manager = newManager(3, 600);
        manager.withAccount(1, "acc1", "https://a.example.com", run(() -> { }));
        manager.withAccount(2, "acc2", "https://b.example.com", run(() -> { }));

        assertThrows(IllegalStateException.class, () -> manager.withAccount(1, "acc1", "https://a.example.com",
                run(() -> {
                    throw new IllegalStateException("boom");
                })));

        verify(launched.get(0)).quit();
        verify(launched.get(1), never()).quit();
    }

    @Test
    void closeBrowserOnlyClosesTargetProfile() {
        BrowserSessionManager manager = newManager(3, 600);
        manager.withAccount(1, "acc1", "https://a.example.com", run(() -> { }));
        manager.withAccount(2, "acc2", "https://b.example.com", run(() -> { }));

        manager.closeBrowser("acc1_a_example_com");

        verify(launched.get(0)).quit();
        verify(launched.get(1), never()).quit();
    }

    @Test
    void serializesActionsOnSameProfile() throws Exception {
        BrowserSessionManager manager = newManager(3, 600);
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicBoolean secondEntered = new AtomicBoolean(false);

        Thread first = new Thread(() -> manager.withAccount(1, "acc1", "https://a.example.com",
                run(() -> {
                    firstEntered.countDown();
                    await(releaseFirst);
                })));
        first.start();
        assertTrue(firstEntered.await(2, TimeUnit.SECONDS));

        Thread second = new Thread(() -> manager.withAccount(1, "acc1", "https://a.example.com",
                run(() -> secondEntered.set(true))));
        second.start();
        Thread.sleep(150);
        assertFalse(secondEntered.get(), "同一 Profile 的动作必须串行");

        releaseFirst.countDown();
        second.join(2000);
        first.join(2000);
        assertTrue(secondEntered.get());
    }

    @Test
    void springInstantiatesManagerWithAnnotatedConstructor() {
        new ApplicationContextRunner()
                .withBean(BrowserProfilePathResolver.class,
                        () -> new BrowserProfilePathResolver(tempDir.resolve("profiles").toString()))
                .withBean(SeleniumCore.class, () -> mock(SeleniumCore.class))
                .withBean(BrowserSessionManager.class)
                .withPropertyValues(
                        "browser.max-instances=2",
                        "browser.idle-timeout-seconds=60",
                        "browser.default-browser=",
                        "browser.headless=true",
                        "browser.bidi-enabled=false")
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    assertNotNull(context.getBean(BrowserSessionManager.class));
                });
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
