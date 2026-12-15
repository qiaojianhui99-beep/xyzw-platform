package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;
import lombok.ToString;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 仅持久层使用；接口响应必须通过单独的 DTO/VO 构建。 */
@Data
@Table("users")
public class UserEntity {
    @Id
    private UUID id;
    private String username;
    @ToString.Exclude
    private String passwordHash;
    private String displayName;
    private Long authVersion;
    private String status;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
}
