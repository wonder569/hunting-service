package com.rfkj.huntingserver.mcpclient;

/**
 * 节点传输层失败：连接不上、连接被关闭、请求超时等。
 *
 * <p>与「工具返回业务错误」区分开：传输失败时无法确定节点是否已经执行了操作，
 * 调度器据此决定重试；工具明确返回错误则结果已知，不重试。</p>
 */
public class NodeTransportException extends RuntimeException {

    public NodeTransportException(String message) {
        super(message);
    }

    public NodeTransportException(String message, Throwable cause) {
        super(message, cause);
    }
}