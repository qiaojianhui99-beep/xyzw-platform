package com.xyzw.helper.notification;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.exception.ThrowUtils;

import java.util.Locale;

public enum NotificationEndpointKind {
    WECOM,
    DINGTALK,
    BARK,
    WEBHOOK;

    public static NotificationEndpointKind parse(String raw) {
        ThrowUtils.throwIf(raw == null || raw.isBlank(), ErrorCode.VALIDATION_FAILED, "通知类型不能为空");
        try {
            return NotificationEndpointKind.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "不支持的通知类型");
        }
    }
}
