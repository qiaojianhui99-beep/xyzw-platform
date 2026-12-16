package com.xyzw.helper.model.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record TaskRunDetailView(UUID id, UUID taskId, OffsetDateTime scheduledFor, String status,
                                String workerId, String leaseOwner, OffsetDateTime leaseUntil,
                                OffsetDateTime startedAt, OffsetDateTime finishedAt,
                                List<TaskRunStepView> steps) {
}
