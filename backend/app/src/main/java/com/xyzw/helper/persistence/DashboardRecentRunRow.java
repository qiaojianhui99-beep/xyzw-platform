package com.xyzw.helper.persistence;

import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

/** MyBatis 最近 Run 摘要行。 */
@Data
public class DashboardRecentRunRow {
    private UUID runId;
    private UUID taskId;
    private String templateName;
    private String templateKind;
    private String status;
    private OffsetDateTime scheduledFor;
    private OffsetDateTime startedAt;
    private OffsetDateTime finishedAt;
    private long unknownStepCount;
}
