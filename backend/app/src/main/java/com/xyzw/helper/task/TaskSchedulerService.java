package com.xyzw.helper.task;

import com.xyzw.helper.mapper.ScheduledTaskMapper;
import com.xyzw.helper.mapper.ScheduledTaskRunMapper;
import com.xyzw.helper.model.entity.ScheduledTaskEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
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

    public TaskSchedulerService(ScheduledTaskMapper taskMapper, ScheduledTaskRunMapper runMapper,
                                TaskWorkerProperties properties) {
        this.taskMapper = taskMapper;
        this.runMapper = runMapper;
        this.properties = properties;
    }

    @Transactional
    public int scheduleDueRuns(OffsetDateTime now) {
        int created = 0;
        int limit = Math.max(1, properties.getMaxCatchUpPerTask());
        for (ScheduledTaskEntity task : taskMapper.findEnabled()) {
            try {
                OffsetDateTime last = runMapper.findMaxScheduledFor(task.getId());
                OffsetDateTime createdAt = task.getCreatedAt() == null ? now : task.getCreatedAt();
                OffsetDateTime anchor = last != null && last.isAfter(createdAt) ? last : createdAt;
                CronExpression cron = CronExpression.parse(task.getCron());
                OffsetDateTime next = cron.next(anchor);
                int generated = 0;
                while (next != null && !next.isAfter(now) && generated < limit) {
                    created += runMapper.insertRunIfAbsent(UUID.randomUUID(), task.getId(), next);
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
