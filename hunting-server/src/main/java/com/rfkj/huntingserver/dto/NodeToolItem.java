package com.rfkj.huntingserver.dto;

import java.util.Map;

/**
 * 节点当前实际注册的 MCP 工具。
 *
 * @param system true 表示节点内置工具（如 health-check），不可通过脚本管理页编辑或删除；
 *               false 表示数据库下发的 Groovy 脚本工具。
 */
public record NodeToolItem(String name,
                           String title,
                           String description,
                           Map<String, Object> inputSchema,
                           boolean system) {
}
