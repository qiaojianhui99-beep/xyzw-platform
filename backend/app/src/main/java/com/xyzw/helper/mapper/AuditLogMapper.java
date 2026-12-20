package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.AuditLogEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Mapper
public interface AuditLogMapper extends BaseMapper<AuditLogEntity> {
    @Insert("""
            INSERT INTO audit_logs (user_id, action, target_type, target_id, detail, request_id, ip)
            VALUES (#{userId}, #{action}, #{targetType,jdbcType=VARCHAR}, #{targetId,jdbcType=VARCHAR},
                    CAST(#{detail,jdbcType=VARCHAR} AS jsonb), #{requestId,jdbcType=VARCHAR}, #{ip,jdbcType=VARCHAR})
            """)
    int insertLog(@Param("userId") UUID userId,
                  @Param("action") String action,
                  @Param("targetType") String targetType,
                  @Param("targetId") String targetId,
                  @Param("detail") String detail,
                  @Param("requestId") String requestId,
                  @Param("ip") String ip);

    @Select("""
            <script>
            SELECT id, user_id, action, target_type, target_id, detail::text AS detail,
                   request_id, ip, created_at
            FROM audit_logs
            <where>
                <if test="userId != null">AND user_id = #{userId}</if>
                <if test="action != null and action != ''">AND action = #{action}</if>
                <if test="from != null">AND created_at &gt;= #{from}</if>
                <if test="to != null">AND created_at &lt; #{to}</if>
            </where>
            ORDER BY created_at DESC, id DESC
            LIMIT #{size} OFFSET #{offset}
            </script>
            """)
    List<AuditLogEntity> search(@Param("userId") UUID userId,
                                @Param("action") String action,
                                @Param("from") OffsetDateTime from,
                                @Param("to") OffsetDateTime to,
                                @Param("size") int size,
                                @Param("offset") long offset);

    /** 保留治理：按 created_at 选取过期审计日志候选。 */
    @Select("""
            SELECT id FROM audit_logs
            WHERE created_at < #{cutoff}
            ORDER BY created_at, id
            LIMIT #{limit}
            """)
    List<Long> findExpiredIds(@Param("cutoff") OffsetDateTime cutoff, @Param("limit") int limit);

    @Select("SELECT count(*) FROM audit_logs WHERE created_at < #{cutoff}")
    long countExpired(@Param("cutoff") OffsetDateTime cutoff);

    @Delete("""
            <script>
            DELETE FROM audit_logs
            WHERE created_at &lt; #{cutoff}
              AND id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deleteExpiredByIds(@Param("ids") List<Long> ids, @Param("cutoff") OffsetDateTime cutoff);

    @Select("""
            <script>
            SELECT count(*)
            FROM audit_logs
            <where>
                <if test="userId != null">AND user_id = #{userId}</if>
                <if test="action != null and action != ''">AND action = #{action}</if>
                <if test="from != null">AND created_at &gt;= #{from}</if>
                <if test="to != null">AND created_at &lt; #{to}</if>
            </where>
            </script>
            """)
    long countSearch(@Param("userId") UUID userId,
                     @Param("action") String action,
                     @Param("from") OffsetDateTime from,
                     @Param("to") OffsetDateTime to);
}
