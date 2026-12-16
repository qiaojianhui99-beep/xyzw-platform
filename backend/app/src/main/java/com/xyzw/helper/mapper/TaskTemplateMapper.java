package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.TaskTemplateEntity;
import org.apache.ibatis.annotations.Delete;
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
            FROM task_templates WHERE id = #{id} AND user_id = #{userId}
            """)
    TaskTemplateEntity findOwnedById(@Param("id") UUID id, @Param("userId") UUID userId);

    @Select("""
            SELECT id, user_id, name, kind, config::text AS config, created_at, updated_at
            FROM task_templates WHERE user_id = #{userId}
            ORDER BY created_at DESC, id
            """)
    List<TaskTemplateEntity> findByUserId(@Param("userId") UUID userId);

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
            WHERE id = #{id} AND user_id = #{userId}
            """)
    int updateTemplate(@Param("id") UUID id, @Param("userId") UUID userId,
                       @Param("name") String name, @Param("kind") String kind,
                       @Param("config") String config);

    @Delete("DELETE FROM task_templates WHERE id = #{id} AND user_id = #{userId}")
    int deleteOwned(@Param("id") UUID id, @Param("userId") UUID userId);
}
