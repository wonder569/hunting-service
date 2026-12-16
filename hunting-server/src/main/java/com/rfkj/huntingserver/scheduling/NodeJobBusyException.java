package com.rfkj.huntingserver.scheduling;

/** 节点单执行槽正忙。提交未被节点接受，可以稍后重试。 */
public class NodeJobBusyException extends RuntimeException {

    public NodeJobBusyException(String message) {
        super(message);
    }
}
