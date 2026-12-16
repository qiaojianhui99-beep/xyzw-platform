package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.model.dto.TaskLogView;
import com.xyzw.helper.model.dto.TaskRunDetailView;
import com.xyzw.helper.model.dto.TaskRunPage;
import com.xyzw.helper.security.AuthPrincipal;
import com.xyzw.helper.service.TaskRunService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Run 查询与取消（T7）；生成入口挂在计划任务下 `POST /api/v1/scheduled-tasks/{id}/runs`。 */
@RestController
@RequestMapping("/api/v1/task-runs")
@Tag(name = "task-runs", description = "任务运行")
@Validated
public class TaskRunController {

    private final TaskRunService taskRunService;

    public TaskRunController(TaskRunService taskRunService) {
        this.taskRunService = taskRunService;
    }

    @GetMapping
    @Operation(summary = "按计划任务分页查询 Run")
    public ApiResponse<TaskRunPage> list(@AuthenticationPrincipal AuthPrincipal principal,
                                         @RequestParam UUID taskId,
                                         @RequestParam(defaultValue = "1") @Min(1) int page,
                                         @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(taskRunService.listByTask(principal.userId(), taskId, page, size));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Run 详情（含 steps）")
    public ApiResponse<TaskRunDetailView> detail(@AuthenticationPrincipal AuthPrincipal principal,
                                                 @PathVariable UUID id) {
        return ApiResponse.ok(taskRunService.getRun(principal.userId(), id));
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "取消 Run（仅 PENDING/RUNNING）")
    public ApiResponse<TaskRunDetailView> cancel(@AuthenticationPrincipal AuthPrincipal principal,
                                                 @PathVariable UUID id) {
        return ApiResponse.ok(taskRunService.cancel(principal.userId(), id));
    }

    @GetMapping("/{id}/logs")
    @Operation(summary = "增量查询任务日志（afterSeq 之后）")
    public ApiResponse<List<TaskLogView>> logs(@AuthenticationPrincipal AuthPrincipal principal,
                                                @PathVariable UUID id,
                                                @RequestParam(defaultValue = "0") @Min(0) long afterSeq,
                                                @RequestParam(defaultValue = "200") @Min(1) @Max(500) int limit) {
        return ApiResponse.ok(taskRunService.listLogs(principal.userId(), id, afterSeq, limit));
    }

    @GetMapping("/{id}/events")
    @Operation(summary = "实时日志 SSE 骨架（Phase 5 实装；当前归属校验后返回 501）")
    public ApiResponse<Void> events(@AuthenticationPrincipal AuthPrincipal principal,
                                    @PathVariable UUID id) {
        taskRunService.ensureOwned(principal.userId(), id);
        throw new BusinessException(ErrorCode.SSE_NOT_IMPLEMENTED);
    }
}
