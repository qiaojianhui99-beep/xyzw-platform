package com.xyzw.helper.task;

import com.xyzw.helper.mapper.ScheduledTaskMapper;
import com.xyzw.helper.mapper.ScheduledTaskRunMapper;
import com.xyzw.helper.model.entity.ScheduledTaskEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.UUID;

/**
 * 定时调度器：扫描 ENABLED 计划，按 UNIQUE(task_id, scheduled_for) 幂等生成 PENDING Run。
 * 以该计划最近一次 Run 的 scheduled_for（无则取计划创建时间）为锚点向后补齐，避免重复生成。
 */
@Service
public class TaskSchedulerService {

    private static final Logger log = LoggerFactory.getLogger(TaskSchedulerService.class);

    private final ScheduledTaskMapper taskMapper;
    private final ScheduledTaskRunMapper runMapper;
    private final TaskWorkerProperties properties;
    private final Clock clock;

    public TaskSchedulerService(ScheduledTaskMapper taskMapper, ScheduledTaskRunMapper runMapper,
                                TaskWorkerProperties properties, Clock clock) {
        this.taskMapper = taskMapper;
        this.runMapper = runMapper;
        this.properties = properties;
        this.clock = clock;
    }

    /** 生产 Worker 入口：当前时刻与 Cron 时区统一由调度器处理。 */
    @Transactional
    public int scheduleDueRuns() {
        return scheduleDueRuns(OffsetDateTime.now(clock));
    }

    /**
     * 可测试入口：now 是绝对时刻；Cron 按配置时区的挂钟时间推进，写库前统一转为同一绝对时刻。
     */
    @Transactional
    public int scheduleDueRuns(OffsetDateTime now) {
        ZoneId cronZone = properties.resolveCronZone();
        ZonedDateTime nowInZone = now.atZoneSameInstant(cronZone);
        int created = 0;
        int limit = Math.max(1, properties.getMaxCatchUpPerTask());
        for (ScheduledTaskEntity task : taskMapper.findEnabled()) {
            try {
                OffsetDateTime last = runMapper.findMaxScheduledFor(task.getId());
                OffsetDateTime createdAt = task.getCreatedAt() == null ? now : task.getCreatedAt();
                OffsetDateTime anchorInstant = last != null && last.isAfter(createdAt) ? last : createdAt;
                ZonedDateTime anchor = anchorInstant.atZoneSameInstant(cronZone);
                CronExpression cron = CronExpression.parse(task.getCron());
                ZonedDateTime next = cron.next(anchor);
                int generated = 0;
                while (next != null && !next.isAfter(nowInZone) && generated < limit) {
                    created += runMapper.insertRunIfAbsent(UUID.randomUUID(), task.getId(),
                            next.toOffsetDateTime());
                    generated++;
                    next = cron.next(next);
                }
            } catch (RuntimeException e) {
                log.warn("调度扫描失败 taskId={} cron={}", task.getId(), task.getCron());
            }
        }
        return created;
    }
}
