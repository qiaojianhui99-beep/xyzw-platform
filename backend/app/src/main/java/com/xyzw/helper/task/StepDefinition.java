package com.xyzw.helper.task;

import java.util.Map;

/** 模板配置解析后的单个执行步骤定义。 */
public record StepDefinition(String name, String type, long sleepMs, boolean fail, boolean unknown,
                             String cmd, Map<String, Object> params) {
}
