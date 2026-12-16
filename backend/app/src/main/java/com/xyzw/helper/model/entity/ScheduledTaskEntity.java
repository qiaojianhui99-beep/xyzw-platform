package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

@Data
@Table("scheduled_tasks")
public class ScheduledTaskEntity {
    @Id
    private UUID id;
    private UUID userId;
    private UUID templateId;
    private String cron;
    private String status;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
}
