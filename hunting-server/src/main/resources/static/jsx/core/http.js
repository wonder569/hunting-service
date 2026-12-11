/**
 * HTTP 层：CSRF 请求头、JSON fetch、登录态检测与统一错误信息。
 * 所有远端调用都应经由本模块，便于统一拦截 401。
 */
import { url } from './context.js';

let redirecting = false;

/** 读取页面 meta 中的 CSRF 令牌，组装请求头。 */
export function csrfHeaders() {
    const token = document.querySelector('meta[name="_csrf"]');
    const header = document.querySelector('meta[name="_csrf_header"]');
    const headers = {};
    if (token && header && token.content && header.content) {
        headers[header.content] = token.content;
    }
    return headers;
}

function isLoginPage() {
    return location.pathname === url('/login');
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

/** 业务错误：携带状态码与后端 message。 */
export class ApiError extends Error {
    constructor(status, message) {
        super(message);
        this.status = status;
    }
}

/** 从异常中提取可展示的文案。 */
export function errorText(error) {
    if (!error) {
        return '操作失败';
    }
    if (error instanceof ApiError) {
        if (error.status === 403) {
            return '没有权限或会话已失效，请刷新页面重试';
        }
        return error.message || '操作失败 (' + error.status + ')';
    }
    return error.message || '操作失败';
}

function loginLike(response) {
    return response.redirected && /\/login(\?|#|$)/.test(response.url || '');
}

/**
 * 发送 JSON 请求，自动附带上下文路径与 CSRF 头。
 * 401 / 被重定向到登录页时整页跳转登录；其余非 2xx 抛出 ApiError。
 */
export async function apiFetch(path, options) {
    const opts = options || {};
    const init = {
        method: opts.method || 'GET',
        headers: Object.assign({ 'Accept': 'application/json' }, csrfHeaders(), opts.headers || {})
    };
    if (opts.body !== undefined && opts.body !== null) {
        init.headers['Content-Type'] = 'application/json; charset=UTF-8';
        init.body = JSON.stringify(opts.body);
    }
    const response = await fetch(url(path), init);
    if (response.status === 401 || (response.status === 200 && loginLike(response))) {
        redirectToLogin();
        throw new ApiError(401, '登录状态已失效');
    }
    if (!response.ok) {
        let message = '';
        try {
            const payload = await response.json();
            message = payload && payload.message ? payload.message : '';
        } catch (e) {
            message = '';
        }
        throw new ApiError(response.status, message);
    }
    const text = await response.text();
    return text ? JSON.parse(text) : null;
}

/** 便捷封装：JSON 请求。 */
export function apiJson(path, method, data) {
    return apiFetch(path, { method: method, body: data });
}

/**
 * 构造 DataTables 服务端模式查询串（与后端 DataTableRequest.of 对应）：
 *   draw/start/length、search[value]、order[i][column|dir]、
 *   columns[i][data|searchable|orderable]、filters[key]。
 *
 * columns 只包含真实数据列（不含操作列），order 的 column 索引以该数组为准。
 */
export function buildDtParams(config) {
    const params = new URLSearchParams();
    params.append('draw', String(config.draw == null ? 1 : config.draw));
    params.append('start', String(config.start || 0));
    params.append('length', String(config.length == null ? 10 : config.length));
    params.append('search[value]', config.search || '');

    (config.columns || []).forEach(function (column, index) {
        params.append('columns[' + index + '][data]', column.data || '');
        params.append('columns[' + index + '][searchable]', column.searchable === false ? 'false' : 'true');
        params.append('columns[' + index + '][orderable]', column.orderable === false ? 'false' : 'true');
    });
    if (config.order) {
        params.append('order[0][column]', String(config.order.column));
        params.append('order[0][dir]', config.order.dir === 'asc' ? 'asc' : 'desc');
    }
    Object.keys(config.filters || {}).forEach(function (key) {
        const value = config.filters[key];
        if (value !== '' && value !== null && value !== undefined) {
            params.append('filters[' + key + ']', String(value));
        }
    });
    return params;
}
