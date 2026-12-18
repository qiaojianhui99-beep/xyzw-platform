package com.xyzw.helper.task;

import java.util.Map;
import java.util.Set;

/** 模板配置解析后的单个执行步骤定义。 */
public record StepDefinition(
        String name,
        String type,
        long sleepMs,
        boolean fail,
        boolean unknown,
        String cmd,
        Map<String, Object> params,
        String action,
        Set<Integer> allowCodes,
        int repeat,
        long timeoutMs) {

    public StepDefinition(String name, String type, long sleepMs, boolean fail, boolean unknown,
                          String cmd, Map<String, Object> params) {
        this(name, type, sleepMs, fail, unknown, cmd, params, null, Set.of(), 1, 0L);
    }
}
