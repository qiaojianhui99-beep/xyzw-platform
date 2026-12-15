package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.UserRoleEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.UUID;

@Mapper
public interface UserRoleMapper extends BaseMapper<UserRoleEntity> {
    @Select("""
            SELECT r.name FROM user_roles r
            JOIN user_user_roles ur ON ur.role_id = r.id
            WHERE ur.user_id = #{userId}
            ORDER BY r.name
            """)
    List<String> findRoleNames(@Param("userId") UUID userId);
}
