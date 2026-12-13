/**
 * 侧边导航配置：唯一的菜单数据源，布局与高亮逻辑共用。
 */
import { url } from '../core/context.js';

export const NAV_ITEMS = [
    { key: 'dashboard', path: '/admin/dashboard', label: '仪表盘' },
    { key: 'tasks', path: '/admin/tasks', label: '任务管理' },
    { key: 'candidates', path: '/admin/candidates', label: '候选人' },
    { key: 'accounts', path: '/admin/accounts', label: '账号管理' },
    { key: 'channels', path: '/admin/channels', label: '渠道管理' },
    { key: 'edge-nodes', path: '/admin/edge-nodes', label: '边缘节点' },
    { key: 'users', path: '/admin/users', label: '用户管理' },
    { key: 'groovy-scripts', path: '/admin/groovy-scripts', label: 'Groovy 脚本' },
    { key: 'scheduled-tasks', path: '/admin/scheduled-tasks', label: '定时任务' }
];

/** 按当前地址推断菜单 key（模板未注入 activeMenu 时的兜底）。 */
export function activeMenuFromPath(pathname) {
    let path = pathname || location.pathname;
    if (path === url('/admin') || path === url('/admin/')) {
        return 'dashboard';
    }
    const hit = NAV_ITEMS.find(function (item) {
        return path === url(item.path) || path.startsWith(url(item.path) + '/');
    });
    return hit ? hit.key : '';
}

/** 按 key 查菜单项。 */
export function navItemOf(key) {
    return NAV_ITEMS.find(function (item) {
        return item.key === key;
    }) || null;
}

/** 按 key 查页面标题。 */
export function pageTitleOf(key) {
    const item = navItemOf(key);
    return item ? item.label : '';
}
