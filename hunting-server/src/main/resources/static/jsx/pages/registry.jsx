/**
 * 页面注册表：菜单 key → 动态加载的页面模块。
 * 页面模块位于 /jsx/pages/{key}.page.jsx，default export 形如 { render: () => ReactNode }。
 * 动态加载使首次进入某页时才 fetch + Babel 编译对应模块，之后命中 loader 缓存。
 */
import { activeMenuFromPath } from '../layout/menu.js';

/** URL → 页面 key（未知路径返回 null，由调用方回退 dashboard）。 */
export function pageKeyFromPath(pathname) {
    return activeMenuFromPath(pathname) || null;
}

/** 动态加载页面模块。 */
export function loadPage(key) {
    return window.__jsxLoad('/jsx/pages/' + key + '.page.jsx');
}
