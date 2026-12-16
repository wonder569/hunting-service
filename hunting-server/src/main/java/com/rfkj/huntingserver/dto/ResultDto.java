package com.rfkj.huntingserver.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ResultDto {

    private int code;
    private String msg;
    private Object data;

    public static ResultDto success(Object data) {
        return new ResultDto(200, "success", data);
    }

    public static ResultDto success(String msg, Object data) {
        return new ResultDto(200, msg, data);
    }
}
