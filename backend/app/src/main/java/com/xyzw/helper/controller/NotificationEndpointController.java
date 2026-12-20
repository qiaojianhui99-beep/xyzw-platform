package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.model.dto.NotificationEndpointCreateRequest;
import com.xyzw.helper.model.dto.NotificationEndpointUpdateRequest;
import com.xyzw.helper.model.dto.NotificationEndpointView;
import com.xyzw.helper.notification.NotificationEndpointService;
import com.xyzw.helper.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** 用户级通知端点接口（Phase 8 P8-3.2）：只返回脱敏视图，URL 永不回显。 */
@RestController
@RequestMapping("/api/v1/notification-endpoints")
@Tag(name = "notification-endpoints", description = "任务异常与凭据失效 Webhook 通知")
public class NotificationEndpointController {

    private final NotificationEndpointService service;

    public NotificationEndpointController(NotificationEndpointService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "通知端点列表（仅主机与尾号）")
    public ApiResponse<List<NotificationEndpointView>> list(@AuthenticationPrincipal AuthPrincipal principal) {
        return ApiResponse.ok(service.list(principal.userId()));
    }

    @PostMapping
    @Operation(summary = "创建通知端点（URL 加密保存）")
    public ApiResponse<NotificationEndpointView> create(@AuthenticationPrincipal AuthPrincipal principal,
                                                        @Valid @RequestBody NotificationEndpointCreateRequest request) {
        return ApiResponse.ok(service.create(principal.userId(), request));
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新通知端点（可选更新 URL/启停/名称）")
    public ApiResponse<NotificationEndpointView> update(@AuthenticationPrincipal AuthPrincipal principal,
                                                        @PathVariable UUID id,
                                                        @Valid @RequestBody NotificationEndpointUpdateRequest request) {
        return ApiResponse.ok(service.update(principal.userId(), id, request));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除通知端点")
    public ApiResponse<Void> delete(@AuthenticationPrincipal AuthPrincipal principal,
                                    @PathVariable UUID id) {
        service.delete(principal.userId(), id);
        return ApiResponse.ok();
    }
}
