import $ from 'jquery';
import { url } from './context.js';
import { toast } from './ui.js';

let redirecting = false;

/** 读取页面 meta 中的 CSRF 令牌，组装请求头。 */
export function csrfHeaders() {
    const token = $('meta[name="_csrf"]').attr('content');
    const header = $('meta[name="_csrf_header"]').attr('content');
    const headers = {};
    if (token && header) {
        headers[header] = token;
    }
    return headers;
}

/** 发送 JSON 请求，自动附带上下文路径与 CSRF 头。 */
export function ajaxJson(path, method, data) {
    const options = {
        url: url(path),
        method: method,
        contentType: 'application/json; charset=UTF-8',
        headers: csrfHeaders()
    };
    if (data !== undefined) {
        options.data = JSON.stringify(data);
    }
    return $.ajax(options);
}

function isLoginPage() {
    return location.pathname === url('/login');
}

/** 401，或服务端 302 后最终落到登录页（兼容未配置 EntryPoint 的旧行为）。 */
export function isUnauthorized(xhr) {
    if (!xhr) {
        return false;
    }
    if (xhr.status === 401) {
        return true;
    }
    const finalUrl = xhr.responseURL || '';
    return xhr.status === 200 && /\/login(\?|#|$)/.test(finalUrl);
}

/** 整页跳登录，带上当前地址以便登录后回跳。 */
export function redirectToLogin() {
    if (redirecting || isLoginPage()) {
        return;
    }
    redirecting = true;
    const back = location.pathname + location.search + location.hash;
    location.replace(url('/login') + '?redirect=' + encodeURIComponent(back));
}

/** 统一错误处理：未登录跳登录页，其余弹出后端消息。 */
export function handleError(xhr) {
    if (isUnauthorized(xhr)) {
        redirectToLogin();
        return;
    }
    let message = '操作失败 (' + (xhr.status || 0) + ')';
    if (xhr.responseJSON && xhr.responseJSON.message) {
        message = xhr.responseJSON.message;
    } else if (xhr.status === 403) {
        message = '没有权限或会话已失效，请刷新页面重试';
    }
    toast(message, 'danger');
}

/** 兜底：任何 jQuery 请求（含 DataTables、局部刷新）401 都整页重定向。 */
export function initHttp() {
    $(document).ajaxError(function (event, xhr) {
        if (isUnauthorized(xhr)) {
            redirectToLogin();
        }
    });
}
