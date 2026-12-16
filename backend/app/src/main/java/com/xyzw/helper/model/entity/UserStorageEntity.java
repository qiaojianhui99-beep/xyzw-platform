package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

/** value 为 JSON 文本（value::text AS value），读写统一走 UserStorageMapper 显式 SQL。 */
@Data
@Table("user_storage")
public class UserStorageEntity {
    @Id
    private UUID userId;
    @Id
    private String key;
    private String value;
    private Long version;
    private OffsetDateTime updatedAt;
}
