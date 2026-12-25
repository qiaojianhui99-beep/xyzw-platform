package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.ScheduledTaskEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.UUID;

@Mapper
public interface ScheduledTaskMapper extends BaseMapper<ScheduledTaskEntity> {
    /** 可见（未软删除）的计划；归档行仅用于历史 Run 归属和筛选展示。 */
    @Select("SELECT * FROM scheduled_tasks WHERE id = #{id} AND user_id = #{userId} AND status <> 'ARCHIVED'")
    ScheduledTaskEntity findOwnedById(@Param("id") UUID id, @Param("userId") UUID userId);

    @Select("SELECT * FROM scheduled_tasks WHERE user_id = #{userId} AND status <> 'ARCHIVED' "
            + "ORDER BY created_at DESC, id")
    List<ScheduledTaskEntity> findByUserId(@Param("userId") UUID userId);

    /** 包含已删除归档行；仅用于历史执行记录的筛查/归属读取。 */
    @Select("""
            SELECT * FROM scheduled_tasks WHERE user_id = #{userId}
            ORDER BY CASE WHEN status = 'ARCHIVED' THEN 1 ELSE 0 END, created_at DESC, id
            """)
    List<ScheduledTaskEntity> findByUserIdIncludingArchived(@Param("userId") UUID userId);

    @Select("SELECT * FROM scheduled_tasks WHERE id = #{id} AND user_id = #{userId}")
    ScheduledTaskEntity findOwnedByIdIncludingArchived(@Param("id") UUID id, @Param("userId") UUID userId);

    @Insert("""
            INSERT INTO scheduled_tasks (id, user_id, template_id, cron, status, created_at, updated_at)
            VALUES (#{id}, #{userId}, #{templateId}, #{cron},
                    CASE WHEN #{paused} THEN 'PAUSED' ELSE 'ENABLED' END, now(), now())
            """)
    int insertTask(@Param("id") UUID id, @Param("userId") UUID userId,
                   @Param("templateId") UUID templateId, @Param("cron") String cron, @Param("paused") boolean paused);

    @Update("""
            UPDATE scheduled_tasks SET template_id = #{templateId}, cron = #{cron}, updated_at = now()
            WHERE id = #{id} AND user_id = #{userId} AND status <> 'ARCHIVED'
            """)
    int updateTask(@Param("id") UUID id, @Param("userId") UUID userId,
                   @Param("templateId") UUID templateId, @Param("cron") String cron);

    @Update("""
            UPDATE scheduled_tasks SET status = 'PAUSED', updated_at = now()
            WHERE id = #{id} AND user_id = #{userId} AND status = 'ENABLED'
            """)
    int pause(@Param("id") UUID id, @Param("userId") UUID userId);

    @Update("""
            UPDATE scheduled_tasks SET status = 'ENABLED', updated_at = now()
            WHERE id = #{id} AND user_id = #{userId} AND status = 'PAUSED'
            """)
    int resume(@Param("id") UUID id, @Param("userId") UUID userId);

    /** 软删除：已生成的 Run 仍通过外键归属该计划，历史不会被级联清掉。 */
    @Update("""
            UPDATE scheduled_tasks SET status = 'ARCHIVED', updated_at = now()
            WHERE id = #{id} AND user_id = #{userId} AND status <> 'ARCHIVED'
            """)
    int archiveOwned(@Param("id") UUID id, @Param("userId") UUID userId);

    @Select("SELECT count(*) FROM scheduled_tasks WHERE template_id = #{templateId} AND status <> 'ARCHIVED'")
    long countByTemplateId(@Param("templateId") UUID templateId);

    @Select("SELECT * FROM scheduled_tasks WHERE status = 'ENABLED' ORDER BY id")
    List<ScheduledTaskEntity> findEnabled();

    @Select("SELECT * FROM scheduled_tasks WHERE id = #{id}")
    ScheduledTaskEntity findById(@Param("id") UUID id);
}
