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
}
