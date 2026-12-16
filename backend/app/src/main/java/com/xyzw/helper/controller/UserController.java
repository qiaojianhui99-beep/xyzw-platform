package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.model.dto.AuthPayload;
import com.xyzw.helper.model.dto.PasswordChangeRequest;
import com.xyzw.helper.model.dto.UserView;
import com.xyzw.helper.security.AuthPrincipal;
import com.xyzw.helper.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 用户接口：当前仅 /users/me 会话补偿查询（§3.7）。 */
@RestController
@RequestMapping("/api/v1/users")
@Tag(name = "users", description = "用户")
public class UserController {

    private final AuthService authService;

    public UserController(AuthService authService) {
        this.authService = authService;
    }

    @GetMapping("/me")
    @Operation(summary = "当前登录用户")
    public ApiResponse<UserView> me(@AuthenticationPrincipal AuthPrincipal principal) {
        return ApiResponse.ok(authService.me(principal));
    }

    @PostMapping("/me/password")
    @Operation(summary = "改密（全端失效，当前会话重签）")
    public ApiResponse<AuthPayload> changePassword(@Valid @RequestBody PasswordChangeRequest request,
                                                   HttpServletResponse httpResponse,
                                                   @AuthenticationPrincipal AuthPrincipal principal) {
        return ApiResponse.ok(authService.changePassword(principal, request, httpResponse));
    }
}
