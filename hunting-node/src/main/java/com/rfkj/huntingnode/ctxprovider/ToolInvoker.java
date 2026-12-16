package com.rfkj.huntingnode.ctxprovider;

import groovy.lang.Closure;
import io.modelcontextprotocol.spec.McpSchema;

/** Execution boundary: an existing node execution chain may implement this interface. */
@FunctionalInterface
public interface ToolInvoker {
    McpSchema.CallToolResult invoke(Closure<?> closure, McpSchema.CallToolRequest request);
}
