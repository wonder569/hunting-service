package com.rfkj.huntingnode.runtime.operate;

/**
 * 等待页面元素可见超时。
 */
public class BrowserElementNotFoundException extends RuntimeException {

    public BrowserElementNotFoundException(String message) {
        super(message);
    }

    public BrowserElementNotFoundException(String message, Throwable cause) {
        super(message, cause);
    }
}
