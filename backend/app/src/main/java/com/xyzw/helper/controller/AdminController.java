package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.security.AuthPrincipal;
import com.xyzw.helper.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** 管理端接口（§3.6）：当前仅踢人。路由权限由 SecurityConfig hasRole("ADMIN") 收口。 */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "admin", description = "管理端")
public class AdminController {

    private final AuthService authService;

    public AdminController(AuthService authService) {
        this.authService = authService;
    }

    @DeleteMapping("/users/{userId}/sessions")
    @Operation(summary = "踢人：目标用户全端下线")
    public ApiResponse<Void> kick(@PathVariable UUID userId,
                                  @AuthenticationPrincipal AuthPrincipal principal) {
        authService.kickUser(principal.userId(), userId);
        authService.kickUserCleanup(userId);
        return ApiResponse.ok();
    }
}
