package com.xyzw.helper.exception;

import com.xyzw.helper.common.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ThrowUtilsTest {

    @Test
    void falseConditionDoesNotThrow() {
        assertDoesNotThrow(() -> ThrowUtils.throwIf(false, ErrorCode.USER_NOT_FOUND));
    }

    @Test
    void trueConditionPreservesErrorCodeAndDefaultMessage() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> ThrowUtils.throwIf(true, ErrorCode.USER_NOT_FOUND));
        assertEquals(ErrorCode.USER_NOT_FOUND, exception.getErrorCode());
        assertEquals(ErrorCode.USER_NOT_FOUND.getMessage(), exception.getMessage());
    }

    @Test
    void supportsPublicBusinessMessage() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> ThrowUtils.throwIf(true, ErrorCode.VALIDATION_FAILED, "用户名格式不正确"));
        assertEquals(ErrorCode.VALIDATION_FAILED, exception.getErrorCode());
        assertEquals("用户名格式不正确", exception.getMessage());
    }
}
