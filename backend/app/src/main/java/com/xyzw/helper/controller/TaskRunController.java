package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.model.dto.BatchRunRequest;
import com.xyzw.helper.model.dto.TaskRunView;
import com.xyzw.helper.model.dto.TaskLogView;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.RequestBody;
import com.xyzw.helper.model.dto.TaskRunDetailView;
import com.xyzw.helper.model.dto.TaskRunPage;
import com.xyzw.helper.security.AuthPrincipal;
import com.xyzw.helper.service.TaskRunService;
import com.xyzw.helper.task.TaskRunEventStreamService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.UUID;

/** Run 查询与取消（T7）；生成入口挂在计划任务下 `POST /api/v1/scheduled-tasks/{id}/runs`。 */
@RestController
@RequestMapping("/api/v1/task-runs")
@Tag(name = "task-runs", description = "任务运行")
@Validated
public class TaskRunController {

    private final TaskRunService taskRunService;
    private final TaskRunEventStreamService eventStreamService;

    public TaskRunController(TaskRunService taskRunService, TaskRunEventStreamService eventStreamService) {
        this.taskRunService = taskRunService;
        this.eventStreamService = eventStreamService;
    }

    @PostMapping("/batch")
    @Operation(summary = "立即执行一次批量日常")
    public ApiResponse<TaskRunView> createBatch(@AuthenticationPrincipal AuthPrincipal principal,
                                                 @Valid @RequestBody BatchRunRequest request) {
        return ApiResponse.ok(taskRunService.createBatch(principal.userId(), request));
    }

    @GetMapping("/batch")
    @Operation(summary = "分页查询当前用户的批量日常记录")
    public ApiResponse<TaskRunPage> batches(@AuthenticationPrincipal AuthPrincipal principal,
                                            @RequestParam(defaultValue = "1") @Min(1) int page,
                                            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(taskRunService.listBatches(principal.userId(), page, size));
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

    @GetMapping(value = "/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "实时日志 SSE（Bearer 鉴权；事件 id=seq，支持 Last-Event-ID 断线补齐）")
    public ResponseEntity<SseEmitter> events(@AuthenticationPrincipal AuthPrincipal principal,
                                             @PathVariable UUID id,
                                             @RequestHeader(value = "Last-Event-ID", required = false)
                                             String lastEventIdHeader,
                                             @RequestParam(value = "afterSeq", required = false)
                                             @Min(0) Long afterSeq) {
        taskRunService.ensureOwned(principal.userId(), id);
        long lastEventId = parseLastEventId(lastEventIdHeader, afterSeq);
        SseEmitter emitter = eventStreamService.openStream(id, lastEventId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache())
                .header("X-Accel-Buffering", "no")
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .body(emitter);
    }

    private static long parseLastEventId(String header, Long afterSeq) {
        String raw = header;
        if (raw == null || raw.isBlank()) {
            return afterSeq == null ? 0L : afterSeq;
        }
        try {
            long parsed = Long.parseLong(raw.trim());
            if (parsed < 0) {
                throw new NumberFormatException("negative");
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Last-Event-ID 不合法");
        }
    }
}
