package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.TokenGroupEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.UUID;

@Mapper
public interface TokenGroupMapper extends BaseMapper<TokenGroupEntity> {
    @Select("SELECT * FROM token_groups WHERE id = #{id} AND user_id = #{userId}")
    TokenGroupEntity findOwnedById(@Param("id") UUID id, @Param("userId") UUID userId);

    @Select("SELECT * FROM token_groups WHERE user_id = #{userId} ORDER BY name, id")
    List<TokenGroupEntity> findByUserId(@Param("userId") UUID userId);

    @Delete("DELETE FROM token_groups WHERE id = #{id} AND user_id = #{userId}")
    int deleteOwned(@Param("id") UUID id, @Param("userId") UUID userId);
}
