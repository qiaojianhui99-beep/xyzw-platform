package com.xyzw.helper.notification;

import com.xyzw.helper.mapper.NotificationDeliveryMapper;
import com.xyzw.helper.mapper.ScheduledTaskMapper;
import com.xyzw.helper.mapper.ScheduledTaskRunMapper;
import com.xyzw.helper.mapper.ScheduledTaskTargetMapper;
import com.xyzw.helper.mapper.TaskRunStepMapper;
import com.xyzw.helper.mapper.TaskTemplateMapper;
import com.xyzw.helper.model.entity.ScheduledTaskEntity;
import com.xyzw.helper.model.entity.ScheduledTaskRunEntity;
import com.xyzw.helper.model.entity.TaskRunStepEntity;
import com.xyzw.helper.model.entity.TaskTemplateEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * P8-3.2 通知事件组装与入队：
 * - 只在业务事务提交后（或非事务路径的调用点）写入通知投递队列；
 * - 事件键稳定（runId/stepNo、tokenId+expiredAt），(endpoint_id, event_key) 去重；
 * - 正文只包含脱敏字段，账号使用 HMAC 不可逆引用。
 */
@Service
public class NotificationEventService {

    public static final String EVENT_RUN_FAILED = "TASK_RUN_FAILED";
    public static final String EVENT_STEP_UNKNOWN = "STEP_UNKNOWN";
    public static final String EVENT_TOKEN_EXPIRED = "TOKEN_EXPIRED";

    private static final Logger log = LoggerFactory.getLogger(NotificationEventService.class);

    private final NotificationDeliveryMapper deliveryMapper;
    private final ScheduledTaskRunMapper runMapper;
    private final ScheduledTaskMapper taskMapper;
    private final TaskTemplateMapper templateMapper;
    private final TaskRunStepMapper stepMapper;
    private final ScheduledTaskTargetMapper targetMapper;
    private final NotificationAccountRefHasher accountRefHasher;
    private final ObjectMapper objectMapper;

    public NotificationEventService(NotificationDeliveryMapper deliveryMapper,
                                    ScheduledTaskRunMapper runMapper,
                                    ScheduledTaskMapper taskMapper,
                                    TaskTemplateMapper templateMapper,
                                    TaskRunStepMapper stepMapper,
                                    ScheduledTaskTargetMapper targetMapper,
                                    NotificationAccountRefHasher accountRefHasher,
                                    ObjectMapper objectMapper) {
        this.deliveryMapper = deliveryMapper;
        this.runMapper = runMapper;
        this.taskMapper = taskMapper;
        this.templateMapper = templateMapper;
        this.stepMapper = stepMapper;
        this.targetMapper = targetMapper;
        this.accountRefHasher = accountRefHasher;
        this.objectMapper = objectMapper;
    }

    /** Run 终态 FAILED 时入队 TASK_RUN_FAILED 事件（去重键 run:{runId}:failed）。 */
    public void enqueueRunFailed(UUID runId) {
        if (runId == null) {
            return;
        }
        afterCommit(() -> safeEnqueue(() -> doEnqueueRunFailed(runId)));
    }

    /** 步骤落 UNKNOWN 时入队 STEP_UNKNOWN 事件（去重键 run:{runId}:step:{stepNo}:unknown）。 */
    public void enqueueStepUnknown(UUID runId, int stepNo, String stepName) {
        if (runId == null) {
            return;
        }
        afterCommit(() -> safeEnqueue(() -> doEnqueueStepUnknown(runId, stepNo, stepName)));
    }

    /** Token 过期写回成功且事务提交后入队 TOKEN_EXPIRED 事件。 */
    public void enqueueTokenExpired(UUID userId, UUID tokenId, String errorCode) {
        if (userId == null || tokenId == null) {
            return;
        }
        afterCommit(() -> safeEnqueue(() -> doEnqueueTokenExpired(userId, tokenId, errorCode)));
    }

