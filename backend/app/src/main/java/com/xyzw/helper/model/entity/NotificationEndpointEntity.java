package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;
import lombok.ToString;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 用户级通知端点；endpointCiphertext 为 AES-GCM 密文，不得进入任何响应投影或日志。 */
@Data
@Table("notification_endpoints")
public class NotificationEndpointEntity {
    @Id
    private UUID id;
    private UUID userId;
    private String kind;
    private String name;
    @ToString.Exclude
    private byte[] endpointCiphertext;
    private Boolean enabled;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
}
