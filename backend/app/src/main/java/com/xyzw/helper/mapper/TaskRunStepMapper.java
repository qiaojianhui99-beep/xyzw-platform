package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.TaskRunStepEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.UUID;

@Mapper
public interface TaskRunStepMapper extends BaseMapper<TaskRunStepEntity> {
    @Select("""
            SELECT id, run_id, step_no, name, status, checkpoint::text AS checkpoint, updated_at
            FROM task_run_steps WHERE run_id = #{runId} ORDER BY step_no
            """)
    List<TaskRunStepEntity> findByRunId(@Param("runId") UUID runId);

    @Insert("""
            INSERT INTO task_run_steps (id, run_id, step_no, name, status)
            VALUES (#{id}, #{runId}, #{stepNo}, #{name}, 'PENDING')
            ON CONFLICT (run_id, step_no) DO NOTHING
            """)
    int insertStepIfAbsent(@Param("id") UUID id, @Param("runId") UUID runId,
                           @Param("stepNo") int stepNo, @Param("name") String name);

    @Update("""
            UPDATE task_run_steps SET status = 'RUNNING', updated_at = now()
            WHERE id = #{id} AND status IN ('PENDING', 'RUNNING')
            """)
    int markRunning(@Param("id") UUID id);

    @Update("""
            UPDATE task_run_steps
            SET status = #{status},
                checkpoint = CAST(#{checkpoint} AS jsonb),
                updated_at = now()
            WHERE id = #{id}
            """)
    int updateStatusAndCheckpoint(@Param("id") UUID id, @Param("status") String status,
                                  @Param("checkpoint") String checkpoint);

    @Update("""
            UPDATE task_run_steps SET status = 'CANCELED', updated_at = now()
            WHERE run_id = #{runId} AND status = 'PENDING'
            """)
    int cancelPendingSteps(@Param("runId") UUID runId);

    @Update("""
            UPDATE task_run_steps SET status = 'UNKNOWN', updated_at = now()
            WHERE run_id = #{runId} AND status = 'RUNNING'
            """)
    int markRunningStepsUnknown(@Param("runId") UUID runId);
}
