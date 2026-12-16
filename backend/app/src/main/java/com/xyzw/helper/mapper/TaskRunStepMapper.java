package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.TaskRunStepEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.UUID;

@Mapper
public interface TaskRunStepMapper extends BaseMapper<TaskRunStepEntity> {
    @Select("""
            SELECT id, run_id, step_no, name, status, checkpoint::text AS checkpoint, updated_at
            FROM task_run_steps WHERE run_id = #{runId} ORDER BY step_no
            """)
    List<TaskRunStepEntity> findByRunId(@Param("runId") UUID runId);
}
