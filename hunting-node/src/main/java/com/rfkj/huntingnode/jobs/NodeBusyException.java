package com.rfkj.huntingnode.jobs;

/** 节点没有空闲执行槽。服务端应稍后再派发，而不是在节点侧排队。 */
public class NodeBusyException extends RuntimeException {

    public NodeBusyException(String message) {
        super(message);
    }
}
