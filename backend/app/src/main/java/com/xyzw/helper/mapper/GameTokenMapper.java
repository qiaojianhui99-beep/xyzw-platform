package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.GameTokenEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.UUID;

@Mapper
public interface GameTokenMapper extends BaseMapper<GameTokenEntity> {
    /** 归属过滤与读取合并为单条查询；未命中（不存在或他人资源）统一返回 null。 */
    @Select("SELECT * FROM game_tokens WHERE id = #{id} AND user_id = #{userId}")
    GameTokenEntity findOwnedById(@Param("id") UUID id, @Param("userId") UUID userId);

    /** 归属校验用的安全投影：不含 credential / credential_fingerprint。 */
    @Select("""
            SELECT id, user_id, platform, account_name, masked_hint, status, last_used_at,
                   created_at, updated_at
            FROM game_tokens WHERE id = #{id} AND user_id = #{userId}
            """)
    GameTokenEntity findOwnedMetaById(@Param("id") UUID id, @Param("userId") UUID userId);

    /** 仅归属校验需要的最小投影（不读取 credential）。 */
    @Select("SELECT id, user_id, status FROM game_tokens WHERE id = #{id}")
    GameTokenEntity findOwnerById(@Param("id") UUID id);

    /** 明文/更新入口专用：只返回 ACTIVE 且归属当前用户的记录（唯一允许 SELECT credential 的业务查询）。 */
    @Select("SELECT * FROM game_tokens WHERE id = #{id} AND user_id = #{userId} AND status = 'ACTIVE'")
    GameTokenEntity findActiveOwnedById(@Param("id") UUID id, @Param("userId") UUID userId);

    /** 掩码列表投影：显式列名，不包含 credential / credential_fingerprint。 */
    @Select("""
            SELECT id, platform, account_name, masked_hint, status, last_used_at
            FROM game_tokens
            WHERE user_id = #{userId} AND status <> 'REVOKED'
            ORDER BY created_at DESC, id
            """)
    List<GameTokenEntity> findSummariesByUser(@Param("userId") UUID userId);

    @Select("SELECT count(*) FROM game_tokens WHERE user_id = #{userId} "
            + "AND credential_fingerprint = #{fingerprint} AND status <> 'REVOKED'")
    int countByUserAndFingerprint(@Param("userId") UUID userId, @Param("fingerprint") String fingerprint);

    @Update("""
            UPDATE game_tokens SET platform = #{platform}, account_name = #{accountName}, updated_at = now()
            WHERE id = #{id} AND user_id = #{userId} AND status = 'ACTIVE'
            """)
    int updateProfile(@Param("id") UUID id, @Param("userId") UUID userId,
                      @Param("platform") String platform, @Param("accountName") String accountName);

    @Update("""
            UPDATE game_tokens
            SET platform = #{platform}, account_name = #{accountName},
                credential = #{credential}, credential_fingerprint = #{fingerprint},
                masked_hint = #{maskedHint}, updated_at = now()
            WHERE id = #{id} AND user_id = #{userId} AND status = 'ACTIVE'
            """)
    int updateWithCredential(@Param("id") UUID id, @Param("userId") UUID userId,
                             @Param("platform") String platform, @Param("accountName") String accountName,
                             @Param("credential") byte[] credential, @Param("fingerprint") String fingerprint,
                             @Param("maskedHint") String maskedHint);

    /** 过期写回：仅 ACTIVE → EXPIRED，返回 1 才能写幂等过期审计。 */
    @Update("""
            UPDATE game_tokens SET status = 'EXPIRED', updated_at = now()
            WHERE id = #{id} AND user_id = #{userId} AND status = 'ACTIVE'
            """)
    int markExpired(@Param("id") UUID id, @Param("userId") UUID userId);

    /** 原地续期：只更新 EXPIRED 记录的凭据字段，保留 id/分组成员/计划目标绑定。 */
    @Update("""
            UPDATE game_tokens
            SET credential = #{credential}, credential_fingerprint = #{fingerprint},
                masked_hint = #{maskedHint}, status = 'ACTIVE', updated_at = now()
            WHERE id = #{id} AND user_id = #{userId} AND status = 'EXPIRED'
            """)
    int rotateExpiredCredential(@Param("id") UUID id, @Param("userId") UUID userId,
                                @Param("credential") byte[] credential, @Param("fingerprint") String fingerprint,
                                @Param("maskedHint") String maskedHint);

    @Update("""
            UPDATE game_tokens SET status = 'REVOKED', updated_at = now()
            WHERE id = #{id} AND user_id = #{userId} AND status <> 'REVOKED'
            """)
    int revoke(@Param("id") UUID id, @Param("userId") UUID userId);

    @Update("UPDATE game_tokens SET last_used_at = now(), updated_at = now() "
            + "WHERE id = #{id} AND user_id = #{userId} AND status = 'ACTIVE'")
    int touchLastUsed(@Param("id") UUID id, @Param("userId") UUID userId);
}
