package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.EdgeNode;

import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * 边缘节点列表 DTO：不含 nodeToken，只给出是否已配置。
 */
public record EdgeNodeDto(Integer id,
                          String nodeName,
                          String nodeUrl,
                          String lastActiveTime,
                          boolean hasToken) {

    private static final String PATTERN = "yyyy-MM-dd HH:mm:ss";

    public static EdgeNodeDto of(EdgeNode node) {
        return new EdgeNodeDto(
                node.getId(),
                node.getNodeName(),
                node.getNodeUrl(),
                format(node.getLastActiveTime()),
                node.getNodeToken() != null && !node.getNodeToken().isBlank()
        );
    }

    private static String format(Date date) {
        return date == null ? null : new SimpleDateFormat(PATTERN).format(date);
    }
}
