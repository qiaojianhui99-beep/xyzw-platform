package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.model.dto.TokenGroupCreateRequest;
import com.xyzw.helper.model.dto.TokenGroupMemberRequest;
import com.xyzw.helper.model.dto.TokenGroupView;
import com.xyzw.helper.model.dto.TokenImportPreviewResult;
import com.xyzw.helper.model.dto.TokenImportRequest;
import com.xyzw.helper.model.dto.TokenRevealView;
import com.xyzw.helper.model.dto.TokenSummaryView;
import com.xyzw.helper.model.dto.TokenUpdateRequest;
import com.xyzw.helper.security.AuthPrincipal;
import com.xyzw.helper.service.TokenVaultService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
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

/** Token 保险箱接口（Phase 3 T3）；全部要求 Bearer 认证，userId 只取自 @AuthenticationPrincipal。 */
@RestController
@RequestMapping("/api/v1/game-tokens")
@Tag(name = "game-tokens", description = "游戏凭证保险箱")
public class GameTokenController {

    private final TokenVaultService tokenVaultService;

    public GameTokenController(TokenVaultService tokenVaultService) {
        this.tokenVaultService = tokenVaultService;
    }

    @GetMapping
    @Operation(summary = "掩码列表（不含 credential）")
    public ApiResponse<List<TokenSummaryView>> list(@AuthenticationPrincipal AuthPrincipal principal) {
        return ApiResponse.ok(tokenVaultService.list(principal.userId()));
    }

    @PostMapping("/import/preview")
    @Operation(summary = "导入预览：解析并判重，不入库")
    public ApiResponse<TokenImportPreviewResult> preview(@AuthenticationPrincipal AuthPrincipal principal,
                                                         @Valid @RequestBody TokenImportRequest request) {
        return ApiResponse.ok(tokenVaultService.preview(principal.userId(), request));
    }

    @PostMapping("/import/confirm")
    @Operation(summary = "确认导入：加密入库，重复指纹返回 TOKEN_DUPLICATE")
    public ApiResponse<List<TokenSummaryView>> confirm(@AuthenticationPrincipal AuthPrincipal principal,
                                                       @Valid @RequestBody TokenImportRequest request) {
        return ApiResponse.ok(tokenVaultService.confirmImport(principal.userId(), request));
    }

    @PostMapping("/{id}/reveal")
    @Operation(summary = "明文揭示：限流 + 强制审计 + 不缓存")
    public ResponseEntity<ApiResponse<TokenRevealView>> reveal(@AuthenticationPrincipal AuthPrincipal principal,
                                                               @PathVariable UUID id) {
        TokenRevealView view = tokenVaultService.reveal(principal.userId(), id);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(ApiResponse.ok(view));
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新平台/账号，credential 非空时轮换凭据")
    public ApiResponse<TokenSummaryView> update(@AuthenticationPrincipal AuthPrincipal principal,
                                                @PathVariable UUID id,
                                                @Valid @RequestBody TokenUpdateRequest request) {
        return ApiResponse.ok(tokenVaultService.update(principal.userId(), id, request));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "软删除（status=REVOKED）")
    public ApiResponse<Void> delete(@AuthenticationPrincipal AuthPrincipal principal,
                                    @PathVariable UUID id) {
        tokenVaultService.delete(principal.userId(), id);
        return ApiResponse.ok();
    }

    @GetMapping("/groups")
    @Operation(summary = "分组列表（含成员 token id）")
    public ApiResponse<List<TokenGroupView>> listGroups(@AuthenticationPrincipal AuthPrincipal principal) {
        return ApiResponse.ok(tokenVaultService.listGroups(principal.userId()));
    }

    @PostMapping("/groups")
    @Operation(summary = "创建分组")
    public ApiResponse<TokenGroupView> createGroup(@AuthenticationPrincipal AuthPrincipal principal,
                                                   @Valid @RequestBody TokenGroupCreateRequest request) {
        return ApiResponse.ok(tokenVaultService.createGroup(principal.userId(), request));
    }

    @DeleteMapping("/groups/{groupId}")
    @Operation(summary = "删除分组")
    public ApiResponse<Void> deleteGroup(@AuthenticationPrincipal AuthPrincipal principal,
                                         @PathVariable UUID groupId) {
        tokenVaultService.deleteGroup(principal.userId(), groupId);
        return ApiResponse.ok();
    }

    @PostMapping("/groups/{groupId}/members")
    @Operation(summary = "添加分组员（仅本人 token）")
    public ApiResponse<Void> addGroupMember(@AuthenticationPrincipal AuthPrincipal principal,
                                            @PathVariable UUID groupId,
                                            @Valid @RequestBody TokenGroupMemberRequest request) {
        tokenVaultService.addGroupMember(principal.userId(), groupId, request.tokenId());
        return ApiResponse.ok();
    }

    @DeleteMapping("/groups/{groupId}/members/{tokenId}")
    @Operation(summary = "移除分组成员")
    public ApiResponse<Void> removeGroupMember(@AuthenticationPrincipal AuthPrincipal principal,
                                               @PathVariable UUID groupId,
                                               @PathVariable UUID tokenId) {
        tokenVaultService.removeGroupMember(principal.userId(), groupId, tokenId);
        return ApiResponse.ok();
    }
}
