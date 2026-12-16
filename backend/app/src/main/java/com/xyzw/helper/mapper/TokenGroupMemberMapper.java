package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.TokenGroupMemberEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.UUID;

@Mapper
public interface TokenGroupMemberMapper extends BaseMapper<TokenGroupMemberEntity> {
    @Insert("INSERT INTO token_group_members (group_id, token_id, user_id) "
            + "VALUES (#{groupId}, #{tokenId}, #{userId})")
    int insertMember(@Param("groupId") UUID groupId, @Param("tokenId") UUID tokenId,
                     @Param("userId") UUID userId);

    /** 重复加入同一分组幂等成功；跨用户绑定仍由复合外键拒绝。 */
    @Insert("INSERT INTO token_group_members (group_id, token_id, user_id) "
            + "VALUES (#{groupId}, #{tokenId}, #{userId}) "
            + "ON CONFLICT (group_id, token_id) DO NOTHING")
    int insertMemberIfAbsent(@Param("groupId") UUID groupId, @Param("tokenId") UUID tokenId,
                             @Param("userId") UUID userId);

    @Delete("DELETE FROM token_group_members WHERE group_id = #{groupId} "
            + "AND token_id = #{tokenId} AND user_id = #{userId}")
    int deleteMember(@Param("groupId") UUID groupId, @Param("tokenId") UUID tokenId,
                     @Param("userId") UUID userId);

    @Select("SELECT token_id FROM token_group_members WHERE group_id = #{groupId} AND user_id = #{userId} "
            + "ORDER BY token_id")
    List<UUID> findTokenIds(@Param("groupId") UUID groupId, @Param("userId") UUID userId);

    @Select("SELECT group_id, token_id, user_id FROM token_group_members WHERE user_id = #{userId} "
            + "ORDER BY group_id, token_id")
    List<TokenGroupMemberEntity> findByUser(@Param("userId") UUID userId);
}
