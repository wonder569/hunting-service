package com.rfkj.huntingnode.runtime.operate;

import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;

/**
 * DOM 探针（供 AI 观察页面）：注入页面的只读 JS 脚本与调用包装，
 * 返回精简 DOM 树、匹配元素列表与命中测试结果。
 */
final class DomInspector {

    private DomInspector() {
    }

    /**
     * 命中测试：返回视口坐标 (x, y) 处的最顶层元素描述 + 祖先链（每层 tag/id/class/text 摘要）。
     * 用于定位“某个可见位置到底是什么元素、能点什么”。
     */
    private static final String INSPECT_AT_FN = """
            function (x, y, maxText) {
              var el = document.elementFromPoint(x, y);
              if (!el) return null;
              function brief(node) {
                if (!node || node.nodeType !== 1) return null;
                var text = (node.innerText !== undefined ? node.innerText : (node.textContent || '')).replace(/\\s+/g, ' ').trim();
                if (text.length > maxText) text = text.slice(0, maxText) + '…';
                return { tag: String(node.tagName).toLowerCase(), id: node.id || null,
                         className: (node.getAttribute && node.getAttribute('class')) || null, text: text || null };
              }
              var chain = [];
              var cur = el;
              while (cur && cur.nodeType === 1 && chain.length < 12) { chain.push(brief(cur)); cur = cur.parentElement; }
              var rect = el.getBoundingClientRect();
              return { hit: brief(el), ancestors: chain, x: x, y: y,
                       rect: { x: Math.round(rect.left), y: Math.round(rect.top), w: Math.round(rect.width), h: Math.round(rect.height) } };
            }
            """;

    /** DOM 探针属性白名单（JS 数组字面量）：query 复用；与 DOM_SNAPSHOT_FN 内的 KEEP_ATTRS 保持一致。 */
    private static final String KEEP_ATTRS_JS = "['id', 'class', 'href', 'src', 'value', 'type', 'name', 'placeholder', 'role', 'aria-label', 'title', 'alt']";

    /** 精简 DOM 树：剪除无语义元素与注释，属性白名单，只保留可见/交互元素，控制输出体积。 */
    private static final String DOM_SNAPSHOT_FN = """
            function (rootSelector, maxDepth, maxText, maxNodes) {
              // 无语义、无参考价值的元素：整棵剪掉（不遍历其子树）
              var SKIP = { SCRIPT:1, STYLE:1, NOSCRIPT:1, TEMPLATE:1, IMG:1, SVG:1, CANVAS:1, VIDEO:1, AUDIO:1, PICTURE:1, IFRAME:1, HEAD:1, LINK:1, META:1, BR:1, HR:1 };
              // 交互元素：深度超出 maxDepth 后仍继续下沉
              var INTERACTIVE = { A:1, BUTTON:1, INPUT:1, TEXTAREA:1, SELECT:1, OPTION:1, LABEL:1, FORM:1 };
              // 属性白名单：仅保留定位/语义关键属性，丢弃 data-* 等动态数据
              var KEEP_ATTRS = { role:1, 'class':1, id:1, name:1, type:1, value:1, placeholder:1,
                                 href:1, src:1, alt:1, title:1, 'aria-label':1 };
              var root = document.body;
              if (rootSelector) { var m = document.querySelector(rootSelector); if (m) root = m; }
              var count = 0;
              function visible(el) {
                if (!el || el.nodeType !== 1) return false;
                var r = el.getBoundingClientRect();
                if (r.width <= 0 || r.height <= 0) return false;
                var s = el.ownerDocument && el.ownerDocument.defaultView ? el.ownerDocument.defaultView.getComputedStyle(el) : null;
                return !s || (s.visibility !== 'hidden' && s.display !== 'none');
              }
              function collectAttrs(el) {
                var out = {};
                if (!el.attributes) return out;
                for (var i = 0; i < el.attributes.length; i++) {
                  var a = el.attributes[i];
                  var k = a.name;
                  if (!KEEP_ATTRS[k]) continue;
                  var v = a.value;
                  if (v != null && v !== '') out[k] = String(v).slice(0, 120);
                }
                // input/textarea 的当前值单独补进 value，避免漏掉用户输入态
                var tag = String(el.tagName).toLowerCase();
                if ((tag === 'input' || tag === 'textarea') && el.value != null && el.value !== '') {
                  out.value = String(el.value).slice(0, 120);
                }
                return out;
              }
              function walk(node, depth, out) {
                if (!node || count >= maxNodes) return;
                if (node.nodeType !== 1) return;   // 过滤注释(8)、文本(3)等非元素节点
                var el = node;
                var upperTag = String(el.tagName || '').toUpperCase();
                if (SKIP[upperTag]) return null;   // 剪除无语义元素及其整棵子树
                var tag = upperTag.toLowerCase();
                if (!visible(el)) return null;     // 不可见元素：整棵剪掉，不再下钻其子树
                var isInteractive = !!INTERACTIVE[upperTag] || !!el.getAttribute('role')
                    || el.getAttribute('tabindex') != null;
                var keep = depth <= maxDepth || isInteractive;
                var nodeInfo = null;
                if (keep) {
                  count++;
                  var text = '';
                  var childEls = el.children ? el.children.length : 0;
                  var directText = '';
                  for (var k = 0; k < el.childNodes.length; k++) { var n = el.childNodes[k]; if (n.nodeType === 3) directText += n.nodeValue; }
                  if (childEls === 0 || upperTag === 'A' || upperTag === 'BUTTON') {
                    text = (el.innerText !== undefined ? el.innerText : (el.textContent || '')).replace(/\\s+/g, ' ').trim();
                  } else {
                    text = directText.replace(/\\s+/g, ' ').trim();
                  }
                  if (text.length > maxText) text = text.slice(0, maxText) + '…';
                  var r = el.getBoundingClientRect();
                  nodeInfo = { tag: tag, id: el.id || null, className: (el.getAttribute && el.getAttribute('class')) || null,
                               text: text || null,
                               attrs: collectAttrs(el),
                               rect: { x: Math.round(r.left), y: Math.round(r.top), w: Math.round(r.width), h: Math.round(r.height) },
                               children: [] };
                }
                if (depth < maxDepth || isInteractive) {
                  for (var j = 0; j < el.children.length; j++) {
                    var child = walk(el.children[j], depth + 1, nodeInfo && nodeInfo.children ? nodeInfo.children : null);
                    if (child && !nodeInfo) { out.push(child); } else if (child && nodeInfo) { nodeInfo.children.push(child); }
                  }
                }
                return nodeInfo;
              }
              var top = [];
              for (var i = 0; i < root.children.length; i++) { var c = walk(root.children[i], 0, top); if (c) top.push(c); }
              return { url: location.href, title: document.title, truncated: count >= maxNodes, nodes: top };
            }
            """;

