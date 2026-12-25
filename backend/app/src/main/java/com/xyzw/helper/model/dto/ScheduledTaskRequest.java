package com.xyzw.helper.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record ScheduledTaskRequest(
        @NotNull UUID templateId,
        @NotBlank @Size(max = 64, message = "cron 表达式最长 64 字符") String cron,
        @NotEmpty @Size(max = 100, message = "目标最多 100 个")
        List<@NotNull UUID> targetTokenIds,
        Boolean startPaused) {
    public ScheduledTaskRequest(UUID templateId, String cron, List<UUID> targetTokenIds) {
        this(templateId, cron, targetTokenIds, false);
    }
}
