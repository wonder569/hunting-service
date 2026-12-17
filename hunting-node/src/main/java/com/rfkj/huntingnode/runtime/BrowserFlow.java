package com.rfkj.huntingnode.runtime;

import com.rfkj.huntingnode.browser.BrowserAutomation;
import com.rfkj.huntingnode.browser.BrowserPage;
import com.rfkj.huntingnode.browser.BrowserSession;
import com.rfkj.huntingnode.browser.BrowserSessionManager;
import com.rfkj.huntingnode.browser.PageElement;
import groovy.lang.Closure;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.interactions.Interactive;
import org.openqa.selenium.interactions.Pause;
import org.openqa.selenium.interactions.PointerInput;
import org.openqa.selenium.interactions.Sequence;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 单次 Groovy 工具调用内的浏览器流式操作对象。
 *
 * <p>非 Spring Bean：每次 {@link BrowserManage#start} 新建一个实例，因此
 * {@link #rows} 等状态不会在并发调用间串扰。浏览器实例的创建、Profile 解析、
 * 单节点复用与异常关闭全部委托给 {@code BrowserSessionManager}。</p>
 *
 * <p>脚本写法示例：</p>
 * <pre>{@code
 * def result = browserManage.start(args)
 *     .open('https://rd6.zhaopin.com/resume')
 *     .click('.search-btn')
 *     .input('#keyword', args.keyword)
 *     .click('.submit')
 *     .iterator('.resume-list .item', [
 *         name  : '.name',
 *         salary: '.salary',
 *         link  : 'a.detail@href'
 *     ])
 *     .each { row -> row.source = 'zhaopin' }   // 可直接改 row，结果会带上新字段
 *     .end()
 * return result
 * }</pre>
 */
public class BrowserFlow {

    private final BrowserAutomation browserAutomation;
    private final BrowserSessionManager sessionManager;
    private final Integer accountId;
    private final String profileKey;
    private final List<Map<String, String>> rows = new ArrayList<>();
    /** 拟人化指针状态：跨步骤记住上一次鼠标位置，使轨迹连续。 */
    private final HumanPointer humanPointer = new HumanPointer();
    /** 是否启用拟人化交互；可用 -Dhunting.human.enabled=false 全局关闭。 */
    private boolean humanize = !"false".equalsIgnoreCase(System.getProperty("hunting.human.enabled", "true"));

    BrowserFlow(BrowserAutomation browserAutomation,
                BrowserSessionManager sessionManager,
                Integer accountId,
                String profileKey) {
        this.browserAutomation = browserAutomation;
        this.sessionManager = sessionManager;
        this.accountId = accountId;
        this.profileKey = profileKey;
    }

    public BrowserFlow open(String url) {
        String value = require(url, "url");
        return step(page -> page.open(value));
    }

    /** 开关拟人化交互（贝塞尔鼠标轨迹、随机点击点、输入节奏抖动）。 */
    public BrowserFlow humanize(boolean enabled) {
        this.humanize = enabled;
        return this;
    }

    public BrowserFlow click(String selector) {
        String value = require(selector, "selector");
        if (!humanize) {
            return step(page -> page.click(value));
        }
        return stepHuman((page, driver) -> {
            Rect rect = waitRect(page, value, -1);
            if (rect == null) {
                throw new IllegalStateException("未找到可点击元素: " + value);
            }
            humanPointer.click(page, driver, pickClickPoint(rect));
        });
    }

    public BrowserFlow input(String selector, String value) {
        String target = require(selector, "selector");
        String text = value == null ? "" : value;
        if (!humanize) {
            return step(page -> page.type(target, text));
        }
        return stepHuman((page, driver) -> {
            // 先像人一样移动并点击聚焦输入框
            Rect rect = waitRect(page, target, -1);
            if (rect == null) {
                throw new IllegalStateException("未找到输入元素: " + target);
            }
            humanPointer.click(page, driver, pickClickPoint(rect));
            page.clear(target);
            typeSlowly(page, target, text);
        });
    }

    public BrowserFlow press(String selector, String key) {
        String target = require(selector, "selector");
        String actualKey = require(key, "key");
        if (humanize) {
            return step(page -> {
                page.sleep(Duration.ofMillis(40 + ThreadLocalRandom.current().nextInt(90)));
                page.press(target, actualKey);
            });
        }
        return step(page -> page.press(target, actualKey));
    }

    /** 脚本内等待（带取消检查，不要直接 Thread.sleep）。 */
    public BrowserFlow sleep(long millis) {
        if (millis <= 0) {
            return this;
        }
        return step(page -> page.sleep(Duration.ofMillis(millis)));
    }

    /** 当前页面 URL，用于脚本里判断是否发生跳转（如登录页）。 */
    public String url() {
        return query(BrowserPage::currentUrl);
    }

    /** 当前页面标题。 */
    public String title() {
        return query(BrowserPage::title);
    }

    /**
     * 轮询等待当前 URL 包含指定片段，超时返回 false。
     * 典型场景：扫码登录后等待页面从 passport.zhaopin.com 跳回 rd6.zhaopin.com。
     */
    public boolean waitForUrlContains(String fragment, long timeoutSeconds) {
        String part = require(fragment, "fragment");
        long deadline = System.currentTimeMillis() + Math.max(1, timeoutSeconds) * 1000L;
        return query(page -> {
            while (true) {
                String current = page.currentUrl();
                if (current != null && current.contains(part)) {
                    return true;
                }
                if (System.currentTimeMillis() >= deadline) {
                    return false;
                }
                page.sleep(Duration.ofMillis(500));
            }
        });
    }

    /**
     * 轮询等待元素出现并可见，超时返回 false。
     */
    public boolean waitForSelector(String selector, long timeoutSeconds) {
        String target = require(selector, "selector");
        long deadline = System.currentTimeMillis() + Math.max(1, timeoutSeconds) * 1000L;
        return query(page -> {
            while (true) {
                if (page.visible(target)) {
                    return true;
                }
                if (System.currentTimeMillis() >= deadline) {
                    return false;
                }
                page.sleep(Duration.ofMillis(300));
            }
        });
    }

    private <T> T query(Function<BrowserPage, T> reader) {
        return browserAutomation.withSession(accountId, profileKey, session -> reader.apply(session.page()));
    }

    /**
     * 点击第 index 个（从 0 开始）匹配元素，用于遍历列表逐条点击。
     * 索引与 {@link #iterator} 抽取的行顺序一致（DOM 顺序）。
     */
    public BrowserFlow clickAt(String selector, int index) {
        String value = require(selector, "selector");
        if (index < 0) {
            throw new IllegalArgumentException("index 不能为负数");
        }
        if (!humanize) {
            return step(page -> {
                List<PageElement> elements = page.elements(value);
                if (index >= elements.size()) {
                    throw new IllegalStateException("第 " + (index + 1) + " 个元素不存在: " + value);
                }
                elements.get(index).click();
            });
        }
        return stepHuman((page, driver) -> {
            List<PageElement> elements = page.elements(value);
            if (index >= elements.size()) {
                throw new IllegalStateException("第 " + (index + 1) + " 个元素不存在: " + value);
            }
            Rect rect = waitRect(page, value, index);
            if (rect == null) {
                throw new IllegalStateException("第 " + (index + 1) + " 个元素不可见: " + value);
            }
            humanPointer.click(page, driver, pickClickPoint(rect));
        });
    }

    /** 等待元素从可见状态消失，超时返回 false。用于等待弹窗关闭。 */
    public boolean waitForSelectorGone(String selector, long timeoutSeconds) {
        String value = require(selector, "selector");
        long deadline = System.currentTimeMillis() + Math.max(1, timeoutSeconds) * 1000L;
        return query(page -> {
            while (true) {
                if (!page.visible(value)) {
                    return true;
                }
                if (System.currentTimeMillis() >= deadline) {
                    return false;
                }
                page.sleep(Duration.ofMillis(300));
            }
        });
    }

    /** 在页面执行 JavaScript 并返回结果，用于清理弹层等选择器难以表达的步骤。 */
    public Object js(String script, Object... args) {
        String code = require(script, "script");
        Object[] actualArgs = args == null ? new Object[0] : args;
        return query(page -> page.js(code, actualArgs));
    }

    /**
     * 遍历容器节点，按字段映射抽取每一行的值，结果存入 {@link #rows}。
     *
     * <p>字段选择器规则：</p>
     * <ul>
     *   <li>{@code ".name"}：行内子节点文本</li>
     *   <li>{@code "a.detail@href"}：行内子节点属性</li>
     *   <li>{@code "@data-id"}：当前行节点自身属性</li>
     *   <li>{@code ""} 或 {@code "."}：当前行节点自身文本</li>
     * </ul>
     * <p>行内找不到子节点时该字段返回空字符串，不会中断整批抽取。</p>
     */
    public BrowserFlow iterator(String containerSelector, Map<String, ?> fieldSelectors) {
        String container = require(containerSelector, "containerSelector");
        if (fieldSelectors == null || fieldSelectors.isEmpty()) {
            throw new IllegalArgumentException("字段映射不能为空，例如 [name: '.name', link: 'a@href']");
        }
        Map<String, String> fields = new LinkedHashMap<>();
        fieldSelectors.forEach((key, value) -> {
            String name = key == null ? "" : String.valueOf(key).trim();
            if (name.isEmpty()) {
                throw new IllegalArgumentException("字段名不能为空");
            }
            fields.put(name, value == null ? "" : String.valueOf(value));
        });

        List<Map<String, String>> extracted = browserAutomation.withSession(accountId, profileKey, session -> {
            BrowserPage page = session.page();
            List<Map<String, String>> result = new ArrayList<>();
            for (PageElement item : page.elements(container)) {
                Map<String, String> row = new LinkedHashMap<>();
                for (Map.Entry<String, String> field : fields.entrySet()) {
                    row.put(field.getKey(), readField(item, field.getValue()));
                }
                result.add(row);
            }
            return result;
        });

        rows.clear();
        rows.addAll(extracted);
        return this;
    }

    /** 对每一行执行动作；row 是可变 Map，脚本里直接 put/赋值即可补充字段。 */
    public BrowserFlow each(Closure<?> action) {
        if (action == null) {
            throw new IllegalArgumentException("each 动作不能为空");
        }
        for (Map<String, String> row : rows) {
            action.call(row);
        }
        return this;
    }

    /** Java 侧使用的等价入口。 */
    public BrowserFlow each(Consumer<Map<String, String>> action) {
        if (action == null) {
            throw new IllegalArgumentException("each 动作不能为空");
        }
        for (Map<String, String> row : rows) {
            action.accept(row);
        }
        return this;
    }

    /** 已抽取的行数据副本。 */
    public List<Map<String, String>> rows() {
        List<Map<String, String>> copy = new ArrayList<>();
        for (Map<String, String> row : rows) {
            copy.add(new LinkedHashMap<>(row));
        }
        return copy;
    }

    /**
     * 结束流程并返回结果。不会关闭浏览器：浏览器由节点按 Profile 跨调用复用，
     * 只有异常、切换账号或节点显式调用 {@link #close()} 时才退出。
     */
    public Map<String, Object> end() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("code", "200");
        result.put("msg", "success");
        result.put("count", rows.size());
        result.put("rows", rows());
        return result;
    }

    /** 脚本主动登出/切换账号时使用：只关闭当前 Profile 的浏览器并返回结果。 */
    public Map<String, Object> close() {
        if (sessionManager != null) {
            sessionManager.closeBrowser(profileKey);
        }
        return end();
    }

    private BrowserFlow step(Consumer<BrowserPage> action) {
        browserAutomation.withSession(accountId, profileKey, session -> {
            action.accept(session.page());
            return null;
        });
        return this;
    }

    private BrowserFlow stepHuman(BiConsumer<BrowserPage, WebDriver> action) {
        browserAutomation.withSession(accountId, profileKey, session -> {
            action.accept(session.page(), session.rawDriver());
            return null;
        });
        return this;
    }

    // ------------------------------------------------------------------ 拟人化交互实现

    /** 滚动到元素并返回视口坐标系下的矩形（left, top, width, height），找不到返回 null。 */
    private static final String RECT_SCRIPT = """
            const list = document.querySelectorAll(arguments[0]);
            const index = arguments[1];
            let el = null;
            if (index < 0) {
              for (const candidate of list) {
                const style = window.getComputedStyle(candidate);
                const r = candidate.getBoundingClientRect();
                if (r.width > 0 && r.height > 0 && style.visibility !== 'hidden' && style.display !== 'none') {
                  el = candidate;
                  break;
                }
              }
            } else {
              el = list[index] || null;
            }
            if (!el) return null;
            el.scrollIntoView({block: 'center', inline: 'center', behavior: 'instant'});
            const r = el.getBoundingClientRect();
            if (r.width <= 0 || r.height <= 0) return null;
            return [r.left, r.top, r.width, r.height];
            """;

    private static Rect queryRect(BrowserPage page, String selector, int index) {
        Object raw = page.js(RECT_SCRIPT, selector, index);
        if (!(raw instanceof List<?> list) || list.size() < 4) {
            return null;
        }
        double left = ((Number) list.get(0)).doubleValue();
        double top = ((Number) list.get(1)).doubleValue();
        double width = ((Number) list.get(2)).doubleValue();
        double height = ((Number) list.get(3)).doubleValue();
        if (width <= 0 || height <= 0) {
            return null;
        }
        return new Rect(left, top, width, height);
    }

    private static Rect waitRect(BrowserPage page, String selector, int index) {
        long deadline = System.currentTimeMillis() + 10_000L;
        while (true) {
            Rect rect = queryRect(page, selector, index);
            if (rect != null) {
                return rect;
            }
            if (System.currentTimeMillis() >= deadline) {
                return null;
            }
            page.sleep(Duration.ofMillis(120));
        }
    }

    /** 点击点随机偏差：落在元素中心附近 25%~75% 区域，避开边缘误触。 */
    private static int[] pickClickPoint(Rect rect) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double ratioX = 0.5 + (random.nextDouble() - 0.5) * 0.55;
        double ratioY = 0.5 + (random.nextDouble() - 0.5) * 0.55;
        double x = rect.left + rect.width * ratioX;
        double y = rect.top + rect.height * ratioY;
        double padX = Math.min(2.0, rect.width / 4);
        double padY = Math.min(2.0, rect.height / 4);
        x = Math.max(rect.left + padX, Math.min(rect.left + rect.width - padX, x));
        y = Math.max(rect.top + padY, Math.min(rect.top + rect.height - padY, y));
        return new int[]{Math.max(0, (int) Math.round(x)), Math.max(0, (int) Math.round(y))};
    }

    /** 逐字符输入：随机按键间隔 + 偶发停顿 + 小概率打错再退格纠正。 */
    private void typeSlowly(BrowserPage page, String selector, String text) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int i = 0;
        boolean first = true;
        while (i < text.length()) {
            int codePoint = text.codePointAt(i);
            i += Character.charCount(codePoint);
            String ch = new String(Character.toChars(codePoint));
            boolean asciiAlnum = codePoint < 128 && Character.isLetterOrDigit(codePoint);

            if (asciiAlnum && random.nextDouble() < 0.03) {
                char wrong = neighborKey((char) codePoint, random);
                page.sleep(Duration.ofMillis(50 + random.nextInt(80)));
                page.appendText(selector, String.valueOf(wrong));
                page.sleep(Duration.ofMillis(70 + random.nextInt(120)));
                page.press(selector, "BACKSPACE");
                page.sleep(Duration.ofMillis(40 + random.nextInt(90)));
            }

            long delay = first ? 120 + random.nextInt(160) : 40 + random.nextInt(95);
            if (codePoint > 127) {
                delay += 20 + random.nextInt(60);
            }
            page.sleep(Duration.ofMillis(delay));
            page.appendText(selector, ch);
            first = false;

            if (random.nextDouble() < 0.06) {
                page.sleep(Duration.ofMillis(220 + random.nextInt(380)));
            } else if (codePoint == ' ' || codePoint == ',' || codePoint == '.' || codePoint == '\n') {
                page.sleep(Duration.ofMillis(90 + random.nextInt(200)));
            }
        }
    }

    private static char neighborKey(char ch, ThreadLocalRandom random) {
        int offset = random.nextBoolean() ? 1 : -1;
        if (Character.isDigit(ch)) {
            return (char) ('0' + Math.floorMod(Character.digit(ch, 10) + offset, 10));
        }
        if (Character.isUpperCase(ch)) {
            return (char) ('A' + Math.floorMod(ch - 'A' + offset, 26));
        }
        return (char) ('a' + Math.floorMod(ch - 'a' + offset, 26));
    }

    private record Rect(double left, double top, double width, double height) {
    }

    /**
     * 拟人化鼠标：当前位置 -> 目标点的三次贝塞尔轨迹（缓入缓出 + 横向弯曲 + 微抖），
     * 偶尔超调后回拉，落点停顿后按下/抬起。
     */
    private static final class HumanPointer {

        private double x = 360 + ThreadLocalRandom.current().nextInt(720);
        private double y = 220 + ThreadLocalRandom.current().nextInt(420);

        void click(BrowserPage page, WebDriver driver, int[] target) {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            int tx = target[0];
            int ty = target[1];
            List<int[]> path = bezierPath(tx, ty);

            PointerInput mouse = new PointerInput(PointerInput.Kind.MOUSE, "hunting-mouse");
            Sequence sequence = new Sequence(mouse, 1);
            for (int[] point : path) {
                int duration = 6 + random.nextInt(11);
                sequence.addAction(mouse.createPointerMove(Duration.ofMillis(duration),
                        PointerInput.Origin.viewport(), point[0], point[1]));
            }
            // 悬停一下再落手
            sequence.addAction(new Pause(mouse, Duration.ofMillis(35 + random.nextInt(90))));
            // 落点微颤：先偏 1px 再回到精确目标
            int jitterX = Math.max(0, tx + random.nextInt(-1, 2));
            int jitterY = Math.max(0, ty + random.nextInt(-1, 2));
            sequence.addAction(mouse.createPointerMove(Duration.ofMillis(16 + random.nextInt(16)),
                    PointerInput.Origin.viewport(), jitterX, jitterY));
            sequence.addAction(mouse.createPointerMove(Duration.ofMillis(20 + random.nextInt(16)),
                    PointerInput.Origin.viewport(), tx, ty));
            sequence.addAction(new Pause(mouse, Duration.ofMillis(15 + random.nextInt(35))));
            sequence.addAction(mouse.createPointerDown(PointerInput.MouseButton.LEFT.asArg()));
            sequence.addAction(new Pause(mouse, Duration.ofMillis(45 + random.nextInt(95))));
            sequence.addAction(mouse.createPointerUp(PointerInput.MouseButton.LEFT.asArg()));

            if (!(driver instanceof Interactive interactive)) {
                throw new IllegalStateException("当前 WebDriver 不支持原生指针动作");
            }
            interactive.perform(List.of(sequence));
            x = tx;
            y = ty;
            page.sleep(Duration.ofMillis(20 + random.nextInt(60)));
        }

        private List<int[]> bezierPath(int tx, int ty) {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            double dx = tx - x;
            double dy = ty - y;
            double distance = Math.hypot(dx, dy);
            double ux = distance < 1 ? 1 : dx / distance;
            double uy = distance < 1 ? 0 : dy / distance;
            double perpX = -uy;
            double perpY = ux;

            // 两个控制点：沿行进方向按随机比例分布，并沿法线方向随机偏移形成弧线
            double c1 = 0.15 + random.nextDouble() * 0.2;
            double c2 = 0.6 + random.nextDouble() * 0.22;
            double amp1 = Math.min(distance * 0.35, 150) * (random.nextDouble() - 0.5) * 2;
            double amp2 = Math.min(distance * 0.22, 90) * (random.nextDouble() - 0.5) * 2;
            double p1x = x + dx * c1 + perpX * amp1;
            double p1y = y + dy * c1 + perpY * amp1;
            double p2x = x + dx * c2 + perpX * amp2;
            double p2y = y + dy * c2 + perpY * amp2;

            int steps = (int) Math.max(12, Math.min(40, 12 + distance / 55 + random.nextInt(8)));
            List<int[]> points = new ArrayList<>(steps + 4);
            for (int i = 1; i <= steps; i++) {
                double t = i == steps ? 1.0 : easeInOutCubic(i / (double) steps);
                double mt = 1 - t;
                double bx = mt * mt * mt * x + 3 * mt * mt * t * p1x + 3 * mt * t * t * p2x + t * t * t * tx;
                double by = mt * mt * mt * y + 3 * mt * mt * t * p1y + 3 * mt * t * t * p2y + t * t * t * ty;
                if (i < steps) {
                    double jitter = distance > 40 ? 0.8 : 0.4;
                    bx += (random.nextDouble() - 0.5) * 2 * jitter;
                    by += (random.nextDouble() - 0.5) * 2 * jitter;
                }
                addPoint(points, i == steps ? tx : (int) Math.round(bx), i == steps ? ty : (int) Math.round(by));
            }

            // 偶尔超调再回拉，模拟手部过冲修正
            if (random.nextDouble() < 0.35 && distance > 30) {
                int overshoot = 2 + random.nextInt(6);
                int ox = (int) Math.round(tx + ux * overshoot) + random.nextInt(-1, 2);
                int oy = (int) Math.round(ty + uy * overshoot) + random.nextInt(-1, 2);
                addPoint(points, ox, oy);
                addPoint(points, (int) Math.round(tx - ux * (1 + random.nextInt(2))),
                        (int) Math.round(ty - uy * (1 + random.nextInt(2))));
                addPoint(points, tx, ty);
            }
            return points;
        }

        private static void addPoint(List<int[]> points, int px, int py) {
            int sx = Math.max(0, px);
            int sy = Math.max(0, py);
            if (points.isEmpty()) {
                points.add(new int[]{sx, sy});
                return;
            }
            int[] last = points.get(points.size() - 1);
            if (last[0] != sx || last[1] != sy) {
                points.add(new int[]{sx, sy});
            }
        }

        private static double easeInOutCubic(double t) {
            return t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
        }
    }

    private static String readField(PageElement item, String expression) {
        String expr = expression == null ? "" : expression.trim();
        String attribute = null;
        int at = expr.indexOf('@');
        if (at >= 0) {
            attribute = expr.substring(at + 1).trim();
            expr = expr.substring(0, at).trim();
        }
        PageElement target = item;
        if (!expr.isEmpty() && !".".equals(expr)) {
            List<PageElement> children = item.findAll(expr);
            if (children.isEmpty()) {
                return "";
            }
            target = children.get(0);
        }
        String value = attribute == null ? target.text() : target.attribute(attribute);
        return value == null ? "" : value.trim();
    }

    private static String require(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " 不能为空");
        }
        return value.trim();
    }
}
