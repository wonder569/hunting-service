package com.rfkj.huntingserver.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 未认证请求的统一出口。
 *
 * 页面请求：302 跳转登录页（浏览器地址栏变化，保留 Spring Security 的 saved request）。
 * 局部刷新 / AJAX 请求：直接返回 401，由前端全局拦截后整页跳转登录，
 * 避免 jQuery 把登录页 HTML 当片段塞进 #page-content。
 */
@Component
public class AjaxAuthenticationEntryPoint implements AuthenticationEntryPoint {

    /** 局部刷新（X-Partial）、XHR、JSON 接口、/admin/api/** 都按 AJAX 处理。 */
    private static final RequestMatcher AJAX = request -> {
        if (request.getRequestURI().startsWith("/admin/api/")) {
            return true;
        }
        if (request.getHeader("X-Partial") != null) {
            return true;
        }
        String requestedWith = request.getHeader("X-Requested-With");
        if (requestedWith != null && requestedWith.equalsIgnoreCase("XMLHttpRequest")) {
            return true;
        }
        String accept = request.getHeader("Accept");
        return accept != null && accept.contains(MediaType.APPLICATION_JSON_VALUE);
    };

    @Override
    public void commence(HttpServletRequest request,
                         HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        if (AJAX.matches(request)) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"code\":401,\"message\":\"登录状态已失效，请重新登录\"}");
            return;
        }
        response.sendRedirect(request.getContextPath() + "/login");
    }
}
