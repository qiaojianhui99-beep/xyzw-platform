package com.xyzw.helper.task;

/** 步骤执行器 SPI：返回非敏感摘要用于日志；失败抛 StepExecutionException，结果未知抛 StepUnknownResultException。 */
public interface StepExecutor {

    String execute(StepContext context, StepDefinition step);
}
