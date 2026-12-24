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
 *
 * <p>注意：这条自动收集路径产出的是纯 TextContent 规格，装不下产物资源引用。
 * 脚本在 ApplicationReadyEvent 之后才拉取注册，届时 GroovyToolManager 会以
 * “先移除再添加”的方式覆盖同名工具，最终生效的是带 resource_link 出口的规格。
 * 本 Provider 只是启动期的兜底，不要依赖它承载产物。</p>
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
