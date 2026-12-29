package com.rfkj.huntingnode.runtime.operate;

import com.rfkj.huntingnode.cdpsdk.CdpException;
import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;
import com.rfkj.huntingnode.runtime.browser.BrowserSession;
import com.rfkj.huntingnode.runtime.policy.HumanBehavior;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 拟人化输入层：滚动入视口、鼠标轨迹、点击落点、悬停、键盘输入与阅读期微动作。
 * 所有方法都在门面已确认句柄有效后同步执行。
 */
final class HumanInput {

    private static final Logger log = LoggerFactory.getLogger(HumanInput.class);

    /** 元素在视口中的位置与视口尺寸，用于拟人滚动与点击落点计算。 */
    private static final String RECT_FN = """
            function () {
              var r = this.getBoundingClientRect();
              return { x: r.left, y: r.top, w: r.width, h: r.height,
                       vw: window.innerWidth || document.documentElement.clientWidth || 1280,
                       vh: window.innerHeight || document.documentElement.clientHeight || 720 };
            }
            """;

    private static final String FOCUS_AND_SELECT_FN = """
            function () {
              this.focus();
              if (typeof this.select === 'function') {
                try { this.select(); } catch (e) {}
              } else if (this.isContentEditable) {
                var range = document.createRange();
                range.selectNodeContents(this);
                var selection = window.getSelection();
                if (selection) { selection.removeAllRanges(); selection.addRange(range); }
              } else if (typeof this.setSelectionRange === 'function') {
                try { this.setSelectionRange(0, (this.value || '').length); } catch (e) {}
              }
              return true;
            }
            """;

    private final BrowserSession session;
    private final HumanBehavior human;

    HumanInput(BrowserSession session, HumanBehavior human) {
        this.session = session;
        this.human = human;
    }

    void scrollIntoView(ChromeBrowser p, String objectId, long timeoutSeconds) {
        human.pauseBeforeAction();
        scrollIntoViewHuman(p, objectId, timeoutSeconds);
    }

    void hover(ChromeBrowser p, String objectId, long timeoutSeconds) {
        human.pauseBeforeAction();
        scrollIntoViewHuman(p, objectId, timeoutSeconds);
        double[] target = clickTarget(p, objectId);
        humanMoveTo(p, target[0], target[1]);
        human.hoverDwell();
    }

    /** 在已取到的可见元素上执行拟人点击：滚动入视口 → 曲线移动 → 随机落点 → 按住抬起。 */
    void click(ChromeBrowser p, String objectId, long timeoutSeconds) {
        click(p, objectId, timeoutSeconds, null);
    }

    void click(ChromeBrowser p, String objectId, long timeoutSeconds, String locateTarget) {
        human.pauseBeforeAction();
        scrollIntoViewHuman(p, objectId, timeoutSeconds);
        double[] target = clickTarget(p, objectId);
        humanMoveTo(p, target[0], target[1]);
        human.pauseBeforeClick();
        // 虚拟列表可能在滚动或移动期间复用节点，点击前重新核对归属与落点。
        if (locateTarget != null && !Boolean.TRUE.equals(p.callFunction(objectId, """
                function (x, y) {
                  return this === %s && this.contains(document.elementFromPoint(x, y));
                }
                """.formatted(locateTarget), target[0], target[1]))) {
            throw new BrowserElementNotFoundException("点击前目标已变化或被遮挡");
        }
        p.dispatchMouseClick(target[0], target[1], human.clickHoldMs());
    }

