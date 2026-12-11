/**
 * 应用上下文与页面注入数据。
 *
 * layout.html 内联：
 *   window.__CTX__   —— 上下文路径，例如部署在 /api 时为 '/api/'。
 *   window.__PAGE__  —— { user, title, menu } 服务端渲染的页面元信息。
 */
const CTX = (window.__CTX__ || '/').replace(/\/+$/, '');

/** 拼接带上下文路径的地址。 */
export function url(path) {
    return path ? CTX + path : CTX;
}

/** 当前页面元信息（由 Thymeleaf 注入）。 */
export function pageInfo() {
    return window.__PAGE__ || {};
}

/** 页面私有数据（如仪表盘统计），由各页模板内联。 */
export function pageData() {
    return window.__PAGE_DATA__ || {};
}
