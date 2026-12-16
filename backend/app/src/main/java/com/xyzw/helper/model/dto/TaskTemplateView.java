package com.xyzw.helper.model.dto;

import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.util.UUID;

public record TaskTemplateView(UUID id, String name, String kind, JsonNode config,
                               OffsetDateTime createdAt, OffsetDateTime updatedAt) {
}
