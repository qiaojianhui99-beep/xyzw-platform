package com.xyzw.helper.task;

import com.xyzw.helper.integration.game.GameSessionManager;
import com.xyzw.helper.mapper.ScheduledTaskMapper;
import com.xyzw.helper.mapper.ScheduledTaskRunMapper;
import com.xyzw.helper.mapper.ScheduledTaskTargetMapper;
import com.xyzw.helper.mapper.TaskRunStepMapper;
import com.xyzw.helper.mapper.TaskTemplateMapper;
import com.xyzw.helper.metrics.XyzwMetrics;
import com.xyzw.helper.model.dto.BatchRunRequest;
import com.xyzw.helper.notification.NotificationEventService;
import com.xyzw.helper.model.entity.ScheduledTaskEntity;
import com.xyzw.helper.model.entity.ScheduledTaskRunEntity;
import com.xyzw.helper.model.entity.TaskRunStepEntity;
import com.xyzw.helper.model.entity.TaskTemplateEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Phase 5 Worker 执行核心：
 * - 领取：FOR UPDATE SKIP LOCKED 保证多 Worker 不重复执行；
 * - 执行：步骤计划 + 租约续期 + 步骤边界取消检查 + 步骤检查点；
 * - UNKNOWN 保护：结果未知的步骤标 UNKNOWN 并终止 Run，不自动重发；
 * - 租约回收：过期 RUNNING 标 TIMEOUT，运行中的步骤标 UNKNOWN。
 */
@Service
public class TaskWorkerService {

    private static final Logger log = LoggerFactory.getLogger(TaskWorkerService.class);

    private final ScheduledTaskRunMapper runMapper;
    private final ScheduledTaskMapper taskMapper;
    private final TaskTemplateMapper templateMapper;
    private final ScheduledTaskTargetMapper targetMapper;
    private final TaskRunStepMapper stepMapper;
    private final TaskLogWriter logWriter;
    private final StepExecutor stepExecutor;
    private final ObjectMapper objectMapper;
    private final TaskWorkerProperties properties;
    private final GameSessionManager gameSessionManager;
    private final RedisAccountLockService accountLockService;
    private final XyzwMetrics metrics;
    private final NotificationEventService notificationEventService;
    private final TransactionTemplate transactionTemplate;

    public TaskWorkerService(ScheduledTaskRunMapper runMapper, ScheduledTaskMapper taskMapper,
                             TaskTemplateMapper templateMapper, ScheduledTaskTargetMapper targetMapper,
                             TaskRunStepMapper stepMapper, TaskLogWriter logWriter,
                             StepExecutor stepExecutor, ObjectMapper objectMapper,
                             TaskWorkerProperties properties, GameSessionManager gameSessionManager,
                             RedisAccountLockService accountLockService, XyzwMetrics metrics,
                             NotificationEventService notificationEventService,
                             TransactionTemplate transactionTemplate) {
        this.runMapper = runMapper;
        this.taskMapper = taskMapper;
        this.templateMapper = templateMapper;
        this.targetMapper = targetMapper;
        this.stepMapper = stepMapper;
        this.logWriter = logWriter;
        this.stepExecutor = stepExecutor;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.gameSessionManager = gameSessionManager;
        this.accountLockService = accountLockService;
        this.metrics = metrics;
        this.notificationEventService = notificationEventService;
        this.transactionTemplate = transactionTemplate;
    }

    /** 事务内领取下一条到期的 PENDING Run：SELECT ... FOR UPDATE SKIP LOCKED + PENDING → RUNNING。 */
    @Transactional
    public ScheduledTaskRunEntity claimNext(String workerId) {
        OffsetDateTime now = OffsetDateTime.now();
        ScheduledTaskRunEntity candidate = runMapper.lockNextClaimable(now, properties.isBatchOnly());
        if (candidate == null) {
            return null;
        }
        OffsetDateTime leaseUntil = now.plus(properties.getLeaseDuration());
        if (runMapper.start(candidate.getId(), workerId, leaseUntil) != 1) {
            return null;
        }
        return runMapper.findById(candidate.getId());
    }

