package com.xyzw.helper.task;

/** 步骤结果未知（例如副作用命令已发出但未收到确认）：标记 UNKNOWN，禁止自动重发。 */
public class StepUnknownResultException extends RuntimeException {
    public StepUnknownResultException(String message) {
        super(message);
    }
}
