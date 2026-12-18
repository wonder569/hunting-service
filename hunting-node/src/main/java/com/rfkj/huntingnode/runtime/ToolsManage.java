package com.rfkj.huntingnode.runtime;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingcommon.utils.CommonStringUtils;
import groovy.lang.GroovyClassLoader;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 *
 */
@Slf4j
@Component
public class ToolsManage implements ToolCallbackProvider {


    @Value("${hunting.tools.source.url:http://127.0.0.1:18080/internal/groovy-tools}")
    private URI pullUri;
    @Value("${hunting.tools.source.token:${GROOVY_TOOLS_WEBHOOK_TOKEN:12345678}}")
    private String token;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(500))
            .version(HttpClient.Version.HTTP_1_1)
                .build();
    private final GroovyClassLoader gcl = new GroovyClassLoader();
    private final ConcurrentHashMap<String, Class<?>> classCache = new ConcurrentHashMap<>();
    private final List<McpSchema.Tool> toolsSchema = new ArrayList<>();
    private final ObjectMapper mapper = new ObjectMapper();



    public Class<?> getOrCompile(String scriptKey, String scriptBody) {
        return classCache.computeIfAbsent(scriptKey, k -> gcl.parseClass(scriptBody));
    }










    @Override
    public ToolCallback[] getToolCallbacks() {
        return toolsSchema.stream().map(tool -> new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return ToolDefinition.builder().name(tool.name()).description(tool.description())
                        .inputSchema(toJson(tool.inputSchema())).build();
            }

            @Override
            public String call(String input) {
                try {
                    ObjectMapper mapper = new ObjectMapper();
                    Map<String, Object> args = mapper.readValue(input, new TypeReference<>() {});
                    McpSchema.CallToolResult result = dispatch(new McpSchema.CallToolRequest(tool.name(), args));
                    return mapper.writeValueAsString(result);
                } catch (Exception e) {
                    throw new IllegalArgumentException("工具输入不是有效 JSON 或工具调用失败", e);
                }
            }
        }).toArray(ToolCallback[]::new);
    }



    public McpSchema.CallToolResult dispatch(McpSchema.CallToolRequest request) {

        return null;
    }




    public Class<?> updateGroovy(String scriptBody){

        String md5 = CommonStringUtils.md5(scriptBody);
        return getOrCompile(scriptBody, md5);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void pullOnStartup() {

        try {
            HttpRequest request = HttpRequest.newBuilder(pullUri)
                    .timeout(Duration.ofMillis(3000))
                    .header("Accept", "application/json")
                    .header("X-Webhook-Token", token)
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("HTTP " + response.statusCode() + ": " + response.body());
            }
            PullResponse payload = mapper.readValue(response.body(), PullResponse.class);
            List<ToolScript> scriptsList = payload.scripts();
            if(scriptsList.isEmpty()){
                log.info("没有查询到groovy脚本");
            } else {
                sync(scriptsList);
            }
            log.info(payload.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("启动拉取 Groovy 工具被中断: source={}", pullUri);
        } catch (Exception e) {
            log.warn("启动拉取 Groovy 工具失败，不阻止节点启动: source={}, reason={}", pullUri, e.getMessage());
        }
    }


    @PostConstruct
    public void init() {
        log.info("Initializing ToolsManage");
        // 拉取配置的Groovy脚本

    }

    @PreDestroy
    public void destroy() {
        classCache.clear();
        log.info("清理缓存成功");
    }


    private String toJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalArgumentException("工具输入 Schema 无法序列化", e);
        }
    }

    /** 用服务端快照对账；快照中不存在的数据库工具会被卸载。 */
    public synchronized void sync(List<ToolScript> scripts) {
        Set<Integer> receivedIds = new LinkedHashSet<>();
        for (ToolScript script : scripts == null ? List.<ToolScript>of() : scripts) {

        }
    }

    public  void remove(String scriptKey) {
        classCache.remove(scriptKey);
    }


    public record ToolScript(Integer id, String title, String description, String md5,
                             String version, String scriptContent) {
    }

    /** 与服务端 /internal/groovy-tools 响应结构保持一致。 */
    private record PullResponse(List<ToolScript> scripts, Long timestamp) {
    }

}
