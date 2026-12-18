package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.TaskLogEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.UUID;

@Mapper
public interface TaskLogMapper extends BaseMapper<TaskLogEntity> {
    @Select("""
            SELECT id, run_id, seq, level, message, created_at
            FROM task_logs WHERE run_id = #{runId} AND seq > #{afterSeq}
            ORDER BY seq LIMIT #{limit}
            """)
    List<TaskLogEntity> findAfterSeq(@Param("runId") UUID runId,
                                     @Param("afterSeq") long afterSeq,
                                     @Param("limit") int limit);

    /** 取 run 行锁，保证同一 Run 的日志序号单调且并发安全。 */
    @Select("SELECT id FROM scheduled_task_runs WHERE id = #{runId} FOR UPDATE")
    UUID lockRunForLog(@Param("runId") UUID runId);

    @Select("""
            INSERT INTO task_logs (run_id, seq, level, message)
            SELECT #{runId}, COALESCE(MAX(seq), 0) + 1, #{level}, #{message}
            FROM task_logs WHERE run_id = #{runId}
            RETURNING id, run_id, seq, level, message, created_at
            """)
    com.xyzw.helper.model.entity.TaskLogEntity appendLog(@Param("runId") UUID runId,
                                                         @Param("level") String level,
                                                         @Param("message") String message);
}
