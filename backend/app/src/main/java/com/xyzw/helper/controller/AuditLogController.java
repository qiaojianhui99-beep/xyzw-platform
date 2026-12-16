package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.model.dto.AuditLogPage;
import com.xyzw.helper.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 管理端审计查询；ADMIN 权限由 SecurityConfig `/api/v1/admin/**` 规则收口。 */
@RestController
@RequestMapping("/api/v1/admin/audit-logs")
@Tag(name = "admin-audit", description = "管理端审计日志")
@Validated
public class AuditLogController {

    private final AuditLogService auditLogService;

    public AuditLogController(AuditLogService auditLogService) {
        this.auditLogService = auditLogService;
    }

    @GetMapping
    @Operation(summary = "分页查询审计日志（用户/动作/时间范围过滤）")
    public ApiResponse<AuditLogPage> list(
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) @Size(max = 64) String action,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        return ApiResponse.ok(auditLogService.search(page, size, userId, action, from, to));
    }
}
