package com.rfkj.huntingserver.web;

/**
 * 统一 AJAX 错误响应体，前端统一读取 message 字段。
 */
public record ApiError(int status, String message) {
}
