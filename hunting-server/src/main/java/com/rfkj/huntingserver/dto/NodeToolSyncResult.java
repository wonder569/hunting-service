package com.rfkj.huntingserver.dto;

/** 将服务端当前激活脚本整体同步到一个节点的结果。 */
public record NodeToolSyncResult(Integer nodeId,
                                 String nodeName,
                                 boolean success,
                                 int scriptCount,
                                 Integer toolCount,
                                 String message) {
}
