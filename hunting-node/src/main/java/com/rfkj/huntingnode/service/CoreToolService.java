package com.rfkj.huntingnode.service;

import com.rfkj.huntingnode.runtime.BrowserCore;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 内置会话管理 Tool：开始/结束业务会话。
 * 账号与渠道从 HTTP 请求头读取，不由 Tool 参数传入，避免参数覆盖请求头。
 */
@Service
public class CoreToolService {

    private static final String HEADER_ACCOUNT = "x-session-account";
    private static final String HEADER_CHANNEL = "x-session-channel";

    private final BrowserCore browserCore;

    public CoreToolService(BrowserCore browserCore) {
        this.browserCore = browserCore;
    }


    @Tool(name = "health-check", description = "检测工具是否可以")
    public String healthCheck(){
        return "OK";
    }


    private static String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
