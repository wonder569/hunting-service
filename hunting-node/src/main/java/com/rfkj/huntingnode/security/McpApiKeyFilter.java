package com.rfkj.huntingnode.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * MCP 端点 API Key 鉴权。支持 X-API-Key 请求头，兼容 Authorization: Bearer 形式。
 * API Key 由服务端数据库中的节点记录保存，节点本地配置必须与之一致。
 */
public class McpApiKeyFilter extends OncePerRequestFilter {

    private static final String API_KEY_HEADER = "X-API-Key";
    private static final String BEARER_PREFIX = "Bearer ";

    private final byte[] expectedKey;

    public McpApiKeyFilter(String expectedKey) {
        this.expectedKey = (expectedKey == null ? "" : expectedKey.trim())
                .getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }
        String actualKey = request.getHeader(API_KEY_HEADER);
        if (actualKey == null || actualKey.isBlank()) {
            String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (authorization != null
                    && authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
                actualKey = authorization.substring(BEARER_PREFIX.length()).trim();
            }
        }
        if (expectedKey.length == 0 || actualKey == null || actualKey.isBlank()
                || !MessageDigest.isEqual(expectedKey, actualKey.getBytes(StandardCharsets.UTF_8))) {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"code\":401,\"message\":\"MCP API Key 无效\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }
}
