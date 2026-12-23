package com.rfkj.huntingnode.runtime;

import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 验证 withSession 的排队（串行）行为：
 * 同一会话同一时刻只有一个调用在执行，其余调用阻塞等待直到前一个释放锁。
 */
class BrowserCoreQueueTest {

    private BrowserCore core;
    private String key;
    private ExecutorService pool;

    @BeforeEach
    void setUp() {
        core = new BrowserCore() {
            @Override
            BrowserInstance launchBrowser(String handleKey, String channel) {
                return new BrowserInstance(handleKey, mock(ChromeBrowser.class), "https://" + channel);
            }
        };
        key = core.createSession("acc", "www.baidu.com");
        pool = Executors.newFixedThreadPool(8);
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
        core.shutdown();
    }

    @Test
    void concurrentCallsAreSerializedWithoutOverlap() throws Exception {
        int threads = 5;
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        List<String> events = new CopyOnWriteArrayList<>();
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            final int id = i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return core.withSession(key, s -> {
                    maxActive.accumulateAndGet(active.incrementAndGet(), Math::max);
                    events.add("enter-" + id);
                    sleep(50);
                    events.add("exit-" + id);
                    active.decrementAndGet();
                    return null;
                });
            }));
        }
        assertTrue(ready.await(2, TimeUnit.SECONDS));
        go.countDown();
        for (Future<?> f : futures) {
            f.get(5, TimeUnit.SECONDS);
        }

        assertEquals(0, active.get());
        assertEquals(1, maxActive.get(), "同一会话不应有并发执行");
        assertEquals(threads * 2, events.size());
        // enter/exit 必须严格成对交替，证明执行区间无重叠
        for (int i = 0; i < events.size(); i += 2) {
            String enter = events.get(i);
            String exit = events.get(i + 1);
            assertTrue(enter.startsWith("enter-"));
            assertEquals("exit-" + enter.substring("enter-".length()), exit);
        }
    }

    @Test
    void waitingCallerBlocksUntilPreviousFinishes() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);

        Future<String> first = pool.submit(() -> core.withSession(key, s -> {
            firstEntered.countDown();
            await(releaseFirst);
            return "first";
        }));
        assertTrue(firstEntered.await(2, TimeUnit.SECONDS));

        Future<String> second = pool.submit(() -> core.withSession(key, s -> "second"));
        sleep(200);
        assertFalse(second.isDone(), "前一调用未结束时，后一调用应在排队");

        releaseFirst.countDown();
        assertEquals("first", first.get(2, TimeUnit.SECONDS));
        assertEquals("second", second.get(2, TimeUnit.SECONDS));
    }

    @Test
    void interruptWhileWaitingLeavesQueue() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        Future<?> first = pool.submit(() -> core.withSession(key, s -> {
            firstEntered.countDown();
            await(releaseFirst);
            return null;
        }));
        assertTrue(firstEntered.await(2, TimeUnit.SECONDS));

        AtomicReference<Throwable> error = new AtomicReference<>();
        CountDownLatch waiterDone = new CountDownLatch(1);
        Thread waiter = new Thread(() -> {
            try {
                core.withSession(key, s -> "x");
            } catch (Throwable t) {
                error.set(t);
            } finally {
                waiterDone.countDown();
            }
        });
        waiter.start();
        sleep(200);
        assertTrue(waiter.isAlive(), "后一调用应在排队等待");

        waiter.interrupt();
        assertTrue(waiterDone.await(2, TimeUnit.SECONDS), "被中断后应立即退出排队");
        IllegalStateException ex = assertInstanceOf(IllegalStateException.class, error.get());
        assertTrue(ex.getMessage().contains("interrupted"));

        releaseFirst.countDown();
        first.get(2, TimeUnit.SECONDS);
    }

    @Test
    void differentSessionsDoNotBlockEachOther() throws Exception {
        String otherKey = core.createSession("acc", "www.google.com");
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        Future<?> first = pool.submit(() -> core.withSession(key, s -> {
            firstEntered.countDown();
            await(releaseFirst);
            return null;
        }));
        assertTrue(firstEntered.await(2, TimeUnit.SECONDS));

        String result = pool.submit(() -> core.withSession(otherKey, s -> s.sessionKey))
                .get(1, TimeUnit.SECONDS);
        assertEquals(otherKey, result);

        releaseFirst.countDown();
        first.get(2, TimeUnit.SECONDS);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
