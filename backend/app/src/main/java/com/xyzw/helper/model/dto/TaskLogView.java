package com.xyzw.helper.model.dto;

import java.time.OffsetDateTime;

public record TaskLogView(Long id, long seq, String level, String message, OffsetDateTime createdAt) {
}
