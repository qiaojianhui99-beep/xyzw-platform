package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 认证接口（T0 壳：仅 /auth/csrf；register/login/refresh/logout 于 T3~T6 实装）。
 */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "auth", description = "认证与会话")
public class AuthController {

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
}
