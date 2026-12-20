package com.xyzw.helper.model.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record ScheduledTaskView(UUID id, UUID templateId, String cron, String cronZone,
                                List<OffsetDateTime> nextRunTimes, String status,
                                List<UUID> targetTokenIds,
                                OffsetDateTime createdAt, OffsetDateTime updatedAt) {
}
