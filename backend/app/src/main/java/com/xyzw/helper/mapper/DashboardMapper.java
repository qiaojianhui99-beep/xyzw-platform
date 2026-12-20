package com.xyzw.helper.mapper;

import com.xyzw.helper.persistence.DashboardCountRow;
import com.xyzw.helper.persistence.DashboardDailyRunRow;
import com.xyzw.helper.persistence.DashboardRecentRunRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** P8-3.4 Dashboard 聚合查询：全部按当前用户过滤。 */
@Mapper
public interface DashboardMapper {

    @Select("""
            SELECT status AS bucket, count(*) AS total
            FROM game_tokens
            WHERE user_id = #{userId}
            GROUP BY status
            """)
    List<DashboardCountRow> countTokensByStatus(@Param("userId") UUID userId);

    @Select("SELECT count(*) FROM scheduled_tasks WHERE user_id = #{userId} AND status <> 'ARCHIVED'")
    long countSchedules(@Param("userId") UUID userId);

    @Select("SELECT count(*) FROM scheduled_tasks WHERE user_id = #{userId} AND status = 'ENABLED'")
    long countEnabledSchedules(@Param("userId") UUID userId);

    @Select("""
            SELECT r.status AS bucket, count(*) AS total
            FROM scheduled_task_runs r
            JOIN scheduled_tasks t ON t.id = r.task_id
            WHERE t.user_id = #{userId} AND r.scheduled_for >= #{since}
            GROUP BY r.status
            """)
    List<DashboardCountRow> countRunsByStatusSince(@Param("userId") UUID userId,
                                                   @Param("since") OffsetDateTime since);

    @Select("""
            SELECT to_char(r.scheduled_for AT TIME ZONE #{zone}, 'YYYY-MM-DD') AS day,
                   count(*) AS total,
                   count(*) FILTER (WHERE r.status = 'SUCCEEDED') AS succeeded,
                   count(*) FILTER (WHERE r.status = 'FAILED') AS failed
            FROM scheduled_task_runs r
            JOIN scheduled_tasks t ON t.id = r.task_id
            WHERE t.user_id = #{userId} AND r.scheduled_for >= #{since}
            GROUP BY 1
            ORDER BY 1
            """)
    List<DashboardDailyRunRow> countDailyRunsSince(@Param("userId") UUID userId,
                                                    @Param("since") OffsetDateTime since,
                                                    @Param("zone") String zone);

    @Select("""
            SELECT r.id AS run_id, r.task_id, tp.name AS template_name, tp.kind AS template_kind,
                   r.status, r.scheduled_for, r.started_at, r.finished_at,
                   (SELECT count(*) FROM task_run_steps s
                    WHERE s.run_id = r.id AND s.status = 'UNKNOWN') AS unknown_step_count
            FROM scheduled_task_runs r
            JOIN scheduled_tasks t ON t.id = r.task_id
            JOIN task_templates tp ON tp.id = t.template_id
            WHERE t.user_id = #{userId}
            ORDER BY r.scheduled_for DESC, r.id
            LIMIT #{limit}
            """)
    List<DashboardRecentRunRow> findRecentRuns(@Param("userId") UUID userId, @Param("limit") int limit);

    @Select("""
            SELECT count(*)
            FROM task_run_steps s
            JOIN scheduled_task_runs r ON r.id = s.run_id
            JOIN scheduled_tasks t ON t.id = r.task_id
            WHERE t.user_id = #{userId} AND s.status = 'UNKNOWN'
            """)
    long countUnknownSteps(@Param("userId") UUID userId);

    @Select("""
            SELECT count(DISTINCT r.id)
            FROM task_run_steps s
            JOIN scheduled_task_runs r ON r.id = s.run_id
            JOIN scheduled_tasks t ON t.id = r.task_id
            WHERE t.user_id = #{userId} AND s.status = 'UNKNOWN'
            """)
    long countUnknownRuns(@Param("userId") UUID userId);
}
