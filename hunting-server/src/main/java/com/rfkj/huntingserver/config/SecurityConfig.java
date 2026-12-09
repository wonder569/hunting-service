package com.rfkj.huntingserver.config;

import com.rfkj.huntingserver.repo.UserRepo;
import com.rfkj.huntingserver.service.JwtTokenService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.NoOpPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@Configuration
@EnableWebSecurity
public class SecurityConfig {
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
                                            UserDetailsService userDetailsService,
                                            JwtTokenService tokenService,
                                            ObjectMapper objectMapper) throws Exception {
        // 后台页面未登录时跳转登录页；REST 接口未登录时返回 JSON 401。
        AuthenticationEntryPoint loginEntryPoint = new LoginUrlAuthenticationEntryPoint("/admin/login");
        AuthenticationEntryPoint authenticationEntryPoint = (request, response, exception) -> {
            if (isAdminPageRequest(request)) {
                loginEntryPoint.commence(request, response, exception);
                return;
            }
            writeJson(response, HttpStatus.UNAUTHORIZED, Map.of("message", "请先登录"), objectMapper);
        };
        BearerAuthenticationFilter bearerFilter =
                new BearerAuthenticationFilter(tokenService, userDetailsService, authenticationEntryPoint);

        return http
                .csrf(csrf -> csrf.ignoringRequestMatchers("/login"))
                .formLogin(form -> form
                        .loginPage("/admin/login")
                        .loginProcessingUrl("/admin/login")
                        .defaultSuccessUrl("/admin/dashboard")
                        .failureUrl("/admin/login?error")
                        .permitAll())
                .httpBasic(basic -> basic.disable())
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(
                                "/", "/login", "/error", "/admin/login",
                                "/admin/assets/**", "/admin/css/**", "/admin/js/**").permitAll()
                        .requestMatchers("/admin/**").authenticated()
                        .anyRequest().authenticated())
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint(authenticationEntryPoint))
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .logoutSuccessHandler((request, response, authentication) ->
                                writeJson(response, HttpStatus.OK, Map.of("message", "退出成功"), objectMapper)))
                .addFilterBefore(bearerFilter, UsernamePasswordAuthenticationFilter.class)
                .build();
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
    PasswordEncoder passwordEncoder() {
        return NoOpPasswordEncoder.getInstance();
    }

    /**
     * 判断请求是否来自中后台页面（/admin/** 的 Thymeleaf 视图）。
     * 页面请求未登录时应跳转到登录页；其余 REST 接口返回 JSON 401。
     */
    private static boolean isAdminPageRequest(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        return path.startsWith("/admin/") && !path.startsWith("/admin/login");
    }

    private static void writeJson(jakarta.servlet.http.HttpServletResponse response,
                                  HttpStatus status,
                                  Object body,
                                  ObjectMapper objectMapper) throws IOException {
        try {
            response.setStatus(status.value());
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(response.getOutputStream(), body);
        } catch (JacksonException exception) {
            throw new IOException("Could not serialize security response", exception);
        }
    }
}