    /** DOM 探针：返回页面的精简 DOM 树（剪除无语义元素，只保留可见与交互元素），供 AI 理解页面结构后编写选择器。 */
    static Object snapshot(ChromeBrowser p, String selector, int maxDepth, int maxText, int maxNodes) {
        return p.evaluateValue("(" + DOM_SNAPSHOT_FN + ")(" + OperateSupport.jsString(selector)
                + ", " + maxDepth + ", " + maxText + ", " + maxNodes + ")");
    }

    /** DOM 探针：返回匹配选择器的所有可见元素描述列表（无匹配时为空列表）。 */
    static Object query(ChromeBrowser p, String selector) {
        return p.evaluateValue("(function (sel, maxText) {"
                + " var list = document.querySelectorAll(sel); var out = [];"
                + " for (var i = 0; i < list.length && out.length < 50; i++) {"
                + "   var el = list[i]; var r = el.getBoundingClientRect();"
                + "   var s = el.ownerDocument && el.ownerDocument.defaultView ? el.ownerDocument.defaultView.getComputedStyle(el) : null;"
                + "   if (!(r.width > 0 && r.height > 0 && s && s.visibility !== 'hidden' && s.display !== 'none')) continue;"
                + "   var text = (el.innerText !== undefined ? el.innerText : (el.textContent || '')).replace(/\\s+/g, ' ').trim();"
                + "   if (text.length > maxText) text = text.slice(0, maxText) + '…';"
                + "   var attrs = {};"
                + "   " + KEEP_ATTRS_JS + ".forEach(function (k) {"
                + "     var v = el.getAttribute(k); if (v != null && v !== '') attrs[k] = String(v).slice(0, 120);"
                + "   });"
                + "   out.push({ index: i, tag: String(el.tagName).toLowerCase(), id: el.id || null, className: attrs['class'] || null,"
                + "     text: text || null, attrs: attrs,"
                + "     rect: { x: Math.round(r.left), y: Math.round(r.top), w: Math.round(r.width), h: Math.round(r.height) } });"
                + " }"
                + " return out; })(" + OperateSupport.jsString(selector) + ", 60)");
    }

    /** DOM 探针：命中测试——返回视口坐标 (x, y) 处最顶层元素描述与祖先链。 */
    static Object inspectAt(ChromeBrowser p, double x, double y) {
        return p.evaluateValue("(" + INSPECT_AT_FN + ")(" + x + ", " + y + ", 60)");
    }
}