    /** 领取并执行一条 Run，返回是否领取到任务（供轮询循环调用）。 */
    public boolean runOnce(String workerId) {
        // claimNext 是自调用，@Transactional 代理不生效；必须用 TransactionTemplate 包住
        // FOR UPDATE SKIP LOCKED 与条件 UPDATE，否则两个 Worker 会领到同一条候选而其中一个空手返回。
        ScheduledTaskRunEntity run = transactionTemplate.execute(status -> claimNext(workerId));
        if (run == null) {
            return false;
        }
        executeClaimedRun(run, workerId);
        return true;
    }

    /** 执行已领取的 Run；任何异常都落到 FAILED，不向外抛出打断 Worker 循环。 */
    public void executeClaimedRun(ScheduledTaskRunEntity run, String workerId) {
        UUID runId = run.getId();
        AtomicBoolean leaseActive = new AtomicBoolean(true);
        ScheduledExecutorService renewer = startLeaseRenewer(runId, workerId, leaseActive);
        try {
            boolean accountResults = run.getBatchUserId() != null;
            UUID userId;
            List<StepDefinition> plan;
            List<UUID> targetTokenIds;
            if (run.getBatchUserId() != null) {
                userId = run.getBatchUserId();
                BatchRunRequest batch = objectMapper.readValue(run.getBatchConfig(), BatchRunRequest.class);
                targetTokenIds = batch.targetTokenIds();
                plan = batch.actions().stream().map(action ->
                        new StepDefinition(action.action(), "game_action", 0, false, false, null,
                                action.params(), action.action(), Set.of(), 1, 0)).toList();
            } else {
                ScheduledTaskEntity task = taskMapper.findById(run.getTaskId());
                if (task == null) {
                    logWriter.append(runId, "ERROR", "Scheduled task no longer exists");
                    finishOwned(runId, workerId, "FAILED");
                    return;
                }
                userId = task.getUserId();
                // 允许已完成软删除的模板：已生成/运行中的 Run 仍需按其快照收尾并保留历史。
                TaskTemplateEntity template = templateMapper.findById(task.getTemplateId());
                if (template == null) {
                    logWriter.append(runId, "ERROR", "Task template no longer exists");
                    finishOwned(runId, workerId, "FAILED");
                    return;
                }
                try {
                    accountResults = "batch_daily".equals(template.getKind());
                    plan = StepPlanner.plan(template.getKind(), template.getConfig(), objectMapper);
                } catch (IllegalArgumentException e) {
                    logWriter.append(runId, "ERROR", "Invalid task template config: " + e.getMessage());
                    finishOwned(runId, workerId, "FAILED");
                    return;
                }
                targetTokenIds = targetMapper.findTokenIdsByTask(task.getId(), userId);
            }
            logWriter.append(runId, "INFO", "Run started by worker " + workerId
                    + " (steps=" + plan.size() + ", targets=" + targetTokenIds.size() + ")");

            Map<Integer, TaskRunStepEntity> stepByNo = ensureSteps(runId, plan);
            RedisAccountLockService.AcquiredLocks accountLocks;
            try {
                accountLocks = accountLockService.acquire(runId, workerId, targetTokenIds,
                        () -> isLeaseHeld(runId, workerId, leaseActive));
            } catch (RunCanceledException e) {
                handleInactiveRun(runId, workerId);
                return;
            } catch (AccountLockException e) {
                failBeforeGameExecution(runId, workerId, plan, stepByNo, e);
                return;
            }
            try (accountLocks;
                 GameSessionManager.RunSessionScope sessionScope = gameSessionManager.openScope(userId)) {
                if (accountResults) {
                    runBatch(run, userId, targetTokenIds, plan, stepByNo, sessionScope, workerId, accountLocks,
                            new java.util.function.BooleanSupplier() {
                                private long nextCheck;

                                @Override
                                public boolean getAsBoolean() {
                                    if (!leaseActive.get() || !accountLocks.isHeld()) {
                                        return false;
                                    }
                                    long now = System.nanoTime();
                                    if (nextCheck == 0 || now - nextCheck >= 0) {
                                        if (!isLeaseHeld(runId, workerId)) {
                                            return false;
                                        }
                                        nextCheck = now + TimeUnit.MILLISECONDS.toNanos(250);
                                    }
                                    return true;
                                }
                            });
                    return;
                }
                for (int i = 0; i < plan.size(); i++) {
                    int stepNo = i + 1;
                    StepDefinition definition = plan.get(i);
                    TaskRunStepEntity step = stepByNo.get(stepNo);

                    if (!isLeaseHeld(runId, workerId, leaseActive)) {
                        handleInactiveRun(runId, workerId);
                        return;
                    }
                    if (step != null && "SUCCEEDED".equals(step.getStatus())) {
                        continue; // 检查点幂等：已成功步骤不重复执行
                    }
                    if (step != null && "UNKNOWN".equals(step.getStatus())) {
                        logWriter.append(runId, "WARN", "Step " + stepNo + " (" + definition.name()
                                + ") already UNKNOWN; refusing to replay");
                        finishOwned(runId, workerId, "FAILED");
                        return;
                    }
                    if (step != null) {
                        stepMapper.markRunning(step.getId());
                    }

                    StepContext context = new StepContext(
                            runId, run.getTaskId(), userId, stepNo, definition.name(),
                            () -> leaseActive.get() && accountLocks.isHeld(),
                            targetTokenIds, sessionScope,
                            (level, msg) -> logWriter.append(runId, level, msg));
                    try {
                        String summary = stepExecutor.execute(context, definition);
                        writeStepResult(step, "SUCCEEDED", stepNo, definition.name());
                        logWriter.append(runId, "INFO", "Step " + stepNo + " (" + definition.name() + ") succeeded: "
                                + summary);
                    } catch (ActionSkipped e) {
                        writeStepResult(step, "SUCCEEDED", stepNo, definition.name(), "SKIPPED");
                        logWriter.append(runId, "INFO", "已跳过：" + e.getMessage());
                    } catch (RunCanceledException e) {
                        if (!accountLocks.isHeld()) {
                            writeStepResult(step, "FAILED", stepNo, definition.name(), "ACCOUNT_LOCK_LOST");
                            logWriter.append(runId, "ERROR", "Step " + stepNo + " (" + definition.name()
                                    + ") failed: ACCOUNT_LOCK_LOST");
                            finishOwned(runId, workerId, "FAILED");
                            return;
                        }
                        if (step != null) {
                            writeStepResult(step, "CANCELED", stepNo, definition.name());
                        }
                        handleInactiveRun(runId, workerId);
                        return;
                    } catch (StepUnknownResultException e) {
                        metrics.recordStepUnknown(definition.name(), 1);
                        writeStepResult(step, "UNKNOWN", stepNo, definition.name());
                        notificationEventService.enqueueStepUnknown(runId, stepNo, definition.name());
                        logWriter.append(runId, "WARN", "Step " + stepNo + " (" + definition.name()
                                + ") result UNKNOWN; not retrying: " + e.getMessage());
                        finishOwned(runId, workerId, "FAILED");
                        return;
                    } catch (StepExecutionException e) {
                        writeStepResult(step, "FAILED", stepNo, definition.name(), e.errorCode());
                        logWriter.append(runId, "ERROR", "Step " + stepNo + " (" + definition.name()
                                + ") failed: " + e.getMessage());
                        finishOwned(runId, workerId, "FAILED");
                        return;
                    } catch (RuntimeException e) {
                        writeStepResult(step, "FAILED", stepNo, definition.name());
                        logWriter.append(runId, "ERROR", "Step " + stepNo + " (" + definition.name()
                                + ") failed: internal error");
                        finishOwned(runId, workerId, "FAILED");
                        return;
                    }
                }
                if (!accountLocks.isHeld()) {
                    logWriter.append(runId, "ERROR", "Run failed: ACCOUNT_LOCK_LOST");
                    finishOwned(runId, workerId, "FAILED");
                    return;
                }
            }

            if (!isLeaseHeld(runId, workerId, leaseActive)) {
                handleInactiveRun(runId, workerId);
                return;
            }
            logWriter.append(runId, "INFO", "Run finished: SUCCEEDED");
            finishOwned(runId, workerId, "SUCCEEDED");
        } catch (RuntimeException e) {
            log.warn("Worker 执行 Run 异常 runId={}", runId, e);
            try {
                logWriter.append(runId, "ERROR", "Run failed: internal worker error");
            } catch (RuntimeException ignored) {
                // 数据库不可用时不掩盖原始失败
            }
            finishOwned(runId, workerId, "FAILED");
        } finally {
            renewer.shutdownNow();
        }
    }

