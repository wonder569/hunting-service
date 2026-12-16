package com.rfkj.huntingserver.dto;

import java.util.Map;

/** 节点当前实际注册的 MCP 工具。system=true 表示节点内置/作业控制工具。 */
public record NodeToolItem(String name,
                           String title,
                           String description,
                           Map<String, Object> inputSchema,
                           boolean system) {
}
