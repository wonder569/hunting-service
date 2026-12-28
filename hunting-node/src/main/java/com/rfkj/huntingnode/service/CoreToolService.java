package com.rfkj.huntingnode.service;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Service;

/**
 * 节点内置工具（区别于数据库下发的 Groovy 脚本工具）。
 *
 * <p>目前只有健康检查，供服务端探活与工具列表展示。业务工具由脚本提供，
 * 账号与渠道通过工具参数 {@code account}/{@code channel} 传入，
 * 浏览器会话由脚本自己用 {@code browserManage.with(account, channel)} 管理。</p>
 */
@Service
public class CoreToolService {

    @Tool(name = "health-check", description = "节点健康检查：MCP 服务可用时返回 OK")
    public String healthCheck(String msg) {

        return "is test Ok! the input string is " + msg;
    }


}