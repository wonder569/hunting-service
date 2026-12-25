package com.rfkj.huntingserver.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Cookie 认证接口只接受显式 AJAX 请求，不启用 credential CORS。 */
public class RefreshTokenRequestFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = request.getServletPath();
        boolean cookieEndpoint = "/api/auth/refresh".equals(path) || "/api/auth/logout".equals(path);
        if (cookieEndpoint || JsonLoginFilter.LOGIN_URL.equals(path)) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setHeader(HttpHeaders.PRAGMA, "no-cache");
        }
        if (cookieEndpoint && "POST".equals(request.getMethod())
                && (!"XMLHttpRequest".equals(request.getHeader("X-Requested-With"))
                || "cross-site".equalsIgnoreCase(request.getHeader("Sec-Fetch-Site")))) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/json");
            response.getWriter().write("{\"code\":403,\"message\":\"CSRF request rejected\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }
}