    /** 租约过期回收：RUNNING → TIMEOUT，并把运行中的步骤标为 UNKNOWN，防止盲目重发。 */
    @Transactional
    public int reclaimExpiredRuns(OffsetDateTime now) {
        List<ScheduledTaskRunEntity> expired = runMapper.lockExpiredRunning(now, properties.isBatchOnly());
        int reclaimed = 0;
        for (ScheduledTaskRunEntity run : expired) {
            List<TaskRunStepEntity> steps = stepMapper.findByRunId(run.getId());
            if (runMapper.timeout(run.getId()) == 1) {
                for (TaskRunStepEntity step : steps) {
                    if ("RUNNING".equals(step.getStatus())) {
                        metrics.recordStepUnknown(step.getName(), 1);
                        notificationEventService.enqueueStepUnknown(run.getId(), step.getStepNo(), step.getName());
                    }
                }
                stepMapper.markRunningStepsUnknown(run.getId());
                logWriter.append(run.getId(), "WARN",
                        "Run lease expired; marked TIMEOUT and running step UNKNOWN");
                reclaimed++;
            }
        }
        return reclaimed;
    }

    /** 每个步骤记录分账号结果。该账号失败后，不再执行依赖前序结果的动作。 */
    private void runBatch(ScheduledTaskRunEntity run, UUID userId, List<UUID> targets,
                          List<StepDefinition> plan, Map<Integer, TaskRunStepEntity> steps,
                          GameSessionManager.RunSessionScope sessions, String workerId,
                          RedisAccountLockService.AcquiredLocks accountLocks,
                          java.util.function.BooleanSupplier valid) {
        UUID id = run.getId();
        var blocked = new HashSet<UUID>();
        if (targets.isEmpty()) {
            throw new StepExecutionException("无可用账号");
        }
        for (var def : plan) {
            StepPlanner.validateAction(def.action(), def.params(), run.getTaskId() == null);
        }
        for (int i = 0; i < plan.size(); i++) {
            int no = i + 1;
            var step = steps.get(no);
            var def = plan.get(i);
            if (!"PENDING".equals(step.getStatus())) {
                logWriter.append(id, "WARN", "已有执行检查点，停止重复执行");
                finishOwned(id, workerId, "FAILED");
                return;
            }
            var results = new ArrayList<Map<String, Object>>();
            String outcome = "SUCCEEDED";
            stepMapper.markRunning(step.getId());
            boolean unknownRecorded = false;
            for (var tokenId : targets) {
                String status;
                StepContext context = null;
                try {
                    if (!valid.getAsBoolean() || !isLeaseHeld(id, workerId)) {
                        throw new RunCanceledException("执行已中止");
                    }
                    if (blocked.contains(tokenId)) {
                        status = "NOT_RUN";
                    } else {
                        context = new StepContext(id, run.getTaskId(), userId, no, def.name(), valid,
                                List.of(tokenId), sessions, (level, text) -> logWriter.append(id, level, text));
                        stepExecutor.execute(context, def);
                        status = "SUCCEEDED";
                    }
                } catch (ActionSkipped e) {
                    status = "SKIPPED";
                    logWriter.append(id, "INFO", def.action() + " 跳过：" + e.getMessage());
                } catch (RunCanceledException e) {
                    Map<String, Long> partial = context == null ? Map.of() : context.metrics();
                    if (!accountLocks.isHeld()) {
                        results.add(Map.of("tokenId", tokenId, "status", "FAILED", "metrics", partial));
                        batchCheckpoint(step, def, results, "FAILED");
                        logWriter.append(id, "ERROR", "步骤 " + no + " " + def.action() + " failed: ACCOUNT_LOCK_LOST");
                        finishOwned(id, workerId, "FAILED");
                        return;
                    }
                    results.add(Map.of("tokenId", tokenId, "status", "CANCELED", "metrics", partial));
                    batchCheckpoint(step, def, results, "CANCELED");
                    handleInactiveRun(id, workerId);
                    finishOwned(id, workerId, "FAILED");
                    return;
                } catch (StepUnknownResultException | StepExecutionException e) {
                    boolean isUnknown = e instanceof StepUnknownResultException;
                    status = isUnknown ? "UNKNOWN" : "FAILED";
                    blocked.add(tokenId);
                    if (!"UNKNOWN".equals(outcome)) {
                        outcome = status;
                    }
                    if (isUnknown) {
                        metrics.recordStepUnknown(def.action(), 1);
                        if (!unknownRecorded) {
                            notificationEventService.enqueueStepUnknown(id, no, def.action());
                            unknownRecorded = true;
                        }
                    }
                    logWriter.append(id, "ERROR", def.action() + " " + status + " " + e.getMessage());
                }
                Map<String, Long> metricsMap = context == null ? Map.of() : context.metrics();
                results.add(Map.of("tokenId", tokenId, "status", status, "metrics", metricsMap));
                if (results.size() < targets.size()) {
                    batchCheckpoint(step, def, results, "RUNNING");
                }
            }
            if (results.stream().allMatch(r -> "NOT_RUN".equals(r.get("status")))) {
                outcome = "CANCELED";
            }
            batchCheckpoint(step, def, results, outcome);
            logWriter.append(id, "INFO", "步骤 " + no + " " + def.action() + " " + outcome);
        }
        if (!accountLocks.isHeld()) {
            logWriter.append(id, "ERROR", "Run failed: ACCOUNT_LOCK_LOST");
            finishOwned(id, workerId, "FAILED");
            return;
        }
        String status = blocked.isEmpty() ? "SUCCEEDED" : "FAILED";
        logWriter.append(id, blocked.isEmpty() ? "INFO" : "ERROR",
                "执行结束，异常账号 " + blocked.size() + " / " + targets.size());
        finishOwned(id, workerId, status);
    }

