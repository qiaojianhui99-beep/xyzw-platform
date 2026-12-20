package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

@Data
@Table("task_templates")
public class TaskTemplateEntity {
    @Id
    private UUID id;
    private UUID userId;
    private String name;
    private String kind;
    /** JSON 文本（查询时 config::text AS config，写入时 CAST AS jsonb）。 */
    private String config;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    /** 软删除时间；仅列表/编辑查询过滤，历史 Run 仍可读取模板快照。 */
    private OffsetDateTime deletedAt;
}
