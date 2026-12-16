package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.model.dto.GameRoleRequest;
import com.xyzw.helper.model.dto.GameRoleView;
import com.xyzw.helper.security.AuthPrincipal;
import com.xyzw.helper.service.GameRoleService;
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

/** 游戏角色接口（T5）：嵌套在本人 token 下，归属校验由服务层统一执行。 */
@RestController
@RequestMapping("/api/v1/game-tokens/{tokenId}/roles")
@Tag(name = "game-roles", description = "游戏内角色")
public class GameRoleController {

    private final GameRoleService gameRoleService;

    public GameRoleController(GameRoleService gameRoleService) {
        this.gameRoleService = gameRoleService;
    }

    @GetMapping
    @Operation(summary = "角色列表")
    public ApiResponse<List<GameRoleView>> list(@AuthenticationPrincipal AuthPrincipal principal,
                                                 @PathVariable UUID tokenId) {
        return ApiResponse.ok(gameRoleService.list(principal.userId(), tokenId));
    }

    @PostMapping
    @Operation(summary = "创建角色")
    public ApiResponse<GameRoleView> create(@AuthenticationPrincipal AuthPrincipal principal,
                                             @PathVariable UUID tokenId,
                                             @Valid @RequestBody GameRoleRequest request) {
        return ApiResponse.ok(gameRoleService.create(principal.userId(), tokenId, request));
    }

    @PutMapping("/{roleId}")
    @Operation(summary = "更新角色")
    public ApiResponse<GameRoleView> update(@AuthenticationPrincipal AuthPrincipal principal,
                                             @PathVariable UUID tokenId, @PathVariable UUID roleId,
                                             @Valid @RequestBody GameRoleRequest request) {
        return ApiResponse.ok(gameRoleService.update(principal.userId(), tokenId, roleId, request));
    }

    @DeleteMapping("/{roleId}")
    @Operation(summary = "删除角色")
    public ApiResponse<Void> delete(@AuthenticationPrincipal AuthPrincipal principal,
                                     @PathVariable UUID tokenId, @PathVariable UUID roleId) {
        gameRoleService.delete(principal.userId(), tokenId, roleId);
        return ApiResponse.ok();
    }
}