    private void batchCheckpoint(TaskRunStepEntity step, StepDefinition def,
                                 List<Map<String, Object>> results, String status) {
        stepMapper.updateStatusAndCheckpoint(step.getId(), status,
                objectMapper.writeValueAsString(Map.of("action", def.action(), "accounts", results)));
    }

    public boolean isLeaseHeld(UUID runId, String workerId) {
        ScheduledTaskRunEntity current = runMapper.findStatusById(runId);
        return current != null && "RUNNING".equals(current.getStatus())
                && workerId.equals(current.getLeaseOwner());
    }

    private boolean isLeaseHeld(UUID runId, String workerId, AtomicBoolean leaseActive) {
        if (!leaseActive.get()) {
            return false;
        }
        return isLeaseHeld(runId, workerId);
    }

    private void handleInactiveRun(UUID runId, String workerId) {
        ScheduledTaskRunEntity current = runMapper.findStatusById(runId);
        if (current != null && "CANCELED".equals(current.getStatus())) {
            stepMapper.cancelPendingSteps(runId);
            logWriter.append(runId, "WARN", "Run canceled; stopped at step boundary");
        } else {
            logWriter.append(runId, "WARN", "Lease lost (status="
                    + (current == null ? "missing" : current.getStatus()) + "); worker stopped");
        }
    }

