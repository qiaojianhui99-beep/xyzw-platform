package com.xyzw.helper.mapper;

import com.mybatisflex.core.BaseMapper;
import com.xyzw.helper.model.entity.ScheduledTaskRunEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Mapper
public interface ScheduledTaskRunMapper extends BaseMapper<ScheduledTaskRunEntity> {
    @Insert("""
            INSERT INTO scheduled_task_runs (id, task_id, scheduled_for, status)
            VALUES (#{id}, #{taskId}, #{scheduledFor}, 'PENDING')
            """)
    int insertRun(@Param("id") UUID id, @Param("taskId") UUID taskId,
                  @Param("scheduledFor") OffsetDateTime scheduledFor);

    @Insert("""
            INSERT INTO scheduled_task_runs (id, batch_user_id, batch_request_id, batch_config, scheduled_for, status)
            VALUES (#{id}, #{userId}, #{requestId}, CAST(#{config} AS jsonb), now(), 'PENDING')
            """)
    int insertBatchRun(@Param("id") UUID id, @Param("userId") UUID userId,
                       @Param("requestId") UUID requestId, @Param("config") String config);

    @Select("SELECT id, scheduled_for, status, worker_id, lease_owner, lease_until, started_at, finished_at "
            + "FROM scheduled_task_runs WHERE batch_user_id = #{userId} "
            + "ORDER BY scheduled_for DESC, id LIMIT #{size} OFFSET #{offset}")
    List<ScheduledTaskRunEntity> findBatches(@Param("userId") UUID userId,
                                             @Param("size") int size, @Param("offset") long offset);

    @Select("SELECT count(*) FROM scheduled_task_runs WHERE batch_user_id = #{userId}")
    long countBatches(@Param("userId") UUID userId);

    /** 两种来源的详情、日志、订阅共用归属校验。 */
    @Select("""
            SELECT r.* FROM scheduled_task_runs r
            LEFT JOIN scheduled_tasks t ON t.id = r.task_id
            WHERE r.id = #{id} AND (t.user_id = #{userId} OR r.batch_user_id = #{userId})
            """)
    ScheduledTaskRunEntity findOwnedById(@Param("id") UUID id, @Param("userId") UUID userId);

    @Select("SELECT * FROM scheduled_task_runs WHERE task_id = #{taskId} "
            + "ORDER BY scheduled_for DESC, id LIMIT #{size} OFFSET #{offset}")
    List<ScheduledTaskRunEntity> findByTaskId(@Param("taskId") UUID taskId,
                                              @Param("size") int size, @Param("offset") long offset);

    @Select("SELECT count(*) FROM scheduled_task_runs WHERE task_id = #{taskId}")
    long countByTaskId(@Param("taskId") UUID taskId);

    /** 取消：仅 PENDING / RUNNING 可在归属校验通过后原子转为 CANCELED。 */
    @Update("""
            UPDATE scheduled_task_runs SET status = 'CANCELED', finished_at = now()
            WHERE id = #{id} AND status IN ('PENDING', 'RUNNING')
              AND (batch_user_id = #{userId} OR EXISTS (SELECT 1 FROM scheduled_tasks t WHERE t.id = scheduled_task_runs.task_id
                          AND t.user_id = #{userId}))
            """)
    int cancelOwned(@Param("id") UUID id, @Param("userId") UUID userId);

    /** PENDING → RUNNING（乐观条件更新，供 Phase 5 Worker 领取使用）。 */
    @Update("""
            UPDATE scheduled_task_runs
            SET status = 'RUNNING', worker_id = #{workerId}, lease_owner = #{workerId},
                lease_until = #{leaseUntil}, started_at = now()
            WHERE id = #{id} AND status = 'PENDING'
            """)
    int start(@Param("id") UUID id, @Param("workerId") String workerId,
              @Param("leaseUntil") OffsetDateTime leaseUntil);

    /** RUNNING → SUCCEEDED / FAILED。 */
    @Update("""
            UPDATE scheduled_task_runs SET status = #{targetStatus}, finished_at = now()
            WHERE id = #{id} AND status = 'RUNNING'
            """)
    int finish(@Param("id") UUID id, @Param("targetStatus") String targetStatus);

    /** RUNNING → TIMEOUT（租约过期由回收器调用）。 */
    @Update("UPDATE scheduled_task_runs SET status = 'TIMEOUT', finished_at = now() "
            + "WHERE id = #{id} AND status = 'RUNNING'")
    int timeout(@Param("id") UUID id);

