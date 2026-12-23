package com.rfkj.huntingserver.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 列表查询参数：分页信息 + 过滤字段。
 * 过滤字段既可以放在 params 对象里，也可以平铺在请求体顶层。
 */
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

    public int getPageNum() {
        return this.pageNum;
    }

    public int getPageSize() {
        return this.pageSize;
    }

    public Map<String, String> getParams() {
        return this.params;
    }

    public void setPageNum(int pageNum) {
        this.pageNum = pageNum;
    }

    public void setPageSize(int pageSize) {
        this.pageSize = pageSize;
    }

    public void setParams(Map<String, String> params) {
        this.params = params;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof QueryDto)) return false;
        QueryDto other = (QueryDto) o;
        if (!other.canEqual((Object) this)) return false;
        if (this.getPageNum() != other.getPageNum()) return false;
        if (this.getPageSize() != other.getPageSize()) return false;
        Object this$params = this.getParams();
        Object other$params = other.getParams();
        if (this$params == null ? other$params != null : !this$params.equals(other$params)) return false;
        return true;
    }

    protected boolean canEqual(Object other) {
        return other instanceof QueryDto;
    }

    @Override
    public int hashCode() {
        int PRIME = 59;
        int result = 1;
        result = result * PRIME + this.getPageNum();
        result = result * PRIME + this.getPageSize();
        Object $params = this.getParams();
        result = result * PRIME + ($params == null ? 43 : $params.hashCode());
        return result;
    }

    @Override
    public String toString() {
        return "QueryDto(pageNum=" + this.getPageNum() + ", pageSize=" + this.getPageSize() + ", params=" + this.getParams() + ")";
    }

    public QueryDto() {
    }

    public QueryDto(int pageNum, int pageSize, Map<String, String> params) {
        this.pageNum = pageNum;
        this.pageSize = pageSize;
        this.params = params;
    }
}
