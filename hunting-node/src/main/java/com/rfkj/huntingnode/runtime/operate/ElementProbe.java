package com.rfkj.huntingnode.runtime.operate;

import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * 元素可见性探测与轮询：统一"可见"的判定口径（尺寸非 0 且非 hidden/display:none）。
 */
final class ElementProbe {

    private static final Logger log = LoggerFactory.getLogger(ElementProbe.class);

    /** 在页面内查找第一个可见元素，返回元素或 null。 */
    private static final String FIND_VISIBLE_FN = """
            function (selector) {
              var list = document.querySelectorAll(selector);
              for (var i = 0; i < list.length; i++) {
                var el = list[i];
                var rect = el.getBoundingClientRect();
                if (rect.width <= 0 || rect.height <= 0) continue;
                var style = window.getComputedStyle(el);
                if (!style || style.visibility === 'hidden' || style.display === 'none') continue;
                return el;
              }
              return null;
            }
            """;

    private ElementProbe() {
    }

    /** 单次可见性探测：不等待、不打告警日志，读取失败视为不可见。 */
    static boolean visibleNow(ChromeBrowser p, String selector) {
        try {
            String objectId = p.evaluateObjectId("(" + FIND_VISIBLE_FN + ")(" + OperateSupport.jsString(selector) + ")");
            if (objectId == null) return false;
            p.releaseObject(objectId);
            return true;
        } catch (RuntimeException e) {
            log.debug("元素可见性探测失败: selector={}, error={}", selector, e.getMessage());
            return false;
        }
    }

    /**
     * 轮询匹配元素，返回第一个可见元素的对象 ID（避免首个匹配隐藏、后续匹配可见时一直等到超时）。
     * 每轮通过 page 供应商取当前页，句柄失效等异常按未命中继续轮询。
     */
    static String findVisibleObjectId(Supplier<ChromeBrowser> page, String selector, long timeoutSeconds) {
        OperateSupport.requireSelector(selector);
        OperateSupport.requireTimeout(timeoutSeconds);
        String expr = "(" + FIND_VISIBLE_FN + ")(" + OperateSupport.jsString(selector) + ")";
        long deadline = System.nanoTime() + Duration.ofSeconds(timeoutSeconds).toNanos();
        while (true) {
            try {
                String objectId = page.get().evaluateObjectId(expr);
                if (objectId != null) return objectId;
            } catch (RuntimeException e) {
                // 页面跳转/执行上下文销毁等，继续轮询
                log.debug("查找元素失败: selector={}, error={}", selector, e.getMessage());
            }
            if (System.nanoTime() >= deadline) {
                return null;
            }
            OperateSupport.sleep(OperateSupport.POLL_INTERVAL_MS);
        }
    }
}
