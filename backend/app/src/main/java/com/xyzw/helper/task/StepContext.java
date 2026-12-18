package com.xyzw.helper.task;

import java.util.UUID;
import java.util.function.BooleanSupplier;

/** 步骤执行上下文：提供运行标识与可中断等待（定期检查取消/租约状态）。 */
public final class StepContext {

    private final UUID runId;
    private final UUID taskId;
    private final UUID userId;
    private final int stepNo;
    private final String stepName;
    private final BooleanSupplier activeCheck;

    public StepContext(UUID runId, UUID taskId, UUID userId, int stepNo, String stepName,
                       BooleanSupplier activeCheck) {
        this.runId = runId;
        this.taskId = taskId;
        this.userId = userId;
        this.stepNo = stepNo;
        this.stepName = stepName;
        this.activeCheck = activeCheck;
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

    public boolean isActive() {
        return activeCheck.getAsBoolean();
    }

    /** 可中断等待：每 100ms 检查一次是否仍可执行；取消/租约丢失立即抛 RunCanceledException。 */
    public void sleep(long millis) {
        long deadline = System.nanoTime() + millis * 1_000_000L;
        while (true) {
            if (!isActive()) {
                throw new RunCanceledException("Run canceled or lease lost during step");
            }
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
