package com.xyzw.helper.exception;

import com.xyzw.helper.common.ErrorCode;

/** 业务异常：由 GlobalExceptionHandler 转换为对应 ErrorCode 与 HTTP 状态。 */
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;
    /** ≥0 时由 GlobalExceptionHandler 输出 Retry-After 响应头（限流/锁定场景）。 */
    private final long retryAfterSeconds;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
        this.retryAfterSeconds = -1;
    }

    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
        this.retryAfterSeconds = -1;
    }

    public BusinessException(ErrorCode errorCode, String message, long retryAfterSeconds) {
        super(message);
        this.errorCode = errorCode;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