    /** 聚焦并清空元素后输入文本：开启拟人时逐字符键入，关闭时一次性插入。 */
    void typeInto(ChromeBrowser p, String objectId, String inputValue, long timeoutSeconds) {
        human.pauseBeforeAction();
        if (human.isEnabled()) {
            scrollIntoViewHuman(p, objectId, timeoutSeconds);
            double[] target = clickTarget(p, objectId);
            humanMoveTo(p, target[0], target[1]);
            human.pauseBeforeClick();
            p.dispatchMouseClick(target[0], target[1], human.clickHoldMs());
        }
        p.callFunction(objectId, FOCUS_AND_SELECT_FN);
        if (inputValue.isEmpty()) {
            if (human.isEnabled()) {
                human.keyDelay();
                p.pressKey("Backspace", "Backspace", 8, human.keyHoldMs());
            } else {
                p.pressKey("Backspace", "Backspace", 8);
            }
        } else if (human.isEnabled()) {
            for (int i = 0; i < inputValue.length(); ) {
                int codePoint = inputValue.codePointAt(i);
                String ch = new String(Character.toChars(codePoint));
                i += Character.charCount(codePoint);
                human.keyDelay();
                p.typeChar(ch, human.keyHoldMs());
            }
        } else {
            p.insertText(inputValue);
        }
    }

    /** 阅读期微动作：停留期间做小幅鼠标漂移，偶尔滚一两格滚轮，全程不点击；totalMs 已按重尾分布采样。 */
    void idleDrift(ChromeBrowser p, long totalMs) {
        double[] viewport = viewportOf(p);
        double vw = viewport[0];
        double vh = viewport[1];
        long deadline = System.nanoTime() + Duration.ofMillis(totalMs).toNanos();
        while (System.nanoTime() < deadline) {
            human.driftPause();
            if (System.nanoTime() >= deadline) break;
            double px = session.getPointerX();
            double py = session.getPointerY();
            if (Double.isNaN(px) || Double.isNaN(py) || px <= 0 || py <= 0 || px >= vw || py >= vh) {
                px = vw * human.randomDouble(0.35, 0.65);
                py = vh * human.randomDouble(0.35, 0.65);
            }
            int move = Math.max(1, human.driftMovePx());
            double nx = OperateSupport.clamp(px + human.randomDouble(-move, move), 1, vw - 1);
            double ny = OperateSupport.clamp(py + human.randomDouble(-move, move), 1, vh - 1);
            humanMoveTo(p, nx, ny);
            if (human.driftWheel()) {
                int step = Math.max(1, human.driftWheelPx());
                double[] point = wheelPoint(p, vw, vh);
                // 阅读时上下都可能滚，方向随机
                p.dispatchMouseWheel(point[0], point[1], 0, human.randomDouble(0, 1) < 0.5 ? -step : step);
            }
        }
    }

