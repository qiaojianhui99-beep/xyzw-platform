package com.xyzw.helper.integration.game;

import java.util.Collections;
import java.util.Map;

/** 游戏服务器命令响应视图（已解码 body）。 */
public record GameCommandResult(
        String cmd,
        long seq,
        int code,
        long serverTime,
        Object body,
        Map<String, Object> raw) {

    @SuppressWarnings("unchecked")
    public Map<String, Object> bodyMap() {
        if (body instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return Collections.emptyMap();
    }
}
