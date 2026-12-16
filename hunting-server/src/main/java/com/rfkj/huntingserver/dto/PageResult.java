package com.rfkj.huntingserver.dto;

import java.util.List;

/**
 * 统一分页响应：{items,total,page,pageSize}。page 从 1 开始。
 */
public record PageResult<T>(List<T> items, long total, int page, int pageSize) {
}
