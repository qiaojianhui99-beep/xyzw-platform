package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 通知投递队列行；payload 仅含脱敏事件字段，event_key 用于 (endpoint_id, event_key) 去重。 */
@Data
@Table("notification_deliveries")
public class NotificationDeliveryEntity {
    @Id
    private Long id;
    private UUID endpointId;
    private UUID userId;
    private String eventKey;
    private String eventType;
    private String payload;
    private String status;
    private Integer attempts;
    private OffsetDateTime nextAttemptAt;
    private String lastError;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
}
