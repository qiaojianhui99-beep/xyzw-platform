package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.UserEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface UserMapper extends BaseMapper<UserEntity> {
    @Select("SELECT * FROM users WHERE username = #{username}")
    UserEntity findByUsername(@Param("username") String normalizedUsername);

    @Select("SELECT * FROM users WHERE id = #{id}")
    UserEntity findById(@Param("id") java.util.UUID id);

    @Select("SELECT COUNT(*) FROM users")
    long countAll();

    /** 首用户管理员竞态串行化（§1）：事务内 advisory lock，事务结束自动释放；返回整数避免 MyBatis 映射 PG void 失败。 */
    @Select("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtext('xyzw:first-user'))) AS _lock")
    Integer lockFirstUserRegistration();

    /** 改密（§3.5）：提交即生效，旧 Access/Refresh 由 av 校验与显式撤销闭合。 */
    @Update("UPDATE users SET password_hash = #{hash}, auth_version = auth_version + 1, "
            + "updated_at = now() WHERE id = #{id}")
    int updatePasswordBumpVersion(@Param("id") java.util.UUID id, @Param("hash") String hash);

    /** 管理员踢人（§3.6）：仅递增 av，不改凭证。 */
    @Update("UPDATE users SET auth_version = auth_version + 1, updated_at = now() WHERE id = #{id}")
    int bumpAuthVersion(@Param("id") java.util.UUID id);
}
