package com.xyzw.helper.service;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.exception.ThrowUtils;
import com.xyzw.helper.mapper.ScheduledTaskMapper;
import com.xyzw.helper.mapper.ScheduledTaskRunMapper;
import com.xyzw.helper.mapper.TaskLogMapper;
import com.xyzw.helper.mapper.TaskRunStepMapper;
import com.xyzw.helper.model.dto.TaskLogView;
import com.xyzw.helper.model.dto.TaskRunDetailView;
import com.xyzw.helper.model.dto.TaskRunPage;
import com.xyzw.helper.model.dto.TaskRunStepView;
import com.xyzw.helper.model.dto.TaskRunView;
import com.xyzw.helper.model.entity.ScheduledTaskRunEntity;
import com.xyzw.helper.model.entity.TaskLogEntity;
import com.xyzw.helper.model.entity.TaskRunStepEntity;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Run 状态机骨架（T7）。
 * 状态流转全部为乐观条件 UPDATE（WHERE status = 期望值）；非法流转统一 409 RUN_STATE_TRANSITION_INVALID。
 * 领取执行归 Phase 5 Worker；本阶段提供生成、取消、查询与供 Worker 调用的 start/finish/timeout 原语。
 */
@Service
public class TaskRunService {

    private static final String UK_RUNS_IDEMPOTENT = "uk_runs_idempotent";

    private final ScheduledTaskRunMapper runMapper;
    private final ScheduledTaskMapper taskMapper;
    private final TaskRunStepMapper stepMapper;
    private final TaskLogMapper logMapper;
    private final ObjectMapper objectMapper;

    public TaskRunService(ScheduledTaskRunMapper runMapper, ScheduledTaskMapper taskMapper,
                          TaskRunStepMapper stepMapper, TaskLogMapper logMapper,
                          ObjectMapper objectMapper) {
        this.runMapper = runMapper;
        this.taskMapper = taskMapper;
        this.stepMapper = stepMapper;
        this.logMapper = logMapper;
        this.objectMapper = objectMapper;
    }

    /** 按 (task_id, scheduled_for) 唯一约束幂等生成 PENDING Run；重复生成返回 409 TASK_RUN_DUPLICATE。 */
    @Transactional
    public TaskRunView createRun(UUID userId, UUID taskId, OffsetDateTime scheduledFor) {
        ThrowUtils.throwIf(taskMapper.findOwnedById(taskId, userId) == null,
                ErrorCode.SCHEDULED_TASK_NOT_FOUND);
        UUID runId = UUID.randomUUID();
        try {
            runMapper.insertRun(runId, taskId, scheduledFor);
        } catch (DataIntegrityViolationException e) {
            if (isConstraint(e, UK_RUNS_IDEMPOTENT)) {
                throw new BusinessException(ErrorCode.TASK_RUN_DUPLICATE);
            }
            throw e;
        }
        return toView(runMapper.findOwnedById(runId, userId));
    }

    public TaskRunPage listByTask(UUID userId, UUID taskId, int page, int size) {
        ThrowUtils.throwIf(taskMapper.findOwnedById(taskId, userId) == null,
                ErrorCode.SCHEDULED_TASK_NOT_FOUND);
        long total = runMapper.countByTaskId(taskId);
        long offset = (long) (page - 1) * size;
        List<TaskRunView> records = runMapper.findByTaskId(taskId, size, offset)
                .stream().map(TaskRunService::toView).toList();
        return new TaskRunPage(records, total, page, size);
    }

    public TaskRunDetailView getRun(UUID userId, UUID runId) {
        ScheduledTaskRunEntity run = requireOwnedRun(userId, runId);
        List<TaskRunStepView> steps = stepMapper.findByRunId(runId).stream()
                .map(step -> toStepView(step)).toList();
        return new TaskRunDetailView(run.getId(), run.getTaskId(), run.getScheduledFor(),
                run.getStatus(), run.getWorkerId(), run.getLeaseOwner(), run.getLeaseUntil(),
                run.getStartedAt(), run.getFinishedAt(), steps);
    }

