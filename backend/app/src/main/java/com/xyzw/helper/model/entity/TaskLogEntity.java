package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

@Data
@Table("task_logs")
public class TaskLogEntity {
    @Id
    private Long id;
    private UUID runId;
    private Long seq;
    private String level;
    private String message;
    private OffsetDateTime createdAt;
}
