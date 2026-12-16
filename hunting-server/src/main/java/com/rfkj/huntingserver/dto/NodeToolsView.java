package com.rfkj.huntingserver.dto;

import java.time.Instant;
import java.util.List;

/** 管理端查看某个节点的实时工具注册情况。 */
public record NodeToolsView(Integer nodeId,
                            String nodeName,
                            String nodeUrl,
                            List<NodeToolItem> tools,
                            Instant fetchedAt) {
}
