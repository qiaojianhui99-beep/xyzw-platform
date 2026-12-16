package com.xyzw.helper.model.dto;

import java.util.UUID;

public record GameRoleView(UUID id, UUID tokenId, String roleKey, String nickname, String server) {
}
