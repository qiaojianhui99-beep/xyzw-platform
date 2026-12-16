package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

@Data
@Table("task_run_steps")
public class TaskRunStepEntity {
    @Id
    private UUID id;
    private UUID runId;
    private Integer stepNo;
    private String name;
    private String status;
    /** JSON 文本（checkpoint::text AS checkpoint）。 */
    private String checkpoint;
    private OffsetDateTime updatedAt;
}
