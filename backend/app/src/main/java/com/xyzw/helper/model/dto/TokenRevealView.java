package com.xyzw.helper.model.dto;

import java.util.UUID;

public record TokenRevealView(UUID id, String platform, String accountName, String credential) {
}
