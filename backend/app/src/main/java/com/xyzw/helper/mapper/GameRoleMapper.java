package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.GameRoleEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.UUID;

@Mapper
public interface GameRoleMapper extends BaseMapper<GameRoleEntity> {
    /** 通过 token 归属用户过滤，跨用户按 token 查询返回空列表。 */
    @Select("""
            SELECT gr.* FROM game_roles gr
            JOIN game_tokens gt ON gt.id = gr.token_id
            WHERE gr.token_id = #{tokenId} AND gt.user_id = #{userId}
            ORDER BY gr.role_key
            """)
    List<GameRoleEntity> findOwnedByTokenId(@Param("tokenId") UUID tokenId, @Param("userId") UUID userId);

    @Select("SELECT * FROM game_roles WHERE id = #{id} AND token_id = #{tokenId}")
    GameRoleEntity findInToken(@Param("id") UUID id, @Param("tokenId") UUID tokenId);

    @Update("""
            UPDATE game_roles SET role_key = #{roleKey}, nickname = #{nickname}, server = #{server}
            WHERE id = #{id} AND token_id = #{tokenId}
            """)
    int updateRole(@Param("id") UUID id, @Param("tokenId") UUID tokenId,
                   @Param("roleKey") String roleKey, @Param("nickname") String nickname,
                   @Param("server") String server);

    @Delete("DELETE FROM game_roles WHERE id = #{id} AND token_id = #{tokenId}")
    int deleteRole(@Param("id") UUID id, @Param("tokenId") UUID tokenId);
}
