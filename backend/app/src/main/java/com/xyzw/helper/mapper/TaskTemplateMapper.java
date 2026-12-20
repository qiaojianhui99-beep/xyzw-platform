package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.TaskTemplateEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.UUID;

@Mapper
public interface TaskTemplateMapper extends BaseMapper<TaskTemplateEntity> {
    @Select("""
            SELECT id, user_id, name, kind, config::text AS config, created_at, updated_at
            FROM task_templates WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL
            FOR SHARE
            """)
    TaskTemplateEntity findOwnedById(@Param("id") UUID id, @Param("userId") UUID userId);

    /** 软删除前锁住模板，与计划创建/改绑的 FOR SHARE 串行化。 */
    @Select("""
            SELECT id, user_id, name, kind, config::text AS config, created_at, updated_at
            FROM task_templates WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL
            FOR UPDATE
            """)
    TaskTemplateEntity lockOwnedActiveById(@Param("id") UUID id, @Param("userId") UUID userId);

    /** 不过滤 deleted_at：Worker/通知读取历史 Run 对应模板快照时使用。 */
    @Select("SELECT * FROM task_templates WHERE id = #{id}")
    TaskTemplateEntity findById(@Param("id") UUID id);

    @Select("""
            SELECT id, user_id, name, kind, config::text AS config, created_at, updated_at
            FROM task_templates WHERE user_id = #{userId} AND deleted_at IS NULL
            ORDER BY created_at DESC, id
            """)
    List<TaskTemplateEntity> findByUserId(@Param("userId") UUID userId);

    @Select("""
            SELECT id, user_id, name, kind, config::text AS config, created_at, updated_at, deleted_at
            FROM task_templates WHERE user_id = #{userId}
            ORDER BY CASE WHEN deleted_at IS NULL THEN 0 ELSE 1 END, created_at DESC, id
            """)
    List<TaskTemplateEntity> findByUserIdIncludingDeleted(@Param("userId") UUID userId);

    @Insert("""
            INSERT INTO task_templates (id, user_id, name, kind, config, created_at, updated_at)
            VALUES (#{id}, #{userId}, #{name}, #{kind}, CAST(#{config,jdbcType=VARCHAR} AS jsonb), now(), now())
            """)
    int insertTemplate(@Param("id") UUID id, @Param("userId") UUID userId,
                       @Param("name") String name, @Param("kind") String kind,
                       @Param("config") String config);

    @Update("""
            UPDATE task_templates
            SET name = #{name}, kind = #{kind}, config = CAST(#{config,jdbcType=VARCHAR} AS jsonb),
                updated_at = now()
            WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL
            """)
    int updateTemplate(@Param("id") UUID id, @Param("userId") UUID userId,
                       @Param("name") String name, @Param("kind") String kind,
                       @Param("config") String config);

    /** 软删除：保留行供已归档计划的历史 Run 关联模板名与类型。 */
    @Update("""
            UPDATE task_templates SET deleted_at = now(), updated_at = now()
            WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL
            """)
    int softDeleteOwned(@Param("id") UUID id, @Param("userId") UUID userId);
}
