package com.xyzw.helper.task;

/** 步骤执行失败（可安全记录的原因，不含凭据）。 */
public class StepExecutionException extends RuntimeException {

    private final String errorCode;

    public StepExecutionException(String message) {
        this(null, message);
    }

    public StepExecutionException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public String errorCode() {
        return errorCode;
    }
}
