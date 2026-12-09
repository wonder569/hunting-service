package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.EdgeNode;

import java.text.SimpleDateFormat;

/**
 * 边缘节点新增/编辑表单 DTO。
 * nodeToken 在编辑回显时始终为 null，留空表示不修改 Token。
 */
public record EdgeNodeForm(Integer id,
                           String nodeName,
                           String nodeUrl,
                           String nodeToken,
                           String lastActiveTime) {

    private static final String PATTERN = "yyyy-MM-dd HH:mm:ss";

    public static EdgeNodeForm of(EdgeNode node) {
        String time = node.getLastActiveTime() == null
                ? null : new SimpleDateFormat(PATTERN).format(node.getLastActiveTime());
        return new EdgeNodeForm(node.getId(), node.getNodeName(), node.getNodeUrl(), null, time);
    }
}
