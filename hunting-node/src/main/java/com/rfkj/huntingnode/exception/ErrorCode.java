package com.rfkj.huntingnode.exception;


public enum ErrorCode {

    NetError(10400,"网络错误"),
    Failed(10500,"程序处理异常");

    private  final int code;
    private final String msg;

    ErrorCode(final int code, final String msg) {
        this.code = code;
        this.msg = msg;
    }

    public int getCode() {
        return code;
    }

    public String getMsg(){
        return msg;
    }

}
