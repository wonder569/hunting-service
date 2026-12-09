package com.rfkj.huntingserver.service.crud;

import com.rfkj.huntingserver.web.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;

/**
 * CRUD 服务共用的轻量校验，避免为了几个表单额外引入 validation starter。
 */
public final class CrudValidation {

    private static final List<String> DATE_PATTERNS = List.of(
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm",
            "yyyy-MM-dd HH:mm",
            "yyyy-MM-dd"
    );

    private CrudValidation() {
    }

    public static String requireText(String value, String label) {
        if (!StringUtils.hasText(value)) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), label + "不能为空");
        }
        return value.trim();
    }

    public static int nonNegative(Integer value, int defaultValue, String label) {
        if (value == null) {
            return defaultValue;
        }
        if (value < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), label + "不能小于 0");
        }
        return value;
    }

    public static Date parseDate(String value, String label) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String text = value.trim();
        for (String pattern : DATE_PATTERNS) {
            SimpleDateFormat format = new SimpleDateFormat(pattern);
            format.setLenient(false);
            try {
                return format.parse(text);
            } catch (ParseException ignored) {
                // 尝试下一种格式
            }
        }
        throw new ApiException(HttpStatus.BAD_REQUEST.value(), label + "格式不正确，示例：2026-12-09 18:30:00");
    }

    public static String normalize(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
