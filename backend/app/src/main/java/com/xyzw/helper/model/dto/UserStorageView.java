package com.xyzw.helper.model.dto;

import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;

public record UserStorageView(String key, JsonNode value, long version, OffsetDateTime updatedAt) {
}
