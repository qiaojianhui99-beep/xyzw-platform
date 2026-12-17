package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.UserStorageEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.UUID;

@Mapper
public interface UserStorageMapper extends BaseMapper<UserStorageEntity> {
    @Select("""
            SELECT user_id, key, value::text AS value, version, updated_at
            FROM user_storage WHERE user_id = #{userId} AND key = #{key}
            """)
    UserStorageEntity findOwned(@Param("userId") UUID userId, @Param("key") String key);

    @Select("SELECT key, version, updated_at FROM user_storage WHERE user_id = #{userId} ORDER BY key")
    List<UserStorageEntity> listMeta(@Param("userId") UUID userId);

    /** If-Match: 0 创建；主键冲突返回 0（调用方转 409 并携带最新版）。 */
    @Insert("""
            INSERT INTO user_storage (user_id, key, value, version, updated_at)
            VALUES (#{userId}, #{key}, CAST(#{value,jdbcType=VARCHAR} AS jsonb), 1, now())
            ON CONFLICT (user_id, key) DO NOTHING
            """)
    int insertNew(@Param("userId") UUID userId, @Param("key") String key,
                  @Param("value") String value);

    /** 乐观锁更新：只有当前 version 等于 expectedVersion 时才写入并自增。 */
    @Update("""
            UPDATE user_storage
            SET value = CAST(#{value,jdbcType=VARCHAR} AS jsonb), version = version + 1, updated_at = now()
            WHERE user_id = #{userId} AND key = #{key} AND version = #{expectedVersion}
            """)
    int updateConditional(@Param("userId") UUID userId, @Param("key") String key,
                          @Param("expectedVersion") long expectedVersion,
                          @Param("value") String value);

    @Delete("DELETE FROM user_storage WHERE user_id = #{userId} AND key = #{key}")
    int deleteOwned(@Param("userId") UUID userId, @Param("key") String key);

    @Delete("DELETE FROM user_storage WHERE user_id = #{userId} AND key = #{key} AND version = #{expectedVersion}")
    int deleteConditional(@Param("userId") UUID userId, @Param("key") String key,
                          @Param("expectedVersion") long expectedVersion);
}
