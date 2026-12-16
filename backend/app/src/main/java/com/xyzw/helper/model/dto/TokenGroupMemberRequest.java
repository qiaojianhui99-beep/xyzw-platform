package com.xyzw.helper.model.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record TokenGroupMemberRequest(@NotNull UUID tokenId) {
}
