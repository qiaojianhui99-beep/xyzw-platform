package com.xyzw.helper.persistence;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.model.entity.UserEntity;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

/** 对用户名唯一约束作精确转换，不将其他完整性错误误报为用户名重复。 */
@Repository
public class UserRepository {
    private final UserMapper userMapper;

    public UserRepository(UserMapper userMapper) {
        this.userMapper = userMapper;
    }

    public void insert(UserEntity user) {
        try {
            userMapper.insertSelective(user);
        } catch (DuplicateKeyException exception) {
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof PSQLException pg && "23505".equals(pg.getSQLState())
                        && pg.getServerErrorMessage() != null
                        && "uk_users_username".equals(pg.getServerErrorMessage().getConstraint())) {
                    throw new BusinessException(ErrorCode.USERNAME_TAKEN);
                }
            }
            throw exception;
        }
    }
}