    /** 调度器幂等生成：同一 (task_id, scheduled_for) 已存在时跳过。 */
    @Insert("""
            INSERT INTO scheduled_task_runs (id, task_id, scheduled_for, status)
            VALUES (#{id}, #{taskId}, #{scheduledFor}, 'PENDING')
            ON CONFLICT (task_id, scheduled_for) DO NOTHING
            """)
    int insertRunIfAbsent(@Param("id") UUID id, @Param("taskId") UUID taskId,
                          @Param("scheduledFor") OffsetDateTime scheduledFor);

    @Select("SELECT max(scheduled_for) FROM scheduled_task_runs WHERE task_id = #{taskId}")
    OffsetDateTime findMaxScheduledFor(@Param("taskId") UUID taskId);

    /** Worker 领取：按 scheduled_for 先进先出，FOR UPDATE SKIP LOCKED 避免多 Worker 重复执行。 */
    @Select("""
            SELECT * FROM scheduled_task_runs
            WHERE status = 'PENDING' AND scheduled_for <= #{now}
              AND (NOT #{batchOnly} OR batch_user_id IS NOT NULL)
            ORDER BY scheduled_for, id
            FOR UPDATE SKIP LOCKED
            LIMIT 1
            """)
    ScheduledTaskRunEntity lockNextClaimable(@Param("now") OffsetDateTime now, @Param("batchOnly") boolean batchOnly);

    @Select("SELECT * FROM scheduled_task_runs WHERE id = #{id}")
    ScheduledTaskRunEntity findById(@Param("id") UUID id);

    @Select("SELECT status, lease_owner FROM scheduled_task_runs WHERE id = #{id}")
    ScheduledTaskRunEntity findStatusById(@Param("id") UUID id);

    /** 续租：仅当前租约持有者且仍为 RUNNING 时生效。 */
    @Update("""
            UPDATE scheduled_task_runs SET lease_until = #{leaseUntil}
            WHERE id = #{id} AND status = 'RUNNING' AND lease_owner = #{workerId}
            """)
    int renewLease(@Param("id") UUID id, @Param("workerId") String workerId,
                   @Param("leaseUntil") OffsetDateTime leaseUntil);

    /** 完成：仅当前租约持有者且仍为 RUNNING 时可写终态，防止被取消/超时后覆盖。 */
    @Update("""
            UPDATE scheduled_task_runs SET status = #{targetStatus}, finished_at = now()
            WHERE id = #{id} AND status = 'RUNNING' AND lease_owner = #{workerId}
            """)
    int finishOwned(@Param("id") UUID id, @Param("workerId") String workerId,
                    @Param("targetStatus") String targetStatus);

    /** 保留治理：跳过 RUNNING/PENDING，仅返回终态且早已完成的 Run 候选。 */
    @Select("""
            SELECT id FROM scheduled_task_runs
            WHERE status IN ('SUCCEEDED', 'FAILED', 'TIMEOUT', 'CANCELED')
              AND finished_at < #{cutoff}
            ORDER BY finished_at, id
            LIMIT #{limit}
            """)
    List<UUID> findExpiredTerminalIds(@Param("cutoff") OffsetDateTime cutoff, @Param("limit") int limit);

    @Select("""
            SELECT count(*) FROM scheduled_task_runs
            WHERE status IN ('SUCCEEDED', 'FAILED', 'TIMEOUT', 'CANCELED')
              AND finished_at < #{cutoff}
            """)
    long countExpiredTerminalRuns(@Param("cutoff") OffsetDateTime cutoff);

    /** 删除候选 Run（外键级联清理 task_run_steps / task_logs）；再次校验状态与时间边界。 */
    @Delete("""
            <script>
            DELETE FROM scheduled_task_runs
            WHERE status IN ('SUCCEEDED', 'FAILED', 'TIMEOUT', 'CANCELED')
              AND finished_at &lt; #{cutoff}
              AND id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deleteExpiredRunIds(@Param("ids") List<UUID> ids, @Param("cutoff") OffsetDateTime cutoff);

    /** 队列 PENDING 数量，供 xyzw_task_queue_pending Gauge 短周期读取。 */
    @Select("SELECT count(*) FROM scheduled_task_runs WHERE status = 'PENDING'")
    long countPendingRuns();

    /** 租约过期回收候选：锁定仍为 RUNNING 且租约已过期的行。 */
    @Select("""
            SELECT * FROM scheduled_task_runs
            WHERE status = 'RUNNING' AND lease_until < #{now}
              AND (NOT #{batchOnly} OR batch_user_id IS NOT NULL)
            ORDER BY lease_until, id
            FOR UPDATE SKIP LOCKED
            """)
    List<ScheduledTaskRunEntity> lockExpiredRunning(@Param("now") OffsetDateTime now, @Param("batchOnly") boolean batchOnly);
}
