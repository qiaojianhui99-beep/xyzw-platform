package com.xyzw.helper.model.dto;

import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;

public record AuditLogView(Long id, String userId, String action, String targetType,
                           String targetId, JsonNode detail, String requestId, String ip,
                           OffsetDateTime createdAt) {
}
