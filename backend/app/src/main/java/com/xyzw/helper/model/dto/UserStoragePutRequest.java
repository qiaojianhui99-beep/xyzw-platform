package com.xyzw.helper.model.dto;

import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.JsonNode;

public record UserStoragePutRequest(@NotNull JsonNode value) {
}
