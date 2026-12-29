package com.rfkj.huntingnode.runtime.operate;

import com.rfkj.huntingnode.cdpsdk.CdpException;
import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 元素截图：按元素 CSS 尺寸逐屏抓整视口、剔除固定浮层遮挡后裁剪拼成一张 PNG。
 *
 * <p>为什么不直接用 {@code Page.captureScreenshot} 的 clip：clip 在页面存在缩放（DPR ≠ 1）
 * 或使用 captureBeyondViewport 时会出现坐标偏移（实测 51job 简历页整体左移一个 padding），
 * 且超出视口部分需要靠 captureBeyondViewport 重排页面。这里只抓整视口截图再裁剪拼接：</p>
 * <ol>
 *   <li>临时隐藏滚动条，避免滚动前后布局宽度跳动；</li>
 *   <li>按视口步进滚动，每屏抓一张整视口截图；</li>
 *   <li>每屏动态测量遮挡元素的 fixed/sticky 浮层（如吸顶头部）最大底部，只取浮层以下、
 *       且不与上一片重叠的页面区间，避免拼缝处出现导航条或内容被盖；</li>
 *   <li>用 ImageIO 按 CSS 尺寸裁剪每片并纵向拼成最终 PNG；结束后恢复原滚动位置。</li>
 * </ol>
 *
 * <p>局限：元素被自身或祖先的 overflow 裁剪、且内部滚动容器不在页面滚动链上时，
 * 只能截到当前可见部分（与旧实现一致）。</p>
 */
final class ElementCapture {

    private static final Logger log = LoggerFactory.getLogger(ElementCapture.class);

    /** 元素截图用：隐藏滚动条，避免滚动出现/消失时布局宽度跳动导致切片横向错位。 */
    private static final String CAPTURE_HIDE_SCROLLBAR_ID = "__hunting_capture_hide_scrollbar";

    /** 元素截图用：元素文档坐标（视口坐标 + 滚动偏移）与文档/视口尺寸。 */
    private static final String CAPTURE_GEOMETRY_FN = """
            function () {
              var r = this.getBoundingClientRect();
              var se = document.scrollingElement || document.documentElement;
              return { x: r.left + (window.scrollX || 0), y: r.top + (window.scrollY || 0),
                       w: r.width, h: r.height,
                       vw: window.innerWidth || document.documentElement.clientWidth || 1280,
                       vh: window.innerHeight || document.documentElement.clientHeight || 720,
                       docH: Math.max(se ? se.scrollHeight : 0, document.body ? document.body.scrollHeight : 0) };
            }
            """;

    /**
     * 元素截图用：当前滚动位置与遮挡容器的 fixed/sticky 元素最大底部（CSS 像素）。
     * 只统计横向与元素有交叠、且当前在视口内可见的固定层，避免把右侧浮钮/底部条误算进来。
     */
    private static final String CAPTURE_SLICE_STATE_FN = """
            function () {
              var er = this.getBoundingClientRect();
              var overlayBottom = 0;
              var all = document.querySelectorAll('*');
              for (var i = 0; i < all.length; i++) {
                var e = all[i];
                var st = window.getComputedStyle(e);
                if (!st || (st.position !== 'fixed' && st.position !== 'sticky')) continue;
                var r = e.getBoundingClientRect();
                if (r.width === 0 || r.height === 0) continue;
                if (r.right <= er.left + 20 || r.left >= er.right - 20) continue;
                if (r.bottom <= 0 || r.top >= window.innerHeight) continue;
                if (st.visibility === 'hidden' || st.display === 'none' || parseFloat(st.opacity) === 0) continue;
                if (r.bottom > overlayBottom) overlayBottom = r.bottom;
              }
              return { scrollY: window.scrollY || 0,
                       vw: window.innerWidth || document.documentElement.clientWidth || 1280,
                       vh: window.innerHeight || document.documentElement.clientHeight || 720,
                       overlayBottom: Math.ceil(overlayBottom) };
            }
            """;

    /** 截图切片稳定等待：滚动后等吸顶/懒加载布局落定再抓帧。 */
    private static final long CAPTURE_SETTLE_MS = 350;

    /** 单个截图切片：一张整视口 PNG 及其负责的页面纵向区间（CSS 像素）。 */
    private record CaptureSlice(byte[] png, double scrollY, double vw, double vh,
                                double bandStart, double bandEnd) {
    }

    private ElementCapture() {
    }