    private void failBeforeGameExecution(UUID runId, String workerId, List<StepDefinition> plan,
                                         Map<Integer, TaskRunStepEntity> stepByNo,
                                         AccountLockException error) {
        logWriter.append(runId, "ERROR", "Run failed before game execution: "
                + error.errorCode() + " " + error.getMessage());
        for (int i = 0; i < plan.size(); i++) {
            TaskRunStepEntity step = stepByNo.get(i + 1);
            if (step == null || "SUCCEEDED".equals(step.getStatus())) {
                continue;
            }
            writeStepResult(step, "FAILED", i + 1, plan.get(i).name(), error.errorCode());
            break;
        }
        finishOwned(runId, workerId, "FAILED");
    }

    private Map<Integer, TaskRunStepEntity> ensureSteps(UUID runId, List<StepDefinition> plan) {
        for (int i = 0; i < plan.size(); i++) {
            stepMapper.insertStepIfAbsent(UUID.randomUUID(), runId, i + 1, plan.get(i).name());
        }
        Map<Integer, TaskRunStepEntity> map = new HashMap<>();
        for (TaskRunStepEntity step : stepMapper.findByRunId(runId)) {
            map.put(step.getStepNo(), step);
        }
        return map;
    }

    private void writeStepResult(TaskRunStepEntity step, String status, int stepNo, String name) {
        writeStepResult(step, status, stepNo, name, null);
    }

