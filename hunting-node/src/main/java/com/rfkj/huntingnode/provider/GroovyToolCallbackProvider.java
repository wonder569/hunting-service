package com.rfkj.huntingnode.provider;

import com.rfkj.huntingnode.runtime.GroovyCore;
import com.rfkj.huntingnode.runtime.GroovyToolCallback;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.stereotype.Component;

import java.util.stream.Collectors;

/**
 * 把 GroovyCore 当前已注册的脚本工具暴露为 Spring AI ToolCallbackProvider，
 * 供 MCP Server 自动收集。每次 getToolCallbacks() 都按当前注册表生成，支持热更新后重新获取。
 */
@Component
public class GroovyToolCallbackProvider implements ToolCallbackProvider {

    private final GroovyCore groovyCore;

    public GroovyToolCallbackProvider(GroovyCore groovyCore) {
        this.groovyCore = groovyCore;
    }

    @Override
    public ToolCallback[] getToolCallbacks() {
        return groovyCore.getTools().keySet().stream()
                .sorted()
                .map(name -> (ToolCallback) new GroovyToolCallback(groovyCore, name))
                .collect(Collectors.toList())
                .toArray(ToolCallback[]::new);
    }
}
