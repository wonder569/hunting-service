package com.rfkj.huntingnode.runtime;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 拟人化行为参数：随机动作前等待、鼠标轨迹节奏、击键间隔/停顿、按键/点击按住时长、滚轮分步。
 * 可在 application.yml 的 app.browser.humanize 下调整；未启用时各操作退化为即时执行。
 */
@Component
public class HumanBehavior {

    @Value("${app.browser.humanize.enabled:true}")
    private boolean enabled = true;

    @Value("${app.browser.humanize.action-delay-min-ms:120}")
    private long actionDelayMinMs = 120;

    @Value("${app.browser.humanize.action-delay-max-ms:420}")
    private long actionDelayMaxMs = 420;

    @Value("${app.browser.humanize.mouse-step-delay-min-ms:8}")
    private long mouseStepDelayMinMs = 8;

    @Value("${app.browser.humanize.mouse-step-delay-max-ms:26}")
    private long mouseStepDelayMaxMs = 26;

    @Value("${app.browser.humanize.click-hold-min-ms:55}")
    private long clickHoldMinMs = 55;

    @Value("${app.browser.humanize.click-hold-max-ms:140}")
    private long clickHoldMaxMs = 140;

    @Value("${app.browser.humanize.hover-dwell-min-ms:80}")
    private long hoverDwellMinMs = 80;

    @Value("${app.browser.humanize.hover-dwell-max-ms:260}")
    private long hoverDwellMaxMs = 260;

    @Value("${app.browser.humanize.key-delay-min-ms:45}")
    private long keyDelayMinMs = 45;

    @Value("${app.browser.humanize.key-delay-max-ms:135}")
    private long keyDelayMaxMs = 135;

    @Value("${app.browser.humanize.key-pause-probability:0.08}")
    private double keyPauseProbability = 0.08;

    @Value("${app.browser.humanize.key-pause-min-ms:220}")
    private long keyPauseMinMs = 220;

    @Value("${app.browser.humanize.key-pause-max-ms:600}")
    private long keyPauseMaxMs = 600;

    @Value("${app.browser.humanize.key-hold-min-ms:25}")
    private long keyHoldMinMs = 25;

    @Value("${app.browser.humanize.key-hold-max-ms:65}")
    private long keyHoldMaxMs = 65;

    @Value("${app.browser.humanize.scroll-step-min-px:90}")
    private int scrollStepMinPx = 90;

    @Value("${app.browser.humanize.scroll-step-max-px:260}")
    private int scrollStepMaxPx = 260;

    @Value("${app.browser.humanize.scroll-step-delay-min-ms:40}")
    private long scrollStepDelayMinMs = 40;

    @Value("${app.browser.humanize.scroll-step-delay-max-ms:130}")
    private long scrollStepDelayMaxMs = 130;

    public boolean isEnabled() {
        return enabled;
    }

    /** 每次操作前的随机停顿。 */
    public void pauseBeforeAction() {
        if (!enabled) return;
        sleep(between(actionDelayMinMs, actionDelayMaxMs));
    }

    /** 鼠标移动到目标后、点击前的短停顿（模拟瞄准/确认）。 */
    public void pauseBeforeClick() {
        if (!enabled) return;
        sleep(between(60, 180));
    }

    public long clickHoldMs() {
        return enabled ? between(clickHoldMinMs, clickHoldMaxMs) : 0;
    }

    public void hoverDwell() {
        if (!enabled) return;
        sleep(between(hoverDwellMinMs, hoverDwellMaxMs));
    }

    /** 相邻字符之间的击键间隔，按概率插入一次较长停顿。 */
    public void keyDelay() {
        if (!enabled) return;
        long delay = between(keyDelayMinMs, keyDelayMaxMs);
        if (keyPauseProbability > 0 && ThreadLocalRandom.current().nextDouble() < keyPauseProbability) {
            delay += between(keyPauseMinMs, keyPauseMaxMs);
        }
        sleep(delay);
    }

    public long keyHoldMs() {
        return enabled ? between(keyHoldMinMs, keyHoldMaxMs) : 0;
    }

    public void mouseStepPause() {
        if (!enabled) return;
        sleep(between(mouseStepDelayMinMs, mouseStepDelayMaxMs));
    }

    public int scrollStepPx() {
        if (!enabled) return 0;
        long step = between(scrollStepMinPx, scrollStepMaxPx);
        return (int) step;
    }

    public void scrollStepPause() {
        if (!enabled) return;
        sleep(between(scrollStepDelayMinMs, scrollStepDelayMaxMs));
    }

    /** 在 [minMs, maxMs] 内随机等待，不受 enabled 影响（脚本显式调用）。 */
    public void randomPause(long minMs, long maxMs) {
        sleep(between(minMs, maxMs));
    }

    public long randomBetween(long minMs, long maxMs) {
        return between(minMs, maxMs);
    }

    public double randomDouble(double min, double max) {
        if (max <= min) return min;
        return min + ThreadLocalRandom.current().nextDouble() * (max - min);
    }

    /** 静态默认实例：用于非 Spring 构造场景（如单元测试）。 */
    public static HumanBehavior defaults() {
        return new HumanBehavior();
    }

    private static long between(long min, long max) {
        long lo = Math.max(0, Math.min(min, max));
        long hi = Math.max(lo, Math.max(min, max));
        if (hi <= lo) return lo;
        return ThreadLocalRandom.current().nextLong(lo, hi + 1);
    }

    static void sleep(long ms) {
        if (ms <= 0) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("拟人等待被中断", e);
        }
    }
}
