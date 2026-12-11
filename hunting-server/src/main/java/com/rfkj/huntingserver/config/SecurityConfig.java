package com.rfkj.huntingserver.config;


import com.rfkj.huntingserver.repo.UserRepo;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.NoOpPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableWebSecurity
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
                                                   LoginSuccessHandler loginSuccessHandler) throws Exception {
        http
                // 未认证：页面请求跳登录页，局部刷新/AJAX 返回 401
                .exceptionHandling(ex -> ex.authenticationEntryPoint(authenticationEntryPoint))
                // 授权配置
                .authorizeHttpRequests(auth -> auth
                        // 放行登录页面、静态资源、错误页面
                        .requestMatchers("/login", "/css/**", "/js/**", "/images/**", "/img/**",
                                "/vendor/**", "/jsx/**", "/*.css", "/*.js", "/favicon.ico", "/error").permitAll()
                        // 其他所有请求都需要认证
                        .anyRequest().authenticated()
                )
                // 表单登录配置
                .formLogin(form -> form
                        .loginPage("/login") // 自定义登录页路径
                        .loginProcessingUrl("/doLogin") // 登录表单提交的处理URL (默认是 /login)
                        .failureUrl("/login?error") // 登录失败后跳转的页面
                        // 登录成功：优先回 redirect 参数，其次 saved request，最后 /admin/dashboard
                        // 注意不要再调用 defaultSuccessUrl，否则会覆盖该 successHandler
                        .successHandler(loginSuccessHandler)
                        .usernameParameter("username") // 表单中用户名字段的名称
                        .passwordParameter("password") // 表单中密码字段的名称
                        .permitAll() // 允许所有用户访问登录相关接口
                )
                // 登出配置
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .logoutSuccessUrl("/login?logout")
                        .permitAll()
                );

        return http.build();
    }

}
