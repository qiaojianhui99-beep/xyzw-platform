package com.xyzw.helper.model.dto;

import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.util.UUID;

public record TaskRunStepView(UUID id, int stepNo, String name, String status,
                              JsonNode checkpoint, OffsetDateTime updatedAt) {
}
