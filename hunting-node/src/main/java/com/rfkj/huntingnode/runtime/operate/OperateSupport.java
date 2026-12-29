package com.rfkj.huntingnode.runtime.operate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingnode.cdpsdk.CdpException;

import java.util.Map;

/**
 * BrowserOperate 及其协作类共用的小工具：JS 字面量序列化、数值转换、参数校验与休眠。
 */
final class OperateSupport {

    static final ObjectMapper MAPPER = new ObjectMapper();
    static final long POLL_INTERVAL_MS = 200;

    private OperateSupport() {
    }

    static void requireSelector(String selector) {
        if (selector == null || selector.isBlank()) {
            throw new IllegalArgumentException("selector 不能为空");
        }
    }

    static void requireTimeout(long timeoutSeconds) {
        if (timeoutSeconds < 0) {
            throw new IllegalArgumentException("timeoutSeconds 不能小于 0");
        }
    }

    static String jsString(String value) {
        try {
            return MAPPER.writeValueAsString(value == null ? "" : value);
        } catch (Exception e) {
            throw new IllegalArgumentException("字符串无法序列化", e);
        }
    }

    static String jsNumber(double value) {
        return Double.toString(value);
    }

    static double num(Object value) {
        return value instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(value));
    }

    static Map<?, ?> asMap(Object value, String message) {
        if (value instanceof Map<?, ?> map) {
            return map;
        }
        throw new CdpException(message + ": " + value);
    }

    static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待时被中断", e);
        }
    }
}
