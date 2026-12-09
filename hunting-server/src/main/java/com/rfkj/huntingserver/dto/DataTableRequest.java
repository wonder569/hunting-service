package com.rfkj.huntingserver.dto;

import lombok.Data;
import org.springframework.data.domain.Sort;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * jQuery DataTables 服务端模式（serverSide）请求参数。
 * <p>
 * DataTables 提交的参数形如 {@code columns[0][data]}、{@code order[0][dir]}，
 * Spring 无法直接绑定到嵌套对象（方括号第二段会被当成 Map key），
 * 因此统一用 {@link #of(Map)} 从扁平的请求参数解析。
 */
@Data
public class DataTableRequest {

    private static final Pattern COLUMN_KEY = Pattern.compile("columns\\[(\\d+)]\\[(\\w+)]");
    private static final Pattern COLUMN_SEARCH_KEY = Pattern.compile("columns\\[(\\d+)]\\[search]\\[(value|regex)]");
    private static final Pattern ORDER_KEY = Pattern.compile("order\\[(\\d+)]\\[(\\w+)]");
    private static final Pattern FILTER_KEY = Pattern.compile("filters\\[(\\w+)]");

    private int draw = 1;
    private int start = 0;
    private int length = 10;
    private Search search = new Search();
    private List<Order> order = new ArrayList<>();
    private List<Column> columns = new ArrayList<>();
    /** 页面表单查询项：filters[taskStatus]=SUCCESS */
    private Map<String, String> filters = new LinkedHashMap<>();

    @Data
    public static class Search {
        private String value = "";
        private String regex = "false";
    }

    @Data
    public static class Order {
        private int column;
        private String dir = "asc";
    }

    @Data
    public static class Column {
        private String data;
        private String name;
        private boolean searchable = true;
        private boolean orderable = true;
        private String searchValue = "";
    }

    /**
     * 解析 DataTables 提交的扁平参数。
     */
    public static DataTableRequest of(Map<String, String> params) {
        DataTableRequest request = new DataTableRequest();
        request.draw = intOf(params.get("draw"), 1);
        request.start = intOf(params.get("start"), 0);
        request.length = intOf(params.get("length"), 10);

        Search search = new Search();
        search.setValue(params.getOrDefault("search[value]", ""));
        request.search = search;

        Map<Integer, Column> columnMap = new TreeMap<>();
        Map<Integer, Order> orderMap = new TreeMap<>();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();

            Matcher columnSearch = COLUMN_SEARCH_KEY.matcher(key);
            if (columnSearch.matches()) {
                Column column = columnMap.computeIfAbsent(Integer.parseInt(columnSearch.group(1)), k -> new Column());
                if ("value".equals(columnSearch.group(2))) {
                    column.setSearchValue(value == null ? "" : value.trim());
                }
                continue;
            }

            Matcher columnMatcher = COLUMN_KEY.matcher(key);
            if (columnMatcher.matches()) {
                Column column = columnMap.computeIfAbsent(Integer.parseInt(columnMatcher.group(1)), k -> new Column());
                switch (columnMatcher.group(2)) {
                    case "data" -> column.setData(value);
                    case "name" -> column.setName(value);
                    case "searchable" -> column.setSearchable(Boolean.parseBoolean(value));
                    case "orderable" -> column.setOrderable(Boolean.parseBoolean(value));
                    default -> {
                        // 忽略
                    }
                }
                continue;
            }

            Matcher filterMatcher = FILTER_KEY.matcher(key);
            if (filterMatcher.matches()) {
                if (value != null && !value.isBlank()) {
                    request.filters.put(filterMatcher.group(1), value.trim());
                }
                continue;
            }

            Matcher orderMatcher = ORDER_KEY.matcher(key);
            if (orderMatcher.matches()) {
                Order order = orderMap.computeIfAbsent(Integer.parseInt(orderMatcher.group(1)), k -> new Order());
                switch (orderMatcher.group(2)) {
                    case "column" -> order.setColumn(intOf(value, 0));
                    case "dir" -> order.setDir(value);
                    default -> {
                        // 忽略
                    }
                }
            }
        }
        request.columns = new ArrayList<>(columnMap.values());
        request.order = new ArrayList<>(orderMap.values());
        return request;
    }

    private static int intOf(String value, int fallback) {
        try {
            return value == null ? fallback : Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** 全局搜索关键字 */
    public String keyword() {
        return search == null || search.getValue() == null ? "" : search.getValue().trim();
    }

    /** 页码（从 0 开始） */
    public int page() {
        if (length <= 0) {
            return 0;
        }
        return Math.max(0, start / length);
    }

    /** 每页条数，限制上限，避免恶意大分页 */
    public int size() {
        if (length <= 0) {
            return 10;
        }
        return Math.min(length, 200);
    }

    /**
     * 把 DataTables 的排序参数翻译成 JPA Sort。
     * 只允许白名单字段，防止前端传入任意属性导致异常。
     *
     * @param sortable     列 data -> 实体属性名
     * @param defaultField 无排序参数时的默认字段
     */
    public Sort toSort(Map<String, String> sortable, String defaultField) {
        String field = defaultField;
        Sort.Direction direction = Sort.Direction.DESC;
        if (order != null && !order.isEmpty() && columns != null) {
            Order first = order.get(0);
            int index = first.getColumn();
            if (index >= 0 && index < columns.size()) {
                String data = columns.get(index).getData();
                if (data != null && sortable.containsKey(data)) {
                    field = sortable.get(data);
                }
            }
            if ("asc".equalsIgnoreCase(first.getDir())) {
                direction = Sort.Direction.ASC;
            }
        }
        return Sort.by(direction, field);
    }
}
