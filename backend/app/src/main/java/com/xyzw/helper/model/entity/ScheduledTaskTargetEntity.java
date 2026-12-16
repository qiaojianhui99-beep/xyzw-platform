package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.util.UUID;

@Data
@Table("scheduled_task_targets")
public class ScheduledTaskTargetEntity {
    @Id
    private UUID taskId;
    @Id
    private UUID tokenId;
    private UUID userId;
}
