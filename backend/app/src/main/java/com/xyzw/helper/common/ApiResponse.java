package com.xyzw.helper.common;

/**
 * 统一响应体：{code, message, data, requestId}。
 * requestId 由 RequestIdFilter 写入请求属性后在此自动带出，与响应头 X-Request-Id 一致。
 */
public record ApiResponse<T>(String code, String message, T data, String requestId) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(ErrorCode.OK.name(), ErrorCode.OK.getMessage(), data, RequestIds.current());
    }

    public static ApiResponse<Void> ok() {
        return ok(null);
    }

    public static <T> ApiResponse<T> fail(ErrorCode errorCode) {
        return fail(errorCode, errorCode.getMessage());
    }

    public static <T> ApiResponse<T> fail(ErrorCode errorCode, String message) {
        return new ApiResponse<>(errorCode.name(), message, null, RequestIds.current());
    }
}