    public void ensureOwned(UUID userId, UUID runId) {
        requireOwnedRun(userId, runId);
    }

    /** 取消：仅 PENDING / RUNNING 可取消；终态再次取消 → 409。 */
    @Transactional
    public TaskRunDetailView cancel(UUID userId, UUID runId) {
        int updated = runMapper.cancelOwned(runId, userId);
        if (updated == 0) {
            requireOwnedRun(userId, runId);
            throw new BusinessException(ErrorCode.RUN_STATE_TRANSITION_INVALID);
        }
        return getRun(userId, runId);
    }

    /** 日志增量查询（供轮询降级与 SSE Last-Event-ID 补齐复用）；limit 上限由 Controller 校验。 */
    public List<TaskLogView> listLogs(UUID userId, UUID runId, long afterSeq, int limit) {
        requireOwnedRun(userId, runId);
        return logMapper.findAfterSeq(runId, afterSeq, limit).stream()
                .map(TaskRunService::toLogView).toList();
    }

    /** Worker 领取原语：PENDING → RUNNING。 */
    @Transactional
    public void startRun(UUID runId, String workerId, OffsetDateTime leaseUntil) {
        ThrowUtils.throwIf(workerId == null || workerId.isBlank() || leaseUntil == null,
                ErrorCode.BAD_REQUEST, "领取参数不完整");
        ThrowUtils.throwIf(runMapper.start(runId, workerId, leaseUntil) == 0,
                ErrorCode.RUN_STATE_TRANSITION_INVALID);
    }

    /** Worker 完成原语：RUNNING → SUCCEEDED / FAILED。 */
    @Transactional
    public void finishRun(UUID runId, String targetStatus) {
        ThrowUtils.throwIf(!"SUCCEEDED".equals(targetStatus) && !"FAILED".equals(targetStatus),
                ErrorCode.BAD_REQUEST, "目标状态不合法");
        ThrowUtils.throwIf(runMapper.finish(runId, targetStatus) == 0,
                ErrorCode.RUN_STATE_TRANSITION_INVALID);
    }

    /** 租约回收器超时原语：RUNNING → TIMEOUT。 */
    @Transactional
    public void timeoutRun(UUID runId) {
        ThrowUtils.throwIf(runMapper.timeout(runId) == 0, ErrorCode.RUN_STATE_TRANSITION_INVALID);
    }

    private ScheduledTaskRunEntity requireOwnedRun(UUID userId, UUID runId) {
        ScheduledTaskRunEntity run = runMapper.findOwnedById(runId, userId);
        ThrowUtils.throwIf(run == null, ErrorCode.TASK_RUN_NOT_FOUND);
        return run;
    }

    private TaskRunStepView toStepView(TaskRunStepEntity step) {
        return new TaskRunStepView(step.getId(), step.getStepNo(), step.getName(), step.getStatus(),
                parseCheckpoint(step.getCheckpoint()), step.getUpdatedAt());
    }

    private JsonNode parseCheckpoint(String checkpoint) {
        if (checkpoint == null || checkpoint.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(checkpoint);
        } catch (RuntimeException e) {
            throw new IllegalStateException("步骤检查点解析失败", e);
        }
    }

    private static TaskRunView toView(ScheduledTaskRunEntity run) {
        return new TaskRunView(run.getId(), run.getTaskId(), run.getScheduledFor(), run.getStatus(),
                run.getWorkerId(), run.getLeaseOwner(), run.getLeaseUntil(),
                run.getStartedAt(), run.getFinishedAt());
    }

    private static TaskLogView toLogView(TaskLogEntity log) {
        return new TaskLogView(log.getId(), log.getSeq(), log.getLevel(), log.getMessage(),
                log.getCreatedAt());
    }

    private static boolean isConstraint(Throwable exception, String constraintName) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException pg && pg.getServerErrorMessage() != null
                    && constraintName.equals(pg.getServerErrorMessage().getConstraint())) {
                return true;
            }
        }
        return false;
    }
}
