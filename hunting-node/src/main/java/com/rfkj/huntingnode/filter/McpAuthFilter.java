package com.rfkj.huntingnode.filter;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import java.io.IOException;

@Component
public class McpAuthFilter implements Filter {
    private static final String TOKEN_HEADER = "X-MCP-Token";
    private static final String EXPECTED_TOKEN = "12345678";

    @org.springframework.beans.factory.annotation.Value("${spring.ai.mcp.server.modern.mcp-endpoint:/mcp}")
    private String endpoint = "/mcp";

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        String path = req.getRequestURI().substring(req.getContextPath().length());
        // 仅校验 MCP 端点，内部 Webhook 等接口走各自鉴权
        if (!endpoint.equals(path) && !path.startsWith(endpoint + "/")) {
            chain.doFilter(request, response);
            return;
        }
        String token = req.getHeader(TOKEN_HEADER);
        if (EXPECTED_TOKEN.equals(token) && java.util.Collections.list(req.getHeaders(TOKEN_HEADER)).size() == 1) {
            String owner = req.getUserPrincipal() == null ? "node-shared-credential"
                    : "principal:" + req.getUserPrincipal().getName();
            req.setAttribute(com.rfkj.huntingnode.tasks.protocol.TasksFeature.OWNER_CONTEXT_KEY, owner);
            chain.doFilter(request, response);
        } else {
            ((HttpServletResponse) response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        }
    }
}