    /**
     * 拟人滚动：用受信任的滚轮事件分步滚动，直到元素完整进入视口；
     * 滚轮无法推动页面（如指针下无可滚动区域）时回退到 scrollIntoView。
     */
    private void scrollIntoViewHuman(ChromeBrowser p, String objectId, long timeoutSeconds) {
        if (!human.isEnabled()) {
            p.callFunction(objectId, "function () { this.scrollIntoView({ block: 'center', inline: 'center' }); }");
            return;
        }
        long deadline = System.nanoTime() + Duration.ofSeconds(Math.max(5, timeoutSeconds)).toNanos();
        double lastX = Double.NaN;
        double lastY = Double.NaN;
        int stalled = 0;
        try {
            for (int guard = 0; guard < 120; guard++) {
                double[] rect = rectOf(p, objectId);
                double left = rect[0], top = rect[1], w = rect[2], h = rect[3], vw = rect[4], vh = rect[5];
                double right = left + w, bottom = top + h;
                boolean vVisible = (top >= 8 && bottom <= vh - 8) || (top <= 8 && bottom >= vh - 8);
                boolean hVisible = (left >= 8 && right <= vw - 8) || (left <= 8 && right >= vw - 8);
                if (vVisible && hVisible) {
                    return;
                }
                if (System.nanoTime() >= deadline) {
                    p.callFunction(objectId, "function () { this.scrollIntoView({ block: 'center', inline: 'center' }); }");
                    return;
                }
                int step = Math.max(1, human.scrollStepPx());
                double dx = 0;
                double dy = 0;
                if (!vVisible) {
                    double centerY = top + h / 2;
                    double targetY = vh * human.randomDouble(0.42, 0.58);
                    double want = centerY - targetY;
                    // 元素远在视口外时先按步长推进；靠近目标时减小步长避免过冲
                    dy = Math.abs(want) > step ? Math.signum(want) * step : want;
                    if (Math.abs(dy) < 24) dy = Math.signum(want == 0 ? 1 : want) * 24;
                }
                if (!hVisible) {
                    double centerX = left + w / 2;
                    double targetX = vw * human.randomDouble(0.45, 0.55);
                    double want = centerX - targetX;
                    dx = Math.abs(want) > step ? Math.signum(want) * step : want;
                    if (Math.abs(dx) < 16) dx = Math.signum(want == 0 ? 1 : want) * 16;
                }
                double[] wheelPoint = wheelPoint(p, vw, vh);
                p.dispatchMouseWheel(wheelPoint[0], wheelPoint[1], dx, dy);
                human.scrollStepPause();

                // 连续两次位置几乎不变说明滚轮未生效，回退 JS 滚动保证功能正确
                if (!Double.isNaN(lastY) && Math.abs(top - lastY) < 0.5 && Math.abs(left - lastX) < 0.5) {
                    stalled++;
                    if (stalled >= 2) {
                        p.callFunction(objectId, "function () { this.scrollIntoView({ block: 'center', inline: 'center' }); }");
                        return;
                    }
                } else {
                    stalled = 0;
                }
                lastX = left;
                lastY = top;
            }
            p.callFunction(objectId, "function () { this.scrollIntoView({ block: 'center', inline: 'center' }); }");
        } catch (RuntimeException e) {
            log.debug("wheel scroll failed, fallback to scrollIntoView: {}", e.getMessage());
            try {
                p.callFunction(objectId, "function () { this.scrollIntoView({ block: 'center', inline: 'center' }); }");
            } catch (Exception ignored) {
            }
        }
    }

    /** 元素当前矩形：[left, top, width, height, viewportWidth, viewportHeight]。 */
    private double[] rectOf(ChromeBrowser p, String objectId) {
        Object raw = p.callFunction(objectId, RECT_FN);
        if (!(raw instanceof Map<?, ?> map)) {
            throw new CdpException("无法读取元素位置: " + raw);
        }
        return new double[]{
                OperateSupport.num(map.get("x")), OperateSupport.num(map.get("y")),
                OperateSupport.num(map.get("w")), OperateSupport.num(map.get("h")),
                Math.max(1, OperateSupport.num(map.get("vw"))),
                Math.max(1, OperateSupport.num(map.get("vh")))
        };
    }

    /** 点击/悬停落点：元素中心叠加小范围随机偏移，避免永远命中几何中心。 */
    private double[] clickTarget(ChromeBrowser p, String objectId) {
        double[] rect = rectOf(p, objectId);
        double w = rect[2], h = rect[3];
        double maxX = human.isEnabled() ? Math.min(6, w * 0.18) : 0;
        double maxY = human.isEnabled() ? Math.min(5, h * 0.18) : 0;
        double x = rect[0] + w / 2 + (maxX > 0 ? human.randomDouble(-maxX, maxX) : 0);
        double y = rect[1] + h / 2 + (maxY > 0 ? human.randomDouble(-maxY, maxY) : 0);
        return new double[]{x, y};
    }

    /** 滚轮事件坐标：优先复用当前指针位置，未初始化或超出视口时取视口中部。 */
    private double[] wheelPoint(ChromeBrowser p, double vw, double vh) {
        double px = session.getPointerX();
        double py = session.getPointerY();
        if (Double.isNaN(px) || Double.isNaN(py) || px <= 0 || py <= 0 || px >= vw || py >= vh) {
            return new double[]{vw * human.randomDouble(0.4, 0.6), vh * human.randomDouble(0.4, 0.6)};
        }
        return new double[]{px, py};
    }

