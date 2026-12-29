package com.rfkj.huntingnode.runtime.policy;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 拟人化行为参数：随机动作前等待、鼠标轨迹节奏、击键间隔/停顿、按键/点击按住时长、滚轮分步，
 * 以及宏观节奏——重尾停留采样（{@link #dwellMs}）与阅读期微动作参数（drift 系列）。
 * 可在 application.yml 的 app.browser.humanize 下调整；未启用时各操作退化为即时执行。
 *
 * <p>微观拟人（轨迹/击键/滚轮）解决"单个动作像不像人"，宏观节奏（停留时长分布、
 * 动作间隔方差、阅读期微动作）解决"整段流程像不像人"。风控更看重后者：
 * 详情页停留接近 0、几十次动作间隔都落在同一个均匀区间，比鼠标走直线更容易命中。</p>
 */
@Component
public class HumanBehavior {

    @Value("${app.browser.humanize.enabled:true}")
    private boolean enabled = true;

    @Value("${app.browser.humanize.action-delay-min-ms:350}")
    private long actionDelayMinMs = 350;

    @Value("${app.browser.humanize.action-delay-max-ms:1200}")
    private long actionDelayMaxMs = 1200;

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

    /** 停留时长对数正态分布的 sigma：越大尾巴越重，偶发长停留越多。 */
    @Value("${app.browser.humanize.dwell-sigma:0.55}")
    private double dwellSigma = 0.55;

    /** 停留软上限相对 maxMs 的倍数：只防离谱采样，不做硬截断（硬截断会在上限处堆积，反而成指纹）。 */
    @Value("${app.browser.humanize.dwell-tail-cap:2.5}")
    private double dwellTailCap = 2.5;

    @Value("${app.browser.humanize.drift-move-min-px:12}")
    private int driftMoveMinPx = 12;

    @Value("${app.browser.humanize.drift-move-max-px:90}")
    private int driftMoveMaxPx = 90;

    @Value("${app.browser.humanize.drift-pause-min-ms:700}")
    private long driftPauseMinMs = 700;

    @Value("${app.browser.humanize.drift-pause-max-ms:2600}")
    private long driftPauseMaxMs = 2600;

    /** 阅读期每次漂移后顺带滚一格滚轮的概率。 */
    @Value("${app.browser.humanize.drift-wheel-probability:0.28}")
    private double driftWheelProbability = 0.28;

    @Value("${app.browser.humanize.drift-wheel-min-px:40}")
    private int driftWheelMinPx = 40;

    @Value("${app.browser.humanize.drift-wheel-max-px:160}")
    private int driftWheelMaxPx = 160;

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

    /**
     * 重尾停留时长采样（对数正态）：中位数取 min/max 的几何均值，多数落在区间内，
     * 偶尔拖到 maxMs 的数倍。真人阅读/扫视的停留是重尾分布，
     * 均匀分布的长停留（永远 300~700ms、从不出现 5 秒）本身就是可识别的指纹。
     *
     * <p>与 {@link #randomPause} 一样是脚本显式调用，不受 enabled 影响；
     * 上限只做软截断（maxMs × dwellTailCap），避免在上限处堆积。</p>
     */
    public long dwellMs(long minMs, long maxMs) {
        long lo = Math.max(0, Math.min(minMs, maxMs));
        long hi = Math.max(lo, Math.max(minMs, maxMs));
        if (hi <= 0) return 0;
        double median = lo > 0 ? Math.sqrt((double) lo * hi) : Math.max(1, hi / 3.0);
        double sigma = Math.max(0.05, dwellSigma);
        double sample = median * Math.exp(sigma * ThreadLocalRandom.current().nextGaussian());
        long floor = Math.round(lo * 0.5);
        long cap = Math.max(hi, Math.round(hi * Math.max(1.0, dwellTailCap)));
        return Math.max(floor, Math.min(cap, Math.round(sample)));
    }

    /** 阅读期单次鼠标漂移的幅度（像素）。 */
    public int driftMovePx() {
        return enabled ? (int) between(driftMoveMinPx, driftMoveMaxPx) : 0;
    }

    /** 阅读期两次漂移之间的停顿。 */
    public void driftPause() {
        if (!enabled) return;
        sleep(between(driftPauseMinMs, driftPauseMaxMs));
    }

    /** 本次漂移是否顺带滚一格滚轮。 */
    public boolean driftWheel() {
        return enabled && ThreadLocalRandom.current().nextDouble() < driftWheelProbability;
    }

    /** 阅读期滚轮单步幅度（像素）。 */
    public int driftWheelPx() {
        return enabled ? (int) between(driftWheelMinPx, driftWheelMaxPx) : 0;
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

    public static void sleep(long ms) {
        if (ms <= 0) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("拟人等待被中断", e);
        }
    }
}
