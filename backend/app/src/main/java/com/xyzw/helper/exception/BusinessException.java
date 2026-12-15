package com.xyzw.helper.exception;

import com.xyzw.helper.common.ErrorCode;

/** 业务异常：由 GlobalExceptionHandler 转换为对应 ErrorCode 与 HTTP 状态。 */
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }

    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
