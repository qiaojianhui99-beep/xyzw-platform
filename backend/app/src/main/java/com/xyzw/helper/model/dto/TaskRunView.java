package com.xyzw.helper.model.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public record TaskRunView(UUID id, UUID taskId, OffsetDateTime scheduledFor, String status,
                          String workerId, String leaseOwner, OffsetDateTime leaseUntil,
                          OffsetDateTime startedAt, OffsetDateTime finishedAt) {
}