    private void writeStepResult(TaskRunStepEntity step, String status, int stepNo, String name,
                                 String errorType) {
        if (step == null) {
            return;
        }
        Map<String, Object> checkpoint = new LinkedHashMap<>();
        checkpoint.put("stepNo", stepNo);
        checkpoint.put("name", name);
        checkpoint.put("status", status);
        if (errorType != null && !errorType.isBlank()) {
            checkpoint.put("errorType", errorType);
        }
        checkpoint.put("finishedAt", Instant.now().toString());
        try {
            stepMapper.updateStatusAndCheckpoint(step.getId(), status,
                    objectMapper.writeValueAsString(checkpoint));
        } catch (RuntimeException e) {
            log.warn("写入步骤检查点失败 runId={} stepNo={}", step.getRunId(), stepNo);
        }
    }

    private void finishOwned(UUID runId, String workerId, String status) {
        int updated = runMapper.finishOwned(runId, workerId, status);
        if (updated == 1 && "FAILED".equals(status)) {
            notificationEventService.enqueueRunFailed(runId);
        }
    }

    private ScheduledExecutorService startLeaseRenewer(UUID runId, String workerId, AtomicBoolean leaseActive) {
        ScheduledExecutorService renewer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "task-lease-" + runId);
            thread.setDaemon(true);
            return thread;
        });
        long leaseMs = Math.max(300, properties.getLeaseDuration().toMillis());
        long intervalMs = Math.max(100, leaseMs / 3);
        renewer.scheduleAtFixedRate(() -> {
            try {
                int updated = runMapper.renewLease(runId, workerId,
                        OffsetDateTime.now().plus(properties.getLeaseDuration()));
                leaseActive.set(updated == 1);
            } catch (RuntimeException e) {
                log.warn("租约续期异常 runId={}", runId);
            }
        }, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
        return renewer;
    }
}
