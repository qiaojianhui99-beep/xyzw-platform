package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

@Data
@Table("scheduled_task_runs")
public class ScheduledTaskRunEntity {
    @Id
    private UUID id;
    private UUID taskId;
    private UUID batchUserId;
    private String batchConfig;
    private OffsetDateTime scheduledFor;
    private String status;
    private String workerId;
    private String leaseOwner;
    private OffsetDateTime leaseUntil;
    private OffsetDateTime startedAt;
    private OffsetDateTime finishedAt;
}
