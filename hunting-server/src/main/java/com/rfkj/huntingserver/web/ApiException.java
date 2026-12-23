package com.rfkj.huntingserver.web;

/**
 * 业务异常：携带 HTTP 状态码和可直接展示给用户的消息。
 */
public class ApiException extends RuntimeException {
    private final int status;

    public ApiException(int status, String message) {
        super(message);
        this.status = status;
    }

    public static ApiException badRequest(String message) {
        return new ApiException(400, message);
    }

    public static ApiException notFound(String message) {
        return new ApiException(404, message);
    }

    public static ApiException conflict(String message) {
        return new ApiException(409, message);
    }

    public static ApiException badGateway(String message) {
        return new ApiException(502, message);
    }

    public int getStatus() {
        return this.status;
    }
}