    private void doEnqueueRunFailed(UUID runId) {
        RunContext context = loadContext(runId);
        if (context == null) {
            return;
        }
        TaskRunStepEntity step = selectFailedStep(context.steps());
        String errorCode = step == null ? "TASK_FAILED" : resolveErrorCode(step);
        NotificationEvent event = new NotificationEvent(
                EVENT_RUN_FAILED,
                OffsetDateTime.now().toString(),
                runId.toString(),
                context.templateKind(),
                step == null ? null : step.getStepNo(),
                step == null ? null : step.getName(),
                "FAILED",
                step == null ? null : step.getStatus(),
                errorCode,
                context.accountRef(),
                "/tasks/runs/" + runId);
        enqueue(context.userId(), "run:" + runId + ":failed", EVENT_RUN_FAILED, event);
    }

    private void doEnqueueStepUnknown(UUID runId, int stepNo, String stepName) {
        RunContext context = loadContext(runId);
        if (context == null) {
            return;
        }
        NotificationEvent event = new NotificationEvent(
                EVENT_STEP_UNKNOWN,
                OffsetDateTime.now().toString(),
                runId.toString(),
                context.templateKind(),
                stepNo,
                stepName,
                context.runStatus(),
                "UNKNOWN",
                "STEP_UNKNOWN",
                context.accountRef(),
                "/tasks/runs/" + runId);
        enqueue(context.userId(), "run:" + runId + ":step:" + stepNo + ":unknown",
                EVENT_STEP_UNKNOWN, event);
    }

    private void doEnqueueTokenExpired(UUID userId, UUID tokenId, String errorCode) {
        OffsetDateTime now = OffsetDateTime.now();
        NotificationEvent event = new NotificationEvent(
                EVENT_TOKEN_EXPIRED,
                now.toString(),
                null,
                null,
                null,
                null,
                "EXPIRED",
                null,
                errorCode == null || errorCode.isBlank() ? "TOKEN_EXPIRED" : errorCode,
                accountRefHasher.ref(tokenId),
                "/tokens");
        enqueue(userId, "token:" + tokenId + ":expired:" + now.toEpochSecond(),
                EVENT_TOKEN_EXPIRED, event);
    }

    private void enqueue(UUID userId, String eventKey, String eventType, NotificationEvent event) {
        String payload;
        try {
            payload = objectMapper.writeValueAsString(event);
        } catch (RuntimeException e) {
            throw new IllegalStateException("通知事件序列化失败");
        }
        deliveryMapper.enqueueForUser(userId, eventKey, eventType, payload);
    }

    private RunContext loadContext(UUID runId) {
        ScheduledTaskRunEntity run = runMapper.findById(runId);
        if (run == null) {
            return null;
        }
        List<TaskRunStepEntity> steps = stepMapper.findByRunId(runId);
        List<TaskRunStepEntity> safeSteps = steps == null ? List.of() : steps;
        if (run.getTaskId() == null) {
            UUID batchUserId = run.getBatchUserId();
            if (batchUserId == null) {
                return null;
            }
            BatchMeta meta = parseBatchMeta(run.getBatchConfig(), safeSteps);
            return new RunContext(batchUserId, meta.templateKind(), run.getStatus(), safeSteps, meta.accountRef());
        }
        ScheduledTaskEntity task = taskMapper.findById(run.getTaskId());
        if (task == null || task.getUserId() == null) {
            return null;
        }
        TaskTemplateEntity template = templateMapper.findById(task.getTemplateId());
        List<UUID> targetIds = targetMapper.findTokenIdsByTask(task.getId(), task.getUserId());
        String accountRef = targetIds == null || targetIds.isEmpty()
                ? null : accountRefHasher.ref(targetIds.get(0));
        return new RunContext(task.getUserId(), template == null ? null : template.getKind(),
                run.getStatus(), safeSteps, accountRef);
    }

