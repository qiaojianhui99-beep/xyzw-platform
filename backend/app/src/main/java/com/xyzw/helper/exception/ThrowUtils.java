package com.xyzw.helper.exception;

import com.xyzw.helper.common.ErrorCode;

/** 业务条件断言；DTO 格式校验使用 @Valid，异常只在条件成立时创建。 */
public final class ThrowUtils {

    private ThrowUtils() {
    }

    public static void throwIf(boolean condition, ErrorCode errorCode) {
        if (condition) {
            throw new BusinessException(errorCode);
        }
    }

    /** message 必须是可公开给调用方的信息，不得包含凭证或底层异常详情。 */
    public static void throwIf(boolean condition, ErrorCode errorCode, String message) {
        if (condition) {
            throw new BusinessException(errorCode, message);
        }
    }
}
