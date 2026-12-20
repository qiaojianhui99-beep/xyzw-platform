package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.model.dto.DashboardOverviewView;
import com.xyzw.helper.security.AuthPrincipal;
import com.xyzw.helper.service.DashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** P8-3.4 控制台聚合接口：只返回当前用户数据。 */
@RestController
@RequestMapping("/api/v1/dashboard")
@Tag(name = "dashboard", description = "控制台概览与异常提醒")
public class DashboardController {

    private final DashboardService dashboardService;

    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping("/overview")
    @Operation(summary = "控制台聚合概览（Token/计划/Run 趋势/UNKNOWN/EXPIRED）")
    public ApiResponse<DashboardOverviewView> overview(@AuthenticationPrincipal AuthPrincipal principal) {
        return ApiResponse.ok(dashboardService.overview(principal.userId()));
    }
}
