package com.xyzw.helper.task;

/** 步骤执行失败（可安全记录的原因，不含凭据）。 */
public class StepExecutionException extends RuntimeException {
    public StepExecutionException(String message) {
        super(message);
    }
}
