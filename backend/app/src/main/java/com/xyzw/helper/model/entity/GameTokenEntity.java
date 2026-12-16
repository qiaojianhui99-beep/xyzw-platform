package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;
import lombok.ToString;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 仅持久层使用；credential 密文不得进入任何业务响应投影。 */
@Data
@Table("game_tokens")
public class GameTokenEntity {
    @Id
    private UUID id;
    private UUID userId;
    private String platform;
    private String accountName;
    @ToString.Exclude
    private byte[] credential;
    private String credentialFingerprint;
    private String maskedHint;
    private String status;
    private OffsetDateTime lastUsedAt;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
}