    private BatchMeta parseBatchMeta(String batchConfig, List<TaskRunStepEntity> steps) {
        String templateKind = "batch_daily";
        UUID targetTokenId = findAffectedBatchTokenId(steps);
        if (batchConfig != null && !batchConfig.isBlank()) {
            try {
                JsonNode root = objectMapper.readTree(batchConfig);
                JsonNode actions = root.path("actions");
                if (actions.isArray() && actions.size() == 1) {
                    String singleAction = actions.get(0).path("action").asString("");
                    if (!singleAction.isBlank()) {
                        templateKind = singleAction;
                    }
                }
                if (targetTokenId == null) {
                    JsonNode targets = root.path("targetTokenIds");
                    if (targets.isArray() && !targets.isEmpty()) {
                        String rawId = targets.get(0).asString("");
                        if (!rawId.isBlank()) {
                            targetTokenId = UUID.fromString(rawId);
                        }
                    }
                }
            } catch (RuntimeException ignored) {
                // batch_config 解析异常时保留默认 templateKind，避免静默丢通知
            }
        }
        String accountRef = targetTokenId == null ? null : accountRefHasher.ref(targetTokenId);
        return new BatchMeta(templateKind, accountRef);
    }

    private UUID findAffectedBatchTokenId(List<TaskRunStepEntity> steps) {
        TaskRunStepEntity failedStep = selectFailedStep(steps);
        if (failedStep == null || failedStep.getCheckpoint() == null || failedStep.getCheckpoint().isBlank()) {
            return null;
        }
        try {
            JsonNode accounts = objectMapper.readTree(failedStep.getCheckpoint()).path("accounts");
            if (!accounts.isArray()) {
                return null;
            }
            UUID firstFailed = null;
            for (JsonNode entry : accounts) {
                String st = entry.path("status").asString("");
                String rawId = entry.path("tokenId").asString("");
                if (rawId.isBlank()) {
                    continue;
                }
                if ("UNKNOWN".equals(st)) {
                    return UUID.fromString(rawId);
                }
                if ("FAILED".equals(st) && firstFailed == null) {
                    firstFailed = UUID.fromString(rawId);
                }
            }
            return firstFailed;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static TaskRunStepEntity selectFailedStep(List<TaskRunStepEntity> steps) {
        TaskRunStepEntity unknown = null;
        TaskRunStepEntity failed = null;
        for (TaskRunStepEntity step : steps) {
            if ("UNKNOWN".equals(step.getStatus()) && unknown == null) {
                unknown = step;
            } else if ("FAILED".equals(step.getStatus()) && failed == null) {
                failed = step;
            }
        }
        if (unknown != null) {
            return unknown;
        }
        if (failed != null) {
            return failed;
        }
        return steps.isEmpty() ? null : steps.get(steps.size() - 1);
    }

    private String resolveErrorCode(TaskRunStepEntity step) {
        String checkpoint = step.getCheckpoint();
        if (checkpoint != null && !checkpoint.isBlank()) {
            try {
                JsonNode node = objectMapper.readTree(checkpoint);
                JsonNode errorType = node.get("errorType");
                if (errorType != null && errorType.isString() && !errorType.asString().isBlank()) {
                    return errorType.asString();
                }
            } catch (RuntimeException ignored) {
                // 检查点损坏时退回固定错误码，不阻塞通知
            }
        }
        return "UNKNOWN".equals(step.getStatus()) ? "STEP_UNKNOWN" : "TASK_FAILED";
    }

    private void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private void safeEnqueue(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            log.warn("通知事件入队失败（不影响主流程） error={}", e.getClass().getSimpleName());
        }
    }

    private record RunContext(UUID userId, String templateKind, String runStatus,
                              List<TaskRunStepEntity> steps, String accountRef) {
    }

    private record BatchMeta(String templateKind, String accountRef) {
    }
}
