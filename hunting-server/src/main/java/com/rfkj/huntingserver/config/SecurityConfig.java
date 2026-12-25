package com.rfkj.huntingserver.config;

import com.rfkj.huntingserver.repo.UserRepo;
import com.rfkj.huntingserver.security.JsonLoginFilter;
import com.rfkj.huntingserver.security.JwtAuthenticationFilter;
import com.rfkj.huntingserver.security.JwtProperties;
import com.rfkj.huntingserver.security.JwtTokenService;
import com.rfkj.huntingserver.security.RefreshTokenCookie;
import com.rfkj.huntingserver.security.RefreshTokenProperties;
import com.rfkj.huntingserver.security.RefreshTokenRequestFilter;
import com.rfkj.huntingserver.security.RefreshTokenService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.NoOpPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 安全配置：JSON 登录 + Bearer JWT，无状态。
 *
 * <ul>
 *   <li>POST /api/login，请求体 {"username":"...","password":"..."}，成功返回 JSON 访问令牌；</li>
 *   <li>其余接口通过 Authorization: Bearer &lt;token&gt; 认证；</li>
 *   <li>认证失败统一返回 JSON，不再跳转登录页。</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties({JwtProperties.class, RefreshTokenProperties.class})
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return NoOpPasswordEncoder.getInstance();
    }

    @Bean
    UserDetailsService userDetailsService(UserRepo userRepo) {
        return username -> {
            var user = userRepo.findByUsername(username);
            if (user == null || !Boolean.TRUE.equals(user.getEnabled())) {
                throw new UsernameNotFoundException("User not found");
            }
            return user;
        };
    }

    @Bean
    AuthenticationManager authenticationManager(UserDetailsService userDetailsService,
                                                PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        return new ProviderManager(provider);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   AjaxAuthenticationEntryPoint authenticationEntryPoint,
                                                   AuthenticationManager authenticationManager,
                                                   UserDetailsService userDetailsService,
                                                   JwtTokenService jwtTokenService,
                                                   JsonMapper jsonMapper,
                                                   RefreshTokenService refreshTokenService,
                                                   RefreshTokenCookie refreshTokenCookie) throws Exception {
        JsonLoginFilter jsonLoginFilter = jsonLoginFilter(authenticationManager, jwtTokenService, jsonMapper,
                refreshTokenService, refreshTokenCookie);
        JwtAuthenticationFilter jwtAuthenticationFilter =
                new JwtAuthenticationFilter(jwtTokenService, userDetailsService);

        http
                // Cookie 接口由 RefreshTokenRequestFilter 检查 AJAX/Fetch Metadata；不开放 credential CORS。
                .csrf(AbstractHttpConfigurer::disable)
                .cors(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 未认证：返回 401 JSON
                .exceptionHandling(ex -> ex.authenticationEntryPoint(authenticationEntryPoint))
                // 授权配置
                .authorizeHttpRequests(auth -> auth
                        // 预检请求直接放行
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        // 放行 JSON 登录接口、节点启动拉取接口与错误页面；拉取接口自行校验 X-Webhook-Token
                        .requestMatchers(JsonLoginFilter.LOGIN_URL, "/internal/groovy-tools",
                                "/internal/resume-files", "/files/resumes/**", "/error").permitAll()
                        // 浏览器产物上传/下载：鉴权暂缓，当前与简历接口一样公开放行。
                        // 截图与聊天巡检产物含候选人隐私，正式启用前必须收紧这里并给上传接口加节点身份校验。
                        .requestMatchers("/internal/artifacts", "/files/artifacts/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/refresh", "/api/auth/logout").permitAll()
                        // 其他所有请求都需要携带有效的 Bearer 令牌
                        .anyRequest().authenticated()
                )
                // 先解析 Bearer 令牌，再处理 JSON 登录
                .addFilterBefore(new RefreshTokenRequestFilter(), UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(jsonLoginFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    /**
     * JSON 登录过滤器：成功返回访问令牌，失败返回错误说明，均为 JSON。
     */
    private static JsonLoginFilter jsonLoginFilter(AuthenticationManager authenticationManager,
                                                   JwtTokenService jwtTokenService,
                                                   JsonMapper jsonMapper,
                                                   RefreshTokenService refreshTokenService,
                                                   RefreshTokenCookie refreshTokenCookie) {
        JsonLoginFilter filter = new JsonLoginFilter(jsonMapper);
        filter.setAuthenticationManager(authenticationManager);
        filter.setAuthenticationSuccessHandler((request, response, authentication) -> {
            refreshTokenCookie.write(response, refreshTokenService.issue(authentication.getName()));
            writeLoginSuccess(jsonMapper, response, jwtTokenService, authentication);
        });
        filter.setAuthenticationFailureHandler((request, response, exception) ->
                writeLoginFailure(jsonMapper, response, exception));
        filter.afterPropertiesSet();
        return filter;
    }

    private static void writeLoginSuccess(JsonMapper jsonMapper,
                                          HttpServletResponse response,
                                          JwtTokenService jwtTokenService,
                                          Authentication authentication) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", HttpStatus.OK.value());
        body.put("message", "登录成功");
        body.put("username", authentication.getName());
        body.put("accessToken", jwtTokenService.issue(authentication.getName()));
        body.put("tokenType", "Bearer");
        body.put("expiresIn", jwtTokenService.expirationSeconds());
        writeJson(jsonMapper, response, HttpStatus.OK, body);
    }

    private static void writeLoginFailure(JsonMapper jsonMapper,
                                          HttpServletResponse response,
                                          AuthenticationException exception) throws IOException {
        HttpStatus status = HttpStatus.UNAUTHORIZED;
        String message = "用户名或密码错误";
        if (exception instanceof JsonLoginFilter.InvalidLoginRequestException) {
            status = HttpStatus.BAD_REQUEST;
            message = "登录请求格式不正确，请提交 JSON 请求体 {\"username\":\"...\",\"password\":\"...\"}";
        } else if (exception instanceof DisabledException) {
            message = "账号已被禁用，请联系管理员";
        } else if (exception instanceof LockedException) {
            message = "账号已被锁定，请联系管理员";
        } else if (exception instanceof InternalAuthenticationServiceException) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
            message = "认证服务暂时不可用，请稍后重试";
        }
        writeJson(jsonMapper, response, status, Map.of("code", status.value(), "message", message));
    }

    private static void writeJson(JsonMapper jsonMapper,
                                  HttpServletResponse response,
                                  HttpStatus status,
                                  Map<String, Object> body) throws IOException {
        response.setStatus(status.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        jsonMapper.writeValue(response.getOutputStream(), body);
    }

}
