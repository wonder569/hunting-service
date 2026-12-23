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

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        String path = req.getRequestURI();
        // 仅校验 MCP 端点，内部 Webhook 等接口走各自鉴权
        if (!"/mcp".equals(path) && !path.startsWith("/mcp/")) {
            chain.doFilter(request, response);
            return;
        }
        String token = req.getHeader(TOKEN_HEADER);
        if (EXPECTED_TOKEN.equals(token)) {
            chain.doFilter(request, response);
        } else {
            ((HttpServletResponse) response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        }
    }
}
