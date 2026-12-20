package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.NotificationDeliveryEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Mapper
public interface NotificationDeliveryMapper extends BaseMapper<NotificationDeliveryEntity> {

    @Select("""
            SELECT id, endpoint_id, user_id, event_key, event_type, payload::text AS payload,
                   status, attempts, next_attempt_at, last_error, created_at, updated_at
            FROM notification_deliveries
            WHERE status = 'PENDING' AND next_attempt_at <= #{now}
            ORDER BY next_attempt_at, id
            LIMIT #{limit}
            """)
    List<NotificationDeliveryEntity> findDue(@Param("now") OffsetDateTime now, @Param("limit") int limit);

    @Select("""
            SELECT id, endpoint_id, user_id, event_key, event_type, payload::text AS payload,
                   status, attempts, next_attempt_at, last_error, created_at, updated_at
            FROM notification_deliveries WHERE id = #{id}
            """)
    NotificationDeliveryEntity findById(@Param("id") Long id);

    /** 领取一条到期投递：将 next_attempt_at 短暂延后，避免并发重复发送。 */
    @Update("""
            UPDATE notification_deliveries
            SET next_attempt_at = #{leaseUntil}, updated_at = now()
            WHERE id = #{id} AND status = 'PENDING' AND next_attempt_at <= #{now}
            """)
    int claim(@Param("id") Long id, @Param("now") OffsetDateTime now,
              @Param("leaseUntil") OffsetDateTime leaseUntil);

    @Update("""
            UPDATE notification_deliveries
            SET status = #{status}, attempts = #{attempts}, next_attempt_at = #{nextAttemptAt},
                last_error = #{lastError}, updated_at = now()
            WHERE id = #{id}
            """)
    int updateResult(@Param("id") Long id,
                     @Param("status") String status,
                     @Param("attempts") int attempts,
                     @Param("nextAttemptAt") OffsetDateTime nextAttemptAt,
                     @Param("lastError") String lastError);

    /**
     * 为某用户全部启用端点入队同一事件；(endpoint_id, event_key) 唯一约束负责去重，
     * 重复调用（API 重试 / Worker 重跑）不会产生重复通知。
     */
    @Insert("""
            INSERT INTO notification_deliveries (endpoint_id, user_id, event_key, event_type, payload)
            SELECT e.id, e.user_id, #{eventKey}, #{eventType}, CAST(#{payload} AS jsonb)
            FROM notification_endpoints e
            WHERE e.user_id = #{userId} AND e.enabled = TRUE
            ON CONFLICT (endpoint_id, event_key) DO NOTHING
            """)
    int enqueueForUser(@Param("userId") UUID userId,
                       @Param("eventKey") String eventKey,
                       @Param("eventType") String eventType,
                       @Param("payload") String payload);

    @Select("SELECT count(*) FROM notification_deliveries WHERE status = 'PENDING'")
    long countPending();
}
