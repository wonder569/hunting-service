package com.rfkj.huntingnode.tools;

import com.rfkj.huntingnode.dto.ResDto;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.stereotype.Component;

@Component
public class CheckHealth {
    @McpTool(name = "Health-check", description = "检测测试")
    public ResDto HealthCheck(){
        return  ResDto.success("节点可用！");
    }
}
