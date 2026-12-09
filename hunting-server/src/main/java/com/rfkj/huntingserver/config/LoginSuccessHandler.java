package com.rfkj.huntingserver.config;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 登录成功跳转。
 *
 * 优先回到登录前被拦截的页面（含 AJAX 401 时前端带上的 redirect 参数），
 * 没有则回到仪表盘。redirect 只接受站内相对路径，防开放重定向。
 */
@Component
public class LoginSuccessHandler implements AuthenticationSuccessHandler {

    private static final String DEFAULT_TARGET = "/admin/dashboard";

    private final SavedRequestAwareAuthenticationSuccessHandler delegate =
            new SavedRequestAwareAuthenticationSuccessHandler();

    public LoginSuccessHandler() {
        delegate.setDefaultTargetUrl(DEFAULT_TARGET);
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Authentication authentication) throws IOException, ServletException {
        String redirect = request.getParameter("redirect");
        if (isSafe(redirect)) {
            response.sendRedirect(request.getContextPath() + redirect);
            return;
        }
        delegate.onAuthenticationSuccess(request, response, authentication);
    }

    private boolean isSafe(String redirect) {
        return redirect != null
                && redirect.startsWith("/")
                && !redirect.startsWith("//")
                && !redirect.startsWith("/\\")
                && !redirect.contains("://");
    }
}
