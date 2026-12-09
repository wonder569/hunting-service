/**
 * 应用上下文路径。
 * 由 layout.html 中内联的 window.__CTX__ 提供，例如部署在 /api 时其值为 '/api/'。
 */
const CTX = (window.__CTX__ || '/').replace(/\/$/, '');

/** 拼接带上下文路径的接口地址。 */
export function url(path) {
    return CTX + path;
}
