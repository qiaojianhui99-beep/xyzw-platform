package com.xyzw.helper.model.dto;

import java.util.List;
import java.util.UUID;

public record TokenGroupView(UUID id, String name, List<UUID> tokenIds) {
}
