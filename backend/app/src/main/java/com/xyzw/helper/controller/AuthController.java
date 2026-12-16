package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.config.XyzwSecurityProperties;
import com.xyzw.helper.model.dto.AuthPayload;
import com.xyzw.helper.model.dto.LoginRequest;
import com.xyzw.helper.model.dto.RegisterRequest;
import com.xyzw.helper.model.dto.RegisterResult;
import com.xyzw.helper.service.AuthService;
import com.xyzw.helper.support.SourceIp;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 认证接口（T3/T5 实装）：csrf/register/login/refresh/logout。
 * CSRF 仅覆盖本控制器前缀的 POST（Cookie 双提交，见 SecurityConfig）。
 */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "auth", description = "认证与会话")
public class AuthController {

    private final AuthService authService;
    private final XyzwSecurityProperties securityProperties;

    public AuthController(AuthService authService, XyzwSecurityProperties securityProperties) {
        this.authService = authService;
        this.securityProperties = securityProperties;
    }

    /**
     * 确保 XSRF-TOKEN Cookie 存在（CookieCsrfTokenRepository 双提交模式）。
     * 访问 deferred CsrfToken 触发令牌生成与 Cookie 写入；响应只返回契约字段，不回显 token 值。
     */
    @GetMapping("/csrf")
    @Operation(summary = "获取 CSRF Cookie（幂等，无认证）")
    public ApiResponse<Map<String, String>> csrf(HttpServletRequest request) {
        CsrfToken token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        if (token != null) {
            token.getToken();
        }
        return ApiResponse.ok(Map.of(
                "headerName", "X-XSRF-TOKEN",
                "cookieName", "XSRF-TOKEN"));
    }

    @PostMapping("/register")
    @Operation(summary = "注册（不发 Token，引导登录）")
    public ApiResponse<RegisterResult> register(@Valid @RequestBody RegisterRequest request,
                                                HttpServletRequest httpRequest) {
        return ApiResponse.ok(authService.register(request,
                SourceIp.of(httpRequest, securityProperties.trustForwardedFor())));
    }

    @PostMapping("/login")
    @Operation(summary = "登录（下发 Refresh Cookie + Access Token）")
    public ApiResponse<AuthPayload> login(@Valid @RequestBody LoginRequest request,
                                          HttpServletRequest httpRequest,
                                          HttpServletResponse httpResponse) {
        return ApiResponse.ok(authService.login(request,
                SourceIp.of(httpRequest, securityProperties.trustForwardedFor()), httpResponse));
    }

    @PostMapping("/refresh")
    @Operation(summary = "无感刷新（Cookie 轮换，不走 Bearer）")
    public ApiResponse<AuthPayload> refresh(HttpServletRequest httpRequest,
                                            HttpServletResponse httpResponse) {
        return ApiResponse.ok(authService.refresh(httpRequest, httpResponse));
    }

    @PostMapping("/logout")
    @Operation(summary = "安全退出（幂等，清 Refresh Cookie）")
    public ApiResponse<Void> logout(HttpServletRequest httpRequest,
                                    HttpServletResponse httpResponse,
                                    @AuthenticationPrincipal com.xyzw.helper.security.AuthPrincipal principal) {
        authService.logout(httpRequest, httpResponse, principal);
        return ApiResponse.ok();
    }
}
