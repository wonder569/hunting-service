package com.rfkj.huntingnode.dto;

import com.rfkj.huntingnode.exception.ErrorCode;
import lombok.Data;

@Data
public class ResDto {

    private int code;
    private String msg;
    private Object data;

    private ResDto(int code, String msg, Object data) {
        this.code = code;
        this.msg = msg;
        this.data = data;
    }

    public static ResDto success(Object data) {
        return new ResDto(200,"success",data);
    }

    public static ResDto failed(ErrorCode error, Object data) {
        return new ResDto(error.getCode(),"failed",data);
    }

}