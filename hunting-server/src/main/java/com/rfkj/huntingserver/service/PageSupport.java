package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.web.ApiException;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Map;

/**
 * 列表接口的公共分页/模糊过滤工具。只做参数解析，不做业务判断。
 */
public final class PageSupport {

    private PageSupport() {
    }

    public static String text(Map<String, String> params, String key) {
        String value = params == null ? null : params.get(key);
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    public static Integer integer(Map<String, String> params, String key) {
        String value = text(params, key);
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException e) {
            throw ApiException.badRequest(key + " 必须为整数");
        }
    }

    public static PageRequest pageRequest(Map<String, String> params) {
        String pageValue = firstNonBlank(params, "page", "pageIndex");
        int page = parsePositive(pageValue, 1, "page");
        int pageSize = parsePositive(text(params, "pageSize"), 10, "pageSize");
        pageSize = Math.min(Math.max(pageSize, 1), 200);
        return PageRequest.of(Math.max(page, 1) - 1, pageSize, Sort.by(Sort.Direction.DESC, "id"));
    }

    public static <T> PageResult<T> pageResult(Page<T> page) {
        return new PageResult<>(page.getContent(), page.getTotalElements(),
                page.getNumber() + 1, page.getSize());
    }

    public static void addLike(CriteriaBuilder cb, List<Predicate> predicates, Path<?> path, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        predicates.add(cb.like(path.as(String.class), "%" + value.trim() + "%"));
    }

    private static String firstNonBlank(Map<String, String> params, String... keys) {
        for (String key : keys) {
            String value = text(params, key);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static int parsePositive(String value, int fallback, String key) {
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw ApiException.badRequest(key + " 必须为整数");
        }
    }
}