    /**
     * 滚动拼接元素截图：元素文档坐标 → 逐屏抓图 → 剔除固定浮层遮挡 → 按 CSS 矩形裁剪拼接。
     * 全过程临时隐藏滚动条并恢复原滚动位置。
     */
    static byte[] capture(ChromeBrowser p, String selector, String objectId) {
        double[] originalScroll = scrollOffsetOf(p);
        boolean injected = false;
        try {
            Object injectedRaw = p.evaluateValue("(function () {"
                    + " if (document.getElementById('" + CAPTURE_HIDE_SCROLLBAR_ID + "')) return false;"
                    + " var s = document.createElement('style');"
                    + " s.id = '" + CAPTURE_HIDE_SCROLLBAR_ID + "';"
                    + " s.textContent = 'html::-webkit-scrollbar{display:none!important}';"
                    + " (document.head || document.documentElement).appendChild(s);"
                    + " return true; })()");
            injected = Boolean.TRUE.equals(injectedRaw);
            if (injected) {
                OperateSupport.sleep(150);
            }

            Map<?, ?> geometry = OperateSupport.asMap(
                    p.callFunction(objectId, CAPTURE_GEOMETRY_FN), "读取元素几何信息失败");
            double x = OperateSupport.num(geometry.get("x"));
            double y = OperateSupport.num(geometry.get("y"));
            double w = OperateSupport.num(geometry.get("w"));
            double h = OperateSupport.num(geometry.get("h"));
            double vh = Math.max(1, OperateSupport.num(geometry.get("vh")));
            double docH = OperateSupport.num(geometry.get("docH"));
            if (w <= 0 || h <= 0) {
                throw new CdpException("元素尺寸为 0，无法截图: width=" + w + ", height=" + h);
            }
            double top = Math.max(0, Math.floor(y));
            double bottom = Math.ceil(y + h);
            double maxScroll = Math.max(0, docH - vh);

            // 先把元素顶部放到视口上部（留 200px 余量），若被吸顶浮层盖住再往回退
            double scroll = OperateSupport.clamp(top - 200, 0, maxScroll);
            scrollPageTo(p, scroll);
            OperateSupport.sleep(CAPTURE_SETTLE_MS);
            Map<?, ?> state = OperateSupport.asMap(
                    p.callFunction(objectId, CAPTURE_SLICE_STATE_FN), "读取遮挡信息失败");
            for (int adjust = 0; adjust < 3; adjust++) {
                double overlay = OperateSupport.num(state.get("overlayBottom"));
                double currentScroll = OperateSupport.num(state.get("scrollY"));
                if (overlay <= 0 || top - currentScroll >= overlay + 2) break;
                double next = OperateSupport.clamp(
                        currentScroll - (overlay + 2 - (top - currentScroll)), 0, maxScroll);
                if (next >= currentScroll - 0.5) break;
                scrollPageTo(p, next);
                OperateSupport.sleep(CAPTURE_SETTLE_MS);
                state = OperateSupport.asMap(
                        p.callFunction(objectId, CAPTURE_SLICE_STATE_FN), "读取遮挡信息失败");
            }

            List<CaptureSlice> slices = new ArrayList<>();
            double covered = 0;
            for (int index = 0; index < 40; index++) {
                state = OperateSupport.asMap(
                        p.callFunction(objectId, CAPTURE_SLICE_STATE_FN), "读取遮挡信息失败");
                double currentScroll = OperateSupport.num(state.get("scrollY"));
                double vw = Math.max(1, OperateSupport.num(state.get("vw")));
                double currentVh = Math.max(1, OperateSupport.num(state.get("vh")));
                double overlay = OperateSupport.num(state.get("overlayBottom"));
                byte[] png = p.screenshot();

                double bandStart = index == 0 ? top : Math.max(top, Math.max(covered, currentScroll + overlay + 2));
                double bandEnd = Math.min(bottom, currentScroll + currentVh);
                if (bandStart > covered + 0.5 && index > 0) {
                    log.warn("元素截图切片存在间隙: selector={}, covered={}, bandStart={}（浮层高度变化）",
                            selector, covered, bandStart);
                }
                if (bandEnd > bandStart + 0.5) {
                    slices.add(new CaptureSlice(png, currentScroll, vw, currentVh, bandStart, bandEnd));
                    covered = Math.max(covered, bandEnd);
                } else {
                    log.debug("元素截图切片无有效区域: scroll={}, overlay={}, band=[{}, {}]",
                            currentScroll, overlay, bandStart, bandEnd);
                }
                if (covered >= bottom - 0.5) {
                    break;
                }
                if (currentScroll >= maxScroll - 0.5) {
                    log.warn("元素截图已滚到底仍有未覆盖区域（元素可能被内部滚动容器裁剪）: covered={}, bottom={}",
                            covered, bottom);
                    break;
                }
                // 下一屏滚动到"本片已覆盖位置 - 浮层高度"：刚好把新视口可用区域顶到 covered，不重不漏
                double nextScroll = Math.floor(covered - overlay - 2);
                if (nextScroll <= currentScroll + 1) {
                    nextScroll = Math.min(maxScroll, currentScroll + Math.max(200, currentVh - overlay - 10));
                }
                scrollPageTo(p, Math.min(maxScroll, nextScroll));
                OperateSupport.sleep(CAPTURE_SETTLE_MS);
            }
            if (slices.isEmpty()) {
                throw new CdpException("元素截图未采集到有效切片");
            }
            return stitchSlices(slices, x, top, w, bottom);
        } finally {
            try {
                if (injected) {
                    p.evaluateValue("(function () {"
                            + " var s = document.getElementById('" + CAPTURE_HIDE_SCROLLBAR_ID + "');"
                            + " if (s && s.parentNode) s.parentNode.removeChild(s);"
                            + " return true; })()");
                }
                scrollPageTo(p, originalScroll[0], originalScroll[1]);
            } catch (RuntimeException e) {
                log.debug("恢复滚动位置/移除截图样式失败: {}", e.getMessage());
            }
        }
    }

