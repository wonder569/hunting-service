package com.rfkj.huntingserver.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 列表查询参数：分页信息 + 过滤字段。
 * 过滤字段既可以放在 params 对象里，也可以平铺在请求体顶层。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class QueryDto {

    @JsonAlias("pageIndex")
    private int pageNum = 1;

    private int pageSize = 10;

    private Map<String, String> params = new LinkedHashMap<>();

    @JsonAnySetter
    public void putParam(String key, Object value) {
        if (key == null || value == null) {
            return;
        }
        if (params == null) {
            params = new LinkedHashMap<>();
        }
        params.put(key, String.valueOf(value));
    }
}
