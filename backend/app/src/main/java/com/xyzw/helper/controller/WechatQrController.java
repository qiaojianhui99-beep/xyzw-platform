package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.model.dto.TokenSummaryView;
import com.xyzw.helper.model.dto.WechatQrConfirmRequest;
import com.xyzw.helper.model.dto.WechatQrSessionView;
import com.xyzw.helper.security.AuthPrincipal;
import com.xyzw.helper.service.WechatQrService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * 微信扫码获取游戏 Token 接口（Phase 4 T1 · 方案 A）。
 * 所有上游交互与加密入库收口在服务端，响应体绝不暴露 wxCode、combUser 或明文凭据。
 */
@RestController
@RequestMapping("/api/v1/game-tokens/wechat-qr/sessions")
@Tag(name = "wechat-qr", description = "微信扫码获取游戏 Token")
public class WechatQrController {

    private final WechatQrService wechatQrService;

    public WechatQrController(WechatQrService wechatQrService) {
        this.wechatQrService = wechatQrService;
    }

    @PostMapping
    @Operation(summary = "创建微信扫码会话并获取二维码（按用户限流）")
    public ApiResponse<WechatQrSessionView> create(@AuthenticationPrincipal AuthPrincipal principal) {
        return ApiResponse.ok(wechatQrService.createSession(principal.userId()));
    }

    @GetMapping("/{sessionId}")
    @Operation(summary = "轮询扫码状态；扫码确认后返回可选游戏角色列表（不含凭据）")
    public ApiResponse<WechatQrSessionView> poll(@AuthenticationPrincipal AuthPrincipal principal,
                                                 @PathVariable UUID sessionId) {
        return ApiResponse.ok(wechatQrService.pollSession(principal.userId(), sessionId));
    }

    @PostMapping("/{sessionId}/confirm")
    @Operation(summary = "确认导入勾选的角色（后端换取凭据并 AES-GCM 加密入库）")
    public ApiResponse<List<TokenSummaryView>> confirm(@AuthenticationPrincipal AuthPrincipal principal,
                                                       @PathVariable UUID sessionId,
                                                       @Valid @RequestBody WechatQrConfirmRequest request) {
        return ApiResponse.ok(wechatQrService.confirmSession(principal.userId(), sessionId, request));
    }

    @DeleteMapping("/{sessionId}")
    @Operation(summary = "取消并销毁扫码会话")
    public ApiResponse<Void> cancel(@AuthenticationPrincipal AuthPrincipal principal,
                                    @PathVariable UUID sessionId) {
        wechatQrService.cancelSession(principal.userId(), sessionId);
        return ApiResponse.ok();
    }
}
