package com.rfkj.huntingserver.utils;

import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.Map;

public class MapUtil {
    private static final ObjectMapper mapper = new ObjectMapper();

    public static Map<String, String> objectToMap(Object obj) {
        if (obj == null) {
            return new HashMap<>();
        }
        // convertValue 会将对象先转为 Map<String, Object>，再强制转换或进一步处理
        // 注意：如果对象中有非 String 类型值，可能需要额外转换
        Map<String, Object> tempMap = mapper.convertValue(obj, Map.class);

        Map<String, String> result = new HashMap<>();
        tempMap.forEach((k, v) -> {
            if (v != null) {
                result.put(k, v.toString());
            }
        });
        return result;
    }
}
