package com.xyzw.helper.config;

import com.xyzw.helper.common.RequestIdFilter;
import com.xyzw.helper.security.AuthEntryPoint;
import com.xyzw.helper.security.JwtAuthenticationFilter;
import com.xyzw.helper.security.RestAccessDeniedHandler;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * 安全配置统一收口：SecurityFilterChain、CSRF（双提交，仅 /api/v1/auth/** 的 POST）、JSON 401/403、
 * JWT 过滤器（T4）。默认 logout 表单行为不启用（退出走 POST /api/v1/auth/logout 业务接口）。
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties({XyzwSecurityProperties.class, XyzwTokenCryptoProperties.class})
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   AuthEntryPoint authEntryPoint,
                                                   RestAccessDeniedHandler accessDeniedHandler,
                                                   JwtAuthenticationFilter jwtAuthenticationFilter) throws Exception {
        http
                .csrf(csrf -> csrf
                        .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                        .requireCsrfProtectionMatcher(authPostMatcher()))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                                "/api/v1/auth/refresh", "/api/v1/auth/logout").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf", "/api/v1/meta/health",
                                "/actuator/health", "/actuator/prometheus").permitAll()
                        // 容器错误分发（如 SSE 客户端断开后的 async error dispatch）不带业务鉴权头
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/api/v1/admin/**")
                        .hasRole("ADMIN")
                        .anyRequest().authenticated())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(authEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /** BCrypt 强度 10，与迁移种子账号及设计文档一致。 */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }

    /**
     * 占位 UserDetailsService：本系统全部经 JWT 过滤器认证，不使用表单/内存用户；
     * 声明该 Bean 同时避免 Boot 生成随机默认密码的告警。
     */
    @Bean
    public UserDetailsService userDetailsService() {
        return username -> {
            throw new org.springframework.security.core.userdetails.UsernameNotFoundException(
                    "本地登录由 /api/v1/auth/login 提供");
        };
    }

    /** 仅对 /api/v1/auth/** 的 POST 强制 CSRF 双提交校验；其余接口走 Bearer，不依赖 Cookie 认证。 */
    private static RequestMatcher authPostMatcher() {
        return (HttpServletRequest request) ->
                "POST".equalsIgnoreCase(request.getMethod())
                        && request.getRequestURI().startsWith("/api/v1/auth/");
    }

    /** RequestIdFilter 注册为最高优先级，先于 Security 过滤链执行。 */
    @Bean
    public FilterRegistrationBean<RequestIdFilter> requestIdFilterRegistration() {
        FilterRegistrationBean<RequestIdFilter> registration = new FilterRegistrationBean<>(new RequestIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.addUrlPatterns("/*");
        return registration;
    }
}
