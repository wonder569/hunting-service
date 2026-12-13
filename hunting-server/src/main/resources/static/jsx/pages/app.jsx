/**
 * SPA 统一入口：按 URL 挂载 AdminLayout 与当前页面。
 * 菜单点击 → onNavigate → pushState + 切换页面组件（内容区局部刷新，不整页重载）；
 * 浏览器前进/后退 → popstate → 重新按 URL 定位页面。
 * 页面模块按需动态加载：/jsx/pages/{key}.page.jsx。
 */
import AdminLayout from '../layout/AdminLayout.jsx';
import { pageKeyFromPath, loadPage } from './registry.jsx';
import { navItemOf } from '../layout/menu.js';
import { url } from '../core/context.js';
import { Alert, Spin } from 'antd';

const { useState, useEffect, useCallback } = React;

function App() {
    const [pageKey, setPageKey] = useState(pageKeyFromPath() || 'dashboard');
    const [page, setPage] = useState(null);
    const [error, setError] = useState('');

    // 按需加载当前页面模块
    useEffect(function () {
        let alive = true;
        setPage(null);
        setError('');
        loadPage(pageKey).then(function (mod) {
            if (!alive) {
                return;
            }
            const definition = mod && mod.exports && mod.exports.default;
            if (!definition || typeof definition.render !== 'function') {
                setError('页面模块缺少 default render：' + pageKey);
                return;
            }
            setPage(definition);
            document.title = pageTitleSafe(pageKey) + ' - 中后台模板管理系统';
        }).catch(function (e) {
            if (alive) {
                setError(String((e && e.message) || e));
            }
        });
        return function () { alive = false; };
    }, [pageKey]);

    // 浏览器前进 / 后退
    useEffect(function () {
        const onPop = function () {
            setPageKey(pageKeyFromPath() || 'dashboard');
        };
        window.addEventListener('popstate', onPop);
        return function () {
            window.removeEventListener('popstate', onPop);
        };
    }, []);

    // 菜单导航：只切内容区 + pushState
    const navigate = useCallback(function (key) {
        if (!key || key === pageKey) {
            return;
        }
        const item = navItemOf(key);
        if (item) {
            history.pushState({}, '', url(item.path));
            setPageKey(key);
        }
    }, [pageKey]);

    let content;
    if (error) {
        content = <Alert type="error" showIcon className="app-form-error" message="页面加载失败" description={error} />;
    } else if (!page) {
        content = <div className="app-page-loading"><Spin size="large" /></div>;
    } else {
        content = page.render();
    }

    return <AdminLayout pageKey={pageKey} onNavigate={navigate}>{content}</AdminLayout>;
}

function pageTitleSafe(key) {
    const item = navItemOf(key);
    return item ? item.label : '';
}

ReactDOM.createRoot(document.getElementById('root')).render(<App />);
