/**
 * 全局提示桥：antd 的 message/modal 必须在 <App> 上下文中通过 useApp 使用。
 * AdminLayout 挂载时把实例注册进来，非组件代码（如 Hook/工具层）即可调用。
 */
let appApi = null;

/** 由 AdminLayout 注入 { message, modal }。 */
export function registerAppApi(api) {
    appApi = api;
}

function fallback(kind, args) {
    console.log('[toast:' + kind + ']', args);
}

/** 轻提示：toast('保存成功', 'success') */
export function toast(content, type) {
    const kind = type || 'info';
    if (appApi && appApi.message) {
        const fn = appApi.message[kind] || appApi.message.info;
        fn(content);
    } else {
        fallback(kind, content);
    }
}

/** 确认弹窗（Promise<boolean> 风格由调用方在 onOk 中处理）。 */
export function confirmDialog(options) {
    if (appApi && appApi.modal) {
        appApi.modal.confirm(options);
        return;
    }
    if (window.confirm(options.content || options.title || '确认执行该操作吗？') && options.onOk) {
        options.onOk();
    }
}
