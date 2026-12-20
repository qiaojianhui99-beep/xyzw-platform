package com.xyzw.helper.model.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 通知端点脱敏视图：只返回主机与不可逆尾号，不回显完整 URL / query / path secret。 */
public record NotificationEndpointView(
        UUID id,
        String name,
        String kind,
        boolean enabled,
        String targetHost,
        String targetHint,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
