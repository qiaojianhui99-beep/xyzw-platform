package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.model.dto.TaskTemplateRequest;
import com.xyzw.helper.model.dto.TaskTemplateView;
import com.xyzw.helper.security.AuthPrincipal;
import com.xyzw.helper.service.TaskTemplateService;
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

/** 任务模板接口（T6）。 */
@RestController
@RequestMapping("/api/v1/task-templates")
@Tag(name = "task-templates", description = "任务模板")
public class TaskTemplateController {

    private final TaskTemplateService taskTemplateService;

    public TaskTemplateController(TaskTemplateService taskTemplateService) {
        this.taskTemplateService = taskTemplateService;
    }

    @GetMapping
    @Operation(summary = "模板列表（默认隐藏已删除；includeDeleted=true 供历史 Run 展示）")
    public ApiResponse<List<TaskTemplateView>> list(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam(defaultValue = "false") boolean includeDeleted) {
        return ApiResponse.ok(taskTemplateService.list(principal.userId(), includeDeleted));
    }

    @PostMapping
    @Operation(summary = "创建模板")
    public ApiResponse<TaskTemplateView> create(@AuthenticationPrincipal AuthPrincipal principal,
                                                @Valid @RequestBody TaskTemplateRequest request) {
        return ApiResponse.ok(taskTemplateService.create(principal.userId(), request));
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新模板")
    public ApiResponse<TaskTemplateView> update(@AuthenticationPrincipal AuthPrincipal principal,
                                                @PathVariable UUID id,
                                                @Valid @RequestBody TaskTemplateRequest request) {
        return ApiResponse.ok(taskTemplateService.update(principal.userId(), id, request));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除模板（被计划引用时 409）")
    public ApiResponse<Void> delete(@AuthenticationPrincipal AuthPrincipal principal,
                                    @PathVariable UUID id) {
        taskTemplateService.delete(principal.userId(), id);
        return ApiResponse.ok();
    }
}