    /**
     * 页面当前滚动偏移（CSS 像素），用于把视口坐标换算成文档坐标。
     * 读不到时按 0 处理：未滚动的页面本来就是 0，截图区域不会因此错位。
     */
    private static double[] scrollOffsetOf(ChromeBrowser p) {
        try {
            Object raw = p.evaluateValue("({x: window.scrollX || 0, y: window.scrollY || 0})");
            if (raw instanceof Map<?, ?> map) {
                return new double[]{OperateSupport.num(map.get("x")), OperateSupport.num(map.get("y"))};
            }
        } catch (RuntimeException e) {
            log.debug("读取页面滚动偏移失败，按 0 处理: {}", e.getMessage());
        }
        return new double[]{0, 0};
    }

    /** 瞬时滚动到页面指定纵坐标（禁用平滑滚动，保证截图位置可控）。 */
    private static void scrollPageTo(ChromeBrowser p, double top) {
        scrollPageTo(p, 0, top);
    }

    /** 瞬时滚动到页面指定坐标（禁用平滑滚动，保证截图位置可控）。 */
    private static void scrollPageTo(ChromeBrowser p, double left, double top) {
        p.evaluateValue("(function () {"
                + " window.scrollTo({ top: " + OperateSupport.jsNumber(Math.max(0, top))
                + ", left: " + OperateSupport.jsNumber(Math.max(0, left)) + ", behavior: 'instant' });"
                + " return window.scrollY || 0; })()");
    }

    /** 裁剪各切片并按页面纵向坐标拼成最终 PNG；输出像素比例 = 截图像素 / CSS 像素。 */
    private static byte[] stitchSlices(List<CaptureSlice> slices, double x, double top, double w, double bottom) {
        try {
            BufferedImage first = ImageIO.read(new ByteArrayInputStream(slices.get(0).png()));
            if (first == null) {
                throw new CdpException("截图数据无法解码为 PNG");
            }
            double scale = first.getWidth() / slices.get(0).vw();
            int canvasWidth = Math.max(1, (int) Math.round(w * scale));
            int canvasHeight = Math.max(1, (int) Math.round((bottom - top) * scale));
            BufferedImage canvas = new BufferedImage(canvasWidth, canvasHeight, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = canvas.createGraphics();
            try {
                g.setColor(Color.WHITE);
                g.fillRect(0, 0, canvasWidth, canvasHeight);
                for (int i = 0; i < slices.size(); i++) {
                    CaptureSlice slice = slices.get(i);
                    BufferedImage img = i == 0 ? first : ImageIO.read(new ByteArrayInputStream(slice.png()));
                    if (img == null) {
                        continue;
                    }
                    double k = img.getWidth() / slice.vw();
                    int srcLeft = OperateSupport.clampInt((int) Math.round(x * k), 0, img.getWidth());
                    int srcRight = OperateSupport.clampInt((int) Math.round((x + w) * k), 0, img.getWidth());
                    int srcTop = OperateSupport.clampInt(
                            (int) Math.round((slice.bandStart - slice.scrollY) * k), 0, img.getHeight());
                    int srcBottom = OperateSupport.clampInt(
                            (int) Math.round((slice.bandEnd - slice.scrollY) * k), 0, img.getHeight());
                    if (srcRight <= srcLeft || srcBottom <= srcTop) {
                        continue;
                    }
                    int dstTop = (int) Math.round((slice.bandStart - top) * scale);
                    int dstBottom = (int) Math.round((slice.bandEnd - top) * scale);
                    g.drawImage(img, 0, dstTop, canvasWidth, dstBottom,
                            srcLeft, srcTop, srcRight, srcBottom, null);
                }
            } finally {
                g.dispose();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(canvas, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new CdpException("元素截图拼接失败: " + e.getMessage(), e);
        }
    }
}
