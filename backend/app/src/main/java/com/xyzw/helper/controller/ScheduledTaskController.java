package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.model.dto.CreateTaskRunRequest;
import com.xyzw.helper.model.dto.ScheduledTaskRequest;
import com.xyzw.helper.model.dto.ScheduledTaskView;
import com.xyzw.helper.model.dto.TaskRunView;
import com.xyzw.helper.security.AuthPrincipal;
import com.xyzw.helper.service.ScheduledTaskService;
import com.xyzw.helper.service.TaskRunService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** 计划任务接口（T6）。 */
@RestController
@RequestMapping("/api/v1/scheduled-tasks")
@Tag(name = "scheduled-tasks", description = "计划任务")
public class ScheduledTaskController {

    private final ScheduledTaskService scheduledTaskService;
    private final TaskRunService taskRunService;

    public ScheduledTaskController(ScheduledTaskService scheduledTaskService, TaskRunService taskRunService) {
        this.scheduledTaskService = scheduledTaskService;
        this.taskRunService = taskRunService;
    }

    @GetMapping("/cron-zone")
    @Operation(summary = "当前服务端计划任务时区")
    public ApiResponse<String> cronZone(@AuthenticationPrincipal AuthPrincipal principal) {
        return ApiResponse.ok(scheduledTaskService.cronZone());
    }

    @GetMapping
    @Operation(summary = "计划任务列表（默认隐藏已删除；includeArchived=true 包含历史归档）")
    public ApiResponse<List<ScheduledTaskView>> list(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam(defaultValue = "false") boolean includeArchived) {
        return ApiResponse.ok(scheduledTaskService.list(principal.userId(), includeArchived));
    }

    @PostMapping
    @Operation(summary = "创建计划任务")
    public ApiResponse<ScheduledTaskView> create(@AuthenticationPrincipal AuthPrincipal principal,
                                                 @Valid @RequestBody ScheduledTaskRequest request) {
        return ApiResponse.ok(scheduledTaskService.create(principal.userId(), request));
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新计划任务（模板/cron/目标集合整体替换）")
    public ApiResponse<ScheduledTaskView> update(@AuthenticationPrincipal AuthPrincipal principal,
                                                 @PathVariable UUID id,
                                                 @Valid @RequestBody ScheduledTaskRequest request) {
        return ApiResponse.ok(scheduledTaskService.update(principal.userId(), id, request));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除计划任务")
    public ApiResponse<Void> delete(@AuthenticationPrincipal AuthPrincipal principal,
                                    @PathVariable UUID id) {
        scheduledTaskService.delete(principal.userId(), id);
        return ApiResponse.ok();
    }

    @PostMapping("/{id}/pause")
    @Operation(summary = "暂停（ENABLED → PAUSED）")
    public ApiResponse<ScheduledTaskView> pause(@AuthenticationPrincipal AuthPrincipal principal,
                                                @PathVariable UUID id) {
        return ApiResponse.ok(scheduledTaskService.pause(principal.userId(), id));
    }

    @PostMapping("/{id}/resume")
    @Operation(summary = "恢复（PAUSED → ENABLED）")
    public ApiResponse<ScheduledTaskView> resume(@AuthenticationPrincipal AuthPrincipal principal,
                                                 @PathVariable UUID id) {
        return ApiResponse.ok(scheduledTaskService.resume(principal.userId(), id));
    }

    @PostMapping("/{id}/runs")
    @Operation(summary = "按计划时间生成 Run（幂等锚点；重复 409 TASK_RUN_DUPLICATE）")
    public ApiResponse<TaskRunView> createRun(@AuthenticationPrincipal AuthPrincipal principal,
                                              @PathVariable UUID id,
                                              @Valid @RequestBody CreateTaskRunRequest request) {
        return ApiResponse.ok(taskRunService.createRun(principal.userId(), id, request.scheduledFor()));
    }
}
