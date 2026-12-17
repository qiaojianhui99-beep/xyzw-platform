package com.xyzw.helper.support;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.ThrowUtils;

import java.nio.charset.StandardCharsets;

/** JSONB 载荷统一体积上限校验：按序列化后的 UTF-8 字节数计算，错误消息不回显输入内容。 */
public final class JsonPayloads {

    public static final int MAX_JSON_BYTES = 64 * 1024;

    private JsonPayloads() {
    }

    public static void requireWithinLimit(String json, int maxBytes) {
        ThrowUtils.throwIf(json == null || json.getBytes(StandardCharsets.UTF_8).length > maxBytes,
                ErrorCode.VALIDATION_FAILED, "JSON 载荷超过上限");
    }
}
