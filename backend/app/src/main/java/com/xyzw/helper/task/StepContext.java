package com.xyzw.helper.task;

import com.xyzw.helper.integration.game.GameSessionManager;

import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/** 步骤执行上下文：提供运行标识、目标账号列表、Run 作用域游戏会话池、细粒度日志回调与可中断等待。 */
public final class StepContext {

    private final java.util.Map<String, Long> metrics = new java.util.LinkedHashMap<>();

    public void metric(String key, long value) {
        metrics.put(key, value);
    }

    public java.util.Map<String, Long> metrics() {
        return java.util.Map.copyOf(metrics);
    }

    private final UUID runId;
    private final UUID taskId;
    private final UUID userId;
    private final int stepNo;
    private final String stepName;
    private final BooleanSupplier activeCheck;
    private final List<UUID> targetTokenIds;
    private final GameSessionManager.RunSessionScope sessionScope;
    private final BiConsumer<String, String> logAppender;

    public StepContext(UUID runId, UUID taskId, UUID userId, int stepNo, String stepName,
                       BooleanSupplier activeCheck) {
        this(runId, taskId, userId, stepNo, stepName, activeCheck, List.of(), null, null);
    }

    public StepContext(UUID runId, UUID taskId, UUID userId, int stepNo, String stepName,
                       BooleanSupplier activeCheck, List<UUID> targetTokenIds,
                       GameSessionManager.RunSessionScope sessionScope,
                       BiConsumer<String, String> logAppender) {
        this.runId = runId;
        this.taskId = taskId;
        this.userId = userId;
        this.stepNo = stepNo;
        this.stepName = stepName;
        this.activeCheck = activeCheck;
        this.targetTokenIds = targetTokenIds == null ? List.of() : List.copyOf(targetTokenIds);
        this.sessionScope = sessionScope;
        this.logAppender = logAppender;
    }

    public UUID runId() {
        return runId;
    }

    public UUID taskId() {
        return taskId;
    }

    public UUID userId() {
        return userId;
    }

    public int stepNo() {
        return stepNo;
    }

    public String stepName() {
        return stepName;
    }

    public List<UUID> targetTokenIds() {
        return targetTokenIds;
    }

    public GameSessionManager.RunSessionScope sessionScope() {
        return sessionScope;
    }

    public boolean isActive() {
        return activeCheck.getAsBoolean();
    }

    public void checkActive() {
        if (!isActive()) {
            throw new RunCanceledException("Run canceled or lease lost during step");
        }
    }

    public void log(String level, String message) {
        if (logAppender != null && message != null && !message.isBlank()) {
            logAppender.accept(level == null ? "INFO" : level, message);
        }
    }

    /** 可中断等待：每 100ms 检查一次是否仍可执行；取消/租约丢失立即抛 RunCanceledException。 */
    public void sleep(long millis) {
        if (millis <= 0) {
            checkActive();
            return;
        }
        long deadline = System.nanoTime() + millis * 1_000_000L;
        while (true) {
            checkActive();
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                return;
            }
            long chunk = Math.min(100, remaining / 1_000_000L);
            try {
                Thread.sleep(Math.max(1, chunk));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RunCanceledException("Worker interrupted during step");
            }
        }
    }
}
