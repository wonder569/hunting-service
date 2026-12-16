package com.rfkj.huntingserver.scheduling;

/** 节点明确拒绝了作业提交（如工具不存在、参数非法），重试通常不会成功。 */
public class NodeJobRejectedException extends RuntimeException {

    public NodeJobRejectedException(String message) {
        super(message);
    }
}
