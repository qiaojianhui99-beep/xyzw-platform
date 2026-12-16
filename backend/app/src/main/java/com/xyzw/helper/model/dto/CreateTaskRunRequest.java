package com.xyzw.helper.model.dto;

import jakarta.validation.constraints.NotNull;

import java.time.OffsetDateTime;

/** 生成 Run 请求：scheduledFor 是幂等锚点（同一 task + scheduledFor 只允许一条）。 */
public record CreateTaskRunRequest(@NotNull OffsetDateTime scheduledFor) {
}
