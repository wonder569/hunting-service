package com.rfkj.huntingnode.cdpsdk;

/**
 * CDP 通信/命令执行异常。
 */
public class CdpException extends RuntimeException {

    public CdpException(String message) {
        super(message);
    }

    public CdpException(String message, Throwable cause) {
        super(message, cause);
    }
}
