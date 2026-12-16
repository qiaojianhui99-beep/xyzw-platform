package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 审计日志实体；detail 在 T4 查询时用 detail::text 读取，写入走显式 SQL。 */
@Data
@Table("audit_logs")
public class AuditLogEntity {
    @Id
    private Long id;
    private UUID userId;
    private String action;
    private String targetType;
    private String targetId;
    private String detail;
    private String requestId;
    private String ip;
    private OffsetDateTime createdAt;
}