    /**
     * 拟人鼠标移动：从上次指针位置出发，沿带随机弧度的贝塞尔轨迹分步移动，
     * 步间随机延时；关闭拟人时退化为单次移动。
     */
    private void humanMoveTo(ChromeBrowser p, double targetX, double targetY) {
        if (!human.isEnabled()) {
            p.dispatchMouseMove(targetX, targetY);
            session.setPointer(targetX, targetY);
            return;
        }
        double[] origin = pointerOrigin(p);
        double startX = origin[0], startY = origin[1];
        double dx = targetX - startX;
        double dy = targetY - startY;
        double distance = Math.hypot(dx, dy);
        if (distance < 1.5) {
            p.dispatchMouseMove(targetX, targetY);
            session.setPointer(targetX, targetY);
            return;
        }
        int baseSteps = (int) Math.round(distance / human.randomDouble(16, 26));
        int steps = Math.max(8, Math.min(36, baseSteps + (int) human.randomBetween(0, 3)));
        // 垂直方向随机弧度，避免直线轨迹
        double nx = -dy / distance;
        double ny = dx / distance;
        double bow = distance * human.randomDouble(0.05, 0.16) * (human.randomDouble(0, 1) < 0.5 ? -1 : 1);
        double c1x = startX + dx * human.randomDouble(0.25, 0.38) + nx * bow;
        double c1y = startY + dy * human.randomDouble(0.25, 0.38) + ny * bow;
        double c2x = startX + dx * human.randomDouble(0.65, 0.8) - nx * bow * human.randomDouble(0.15, 0.45);
        double c2y = startY + dy * human.randomDouble(0.65, 0.8) - ny * bow * human.randomDouble(0.15, 0.45);
        double jitterAmp = Math.min(2.5, distance * 0.01);

        for (int i = 1; i <= steps; i++) {
            double t = i / (double) steps;
            // easeInOutQuad：起步与收尾慢，中段快
            double e = t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
            double mt = 1 - e;
            double x = mt * mt * mt * startX + 3 * mt * mt * e * c1x + 3 * mt * e * e * c2x + e * e * e * targetX;
            double y = mt * mt * mt * startY + 3 * mt * mt * e * c1y + 3 * mt * e * e * c2y + e * e * e * targetY;
            if (i < steps) {
                // 越接近目标抖动越小
                double decay = 1 - t * 0.85;
                x += human.randomDouble(-jitterAmp, jitterAmp) * decay;
                y += human.randomDouble(-jitterAmp, jitterAmp) * decay;
            }
            p.dispatchMouseMove(x, y);
            human.mouseStepPause();
        }
        p.dispatchMouseMove(targetX, targetY);
        session.setPointer(targetX, targetY);
    }

    private double[] pointerOrigin(ChromeBrowser p) {
        double px = session.getPointerX();
        double py = session.getPointerY();
        if (!Double.isNaN(px) && !Double.isNaN(py)) {
            return new double[]{px, py};
        }
        double[] viewport = viewportOf(p);
        return new double[]{viewport[0] * human.randomDouble(0.25, 0.75),
                viewport[1] * human.randomDouble(0.25, 0.75)};
    }

    /** 当前视口尺寸（CSS 像素），读不到时退回 1280×720。 */
    private double[] viewportOf(ChromeBrowser p) {
        try {
            Object vp = p.evaluateValue("({w: window.innerWidth || 1280, h: window.innerHeight || 720})");
            if (vp instanceof Map<?, ?> map) {
                return new double[]{Math.max(1, OperateSupport.num(map.get("w"))),
                        Math.max(1, OperateSupport.num(map.get("h")))};
            }
        } catch (RuntimeException e) {
            log.debug("读取视口尺寸失败，退回默认值: {}", e.getMessage());
        }
        return new double[]{1280, 720};
    }
}
