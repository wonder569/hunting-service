package com.rfkj.huntingserver.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.AbstractAuthenticationProcessingFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Map;

/**
 * JSON 登录过滤器：POST /api/login，请求体 {"username":"...","password":"..."}。
 *
 * 认证失败/成功后的响应由 SecurityConfig 注入的处理器决定，统一返回 JSON，
 * 不再依赖表单参数或页面跳转。
 */
public class JsonLoginFilter extends AbstractAuthenticationProcessingFilter {

    /** 登录接口路径，同时也是前端 axios（baseURL=/api）访问的地址。 */
    public static final String LOGIN_URL = "/api/login";

    public JsonLoginFilter(JsonMapper jsonMapper) {
        super(PathPatternRequestMatcher.pathPattern(HttpMethod.POST, LOGIN_URL));
        setAuthenticationConverter(request -> convert(jsonMapper, request));
    }

    /** 请求体不是合法 JSON，或缺少用户名/密码字段。 */
    public static final class InvalidLoginRequestException extends AuthenticationException {

        private static final long serialVersionUID = 1L;

        InvalidLoginRequestException(String message) {
            super(message);
        }

        InvalidLoginRequestException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static Authentication convert(JsonMapper jsonMapper, HttpServletRequest request) {
        Map<?, ?> payload;
        try {
            payload = jsonMapper.readValue(request.getInputStream(), Map.class);
        } catch (IOException | JacksonException exception) {
            throw new InvalidLoginRequestException("登录请求体不是合法的 JSON", exception);
        }
        if (payload == null) {
            throw new InvalidLoginRequestException("登录请求体不能为空");
        }
        String username = text(payload.get("username")).trim();
        String password = text(payload.get("password"));
        return UsernamePasswordAuthenticationToken.unauthenticated(username, password);
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
