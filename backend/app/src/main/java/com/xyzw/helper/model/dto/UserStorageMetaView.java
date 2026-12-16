package com.xyzw.helper.model.dto;

import java.time.OffsetDateTime;

/** 键列表仅返回元数据，不返回值。 */
public record UserStorageMetaView(String key, long version, OffsetDateTime updatedAt) {
}
