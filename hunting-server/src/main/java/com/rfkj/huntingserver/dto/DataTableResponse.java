package com.rfkj.huntingserver.dto;

import java.util.List;

/**
 * jQuery DataTables 服务端模式响应体。
 *
 * @param draw            原样回传，用于前端匹配响应
 * @param recordsTotal    未过滤总记录数
 * @param recordsFiltered 过滤后总记录数
 * @param data            当前页数据（DTO）
 */
public record DataTableResponse<T>(int draw,
                                   long recordsTotal,
                                   long recordsFiltered,
                                   List<T> data) {

    public static <T> DataTableResponse<T> of(int draw, long recordsTotal, long recordsFiltered, List<T> data) {
        return new DataTableResponse<>(draw, recordsTotal, recordsFiltered, data);
    }
}
