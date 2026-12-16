package com.xyzw.helper.model.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 掩码列表项：永不包含 credential / fingerprint 字段。 */
public record TokenSummaryView(
        UUID id, String platform, String accountName, String maskedHint,
        String status, OffsetDateTime lastUsedAt) {
}
