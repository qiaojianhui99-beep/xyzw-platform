package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.ScheduledTaskTargetEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.UUID;

@Mapper
public interface ScheduledTaskTargetMapper extends BaseMapper<ScheduledTaskTargetEntity> {
    @Insert("INSERT INTO scheduled_task_targets (task_id, token_id, user_id) "
            + "VALUES (#{taskId}, #{tokenId}, #{userId})")
    int insertTarget(@Param("taskId") UUID taskId, @Param("tokenId") UUID tokenId,
                     @Param("userId") UUID userId);

    @Delete("DELETE FROM scheduled_task_targets WHERE task_id = #{taskId} AND user_id = #{userId}")
    int deleteAllForTask(@Param("taskId") UUID taskId, @Param("userId") UUID userId);

    @Select("SELECT token_id FROM scheduled_task_targets WHERE task_id = #{taskId} AND user_id = #{userId} "
            + "ORDER BY token_id")
    List<UUID> findTokenIdsByTask(@Param("taskId") UUID taskId, @Param("userId") UUID userId);

    @Select("SELECT task_id, token_id, user_id FROM scheduled_task_targets WHERE user_id = #{userId} "
            + "ORDER BY task_id, token_id")
    List<ScheduledTaskTargetEntity> findByUser(@Param("userId") UUID userId);
}
