package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.common.RequestIds;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.exception.ThrowUtils;
import com.xyzw.helper.model.dto.UserStorageMetaView;
import com.xyzw.helper.model.dto.UserStoragePutRequest;
import com.xyzw.helper.model.dto.UserStorageView;
import com.xyzw.helper.security.AuthPrincipal;
import com.xyzw.helper.service.UserStorageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** 版本化云存储接口（T8）。 */
@RestController
@RequestMapping("/api/v1/user-storage")
@Tag(name = "user-storage", description = "版本化云同步")
public class UserStorageController {

    private final UserStorageService userStorageService;

    public UserStorageController(UserStorageService userStorageService) {
        this.userStorageService = userStorageService;
    }

    @GetMapping
    @Operation(summary = "键列表（仅元数据）")
    public ApiResponse<List<UserStorageMetaView>> list(@AuthenticationPrincipal AuthPrincipal principal) {
        return ApiResponse.ok(userStorageService.list(principal.userId()));
    }

    @GetMapping("/{key}")
    @Operation(summary = "读取键值")
    public ApiResponse<UserStorageView> get(@AuthenticationPrincipal AuthPrincipal principal,
                                            @PathVariable String key) {
        return ApiResponse.ok(userStorageService.get(principal.userId(), key));
    }

    @PutMapping("/{key}")
    @Operation(summary = "写入（If-Match: 裸整数版本；0 表示创建；冲突 409 + 最新版）")
    public ResponseEntity<ApiResponse<UserStorageView>> put(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String key,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @Valid @RequestBody UserStoragePutRequest request) {
        long expectedVersion = parseIfMatch(ifMatch);
        UserStorageService.PutResult result = userStorageService.put(
                principal.userId(), key, expectedVersion, request.value());
        if (result.conflict()) {
            ApiResponse<UserStorageView> conflict = new ApiResponse<>(
                    ErrorCode.STORAGE_VERSION_CONFLICT.name(),
                    ErrorCode.STORAGE_VERSION_CONFLICT.getMessage(),
                    result.view(), RequestIds.current());
            return ResponseEntity.status(ErrorCode.STORAGE_VERSION_CONFLICT.getHttpStatus()).body(conflict);
        }
        return ResponseEntity.ok(ApiResponse.ok(result.view()));
    }

    @DeleteMapping("/{key}")
    @Operation(summary = "删除键值（可选 If-Match 乐观锁；冲突 409 + 最新版；不存在 404）")
    public ResponseEntity<ApiResponse<UserStorageView>> delete(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable String key,
            @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        Long expectedVersion = (ifMatch == null || ifMatch.isBlank()) ? null : parseIfMatch(ifMatch);
        UserStorageService.PutResult result = userStorageService.delete(principal.userId(), key, expectedVersion);
        if (result.conflict()) {
            ApiResponse<UserStorageView> conflict = new ApiResponse<>(
                    ErrorCode.STORAGE_VERSION_CONFLICT.name(),
                    ErrorCode.STORAGE_VERSION_CONFLICT.getMessage(),
                    result.view(), RequestIds.current());
            return ResponseEntity.status(ErrorCode.STORAGE_VERSION_CONFLICT.getHttpStatus()).body(conflict);
        }
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    private static long parseIfMatch(String ifMatch) {
        ThrowUtils.throwIf(ifMatch == null || ifMatch.isBlank(), ErrorCode.BAD_REQUEST, "缺少 If-Match 版本号");
        long version;
        try {
            version = Long.parseLong(ifMatch.trim());
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "If-Match 须为整数版本号");
        }
        ThrowUtils.throwIf(version < 0, ErrorCode.VALIDATION_FAILED, "If-Match 须为非负整数");
        return version;
    }
}
