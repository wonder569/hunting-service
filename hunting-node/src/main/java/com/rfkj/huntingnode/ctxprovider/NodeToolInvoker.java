package com.rfkj.huntingnode.ctxprovider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingnode.browser.BrowserInvocationContext;
import com.rfkj.huntingnode.jobs.NodeBusyException;
import com.rfkj.huntingnode.jobs.NodeJobManager;
import groovy.lang.Closure;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/** Independent bridge to the same node execution slot and browser invocation context. */
public class NodeToolInvoker implements ToolInvoker {
    private static final Logger log = LoggerFactory.getLogger(NodeToolInvoker.class);
    private final NodeJobManager jobs;
    private final ObjectMapper mapper;

    public NodeToolInvoker(NodeJobManager jobs, ObjectMapper mapper) {
        this.jobs = jobs;
        this.mapper = mapper;
    }

    @Override
    public McpSchema.CallToolResult invoke(Closure<?> closure, McpSchema.CallToolRequest req) {
        try {
            Map<String, Object> args = req.arguments() == null ? Map.of() : req.arguments();
            Object value = jobs.runSync(() -> invokeWithContext(closure, args));
            McpSchema.CallToolResult.Builder result = McpSchema.CallToolResult.builder().addTextContent(toText(value));
            if (value instanceof Map<?, ?> map) {
                result.structuredContent(mapper.convertValue(map, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {}));
            }
            return result.build();
        } catch (NodeBusyException e) {
            return error("NODE_BUSY: " + e.getMessage());
        } catch (Exception e) {
            log.warn("执行动态工具 {} 失败", req.name(), e);
            return error("脚本执行失败: " + e.getMessage());
        }
    }

    private Object invokeWithContext(Closure<?> closure, Map<String, Object> args) {
        Integer accountId = null;
        Object account = args.get("accountId");
        if (account != null) {
            try {
                accountId = Integer.parseInt(String.valueOf(account));
            } catch (NumberFormatException ignored) {
                // Preserve the existing optional account-context convention.
            }
        }
        Object profile = args.getOrDefault("profileKey", args.get("profilePath"));
        BrowserInvocationContext.set(accountId, profile == null ? null : String.valueOf(profile));
        try {
            return closure.call(args);
        } finally {
            BrowserInvocationContext.clear();
        }
    }

    private String toText(Object value) throws com.fasterxml.jackson.core.JsonProcessingException {
        return value == null ? "" : value instanceof CharSequence text ? text.toString() : mapper.writeValueAsString(value);
    }

    private static McpSchema.CallToolResult error(String message) {
        return McpSchema.CallToolResult.builder().addTextContent(message).isError(true).build();
    }
}
