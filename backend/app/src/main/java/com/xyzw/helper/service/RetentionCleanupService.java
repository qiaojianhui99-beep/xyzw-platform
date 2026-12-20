package com.xyzw.helper.service;

import com.xyzw.helper.config.RetentionProperties;
import com.xyzw.helper.mapper.AuditLogMapper;
import com.xyzw.helper.mapper.ScheduledTaskRunMapper;
import com.xyzw.helper.task.RedisLeaderLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Phase 8 P8-3.3 保留治理：
 * - 只删除终态（SUCCEEDED/FAILED/TIMEOUT/CANCELED）且 finished_at 早于截止时间的 Run；
 * - Run 删除由外键级联清理 task_run_steps / task_logs；
 * - AuditLog 独立按 created_at 分批清理；
 * - 通过 Redis leader 锁确保多 Worker 只有一个执行者；
 * - 支持 dry-run 仅统计候选数量。
 */
@Service
public class RetentionCleanupService {

    private static final Logger log = LoggerFactory.getLogger(RetentionCleanupService.class);
    private static final Duration LEADER_TTL = Duration.ofMinutes(15);

    private final ScheduledTaskRunMapper runMapper;
    private final AuditLogMapper auditLogMapper;
    private final RetentionProperties properties;
    private final RedisLeaderLock leaderLock;

    public RetentionCleanupService(ScheduledTaskRunMapper runMapper,
                                   AuditLogMapper auditLogMapper,
                                   RetentionProperties properties,
                                   RedisLeaderLock leaderLock) {
        this.runMapper = runMapper;
        this.auditLogMapper = auditLogMapper;
        this.properties = properties;
        this.leaderLock = leaderLock;
    }

    /** 供 Worker 调度线程调用；未启用或被其他副本持锁时返回 empty。 */
    public Optional<CleanupSummary> runScheduled() {
        if (!properties.isEnabled()) {
            return Optional.empty();
        }
        CleanupSummary summary = leaderLock.runWithLock("retention",
                LEADER_TTL, () -> cleanupOnce(OffsetDateTime.now(), properties.isDryRun()));
        return Optional.ofNullable(summary);
    }

    /** 可独立测试/运维调用的单次清理；dryRun=true 只统计候选数量。 */
    public CleanupSummary cleanupOnce(OffsetDateTime now, boolean dryRun) {
        if (now == null) {
            throw new IllegalArgumentException("now 不能为空");
        }
        OffsetDateTime runCutoff = now.minusDays(properties.getRunDays());
        OffsetDateTime auditCutoff = now.minusDays(properties.getAuditDays());
        if (dryRun) {
            long runCandidates = runMapper.countExpiredTerminalRuns(runCutoff);
            long auditCandidates = auditLogMapper.countExpired(auditCutoff);
            log.info("保留清理 dry-run runCandidates={} auditCandidates={} runCutoff={} auditCutoff={}",
                    runCandidates, auditCandidates, runCutoff, auditCutoff);
            return new CleanupSummary(0, 0, runCandidates, auditCandidates, true);
        }

        long runsDeleted = deleteRunsInBatches(runCutoff);
        long auditsDeleted = deleteAuditsInBatches(auditCutoff);
        log.info("保留清理完成 runsDeleted={} auditLogsDeleted={} runCutoff={} auditCutoff={}",
                runsDeleted, auditsDeleted, runCutoff, auditCutoff);
        return new CleanupSummary(runsDeleted, auditsDeleted, 0, 0, false);
    }

    private long deleteRunsInBatches(OffsetDateTime cutoff) {
        long deleted = 0;
        while (true) {
            List<UUID> ids = runMapper.findExpiredTerminalIds(cutoff, properties.getBatchSize());
            if (ids == null || ids.isEmpty()) {
                return deleted;
            }
            int affected = runMapper.deleteExpiredRunIds(ids, cutoff);
            deleted += Math.max(0, affected);
            log.debug("保留清理删除 Run batch size={} affected={}", ids.size(), affected);
            if (affected <= 0 || ids.size() < properties.getBatchSize()) {
                return deleted;
            }
            pauseBetweenBatches();
        }
    }

    private long deleteAuditsInBatches(OffsetDateTime cutoff) {
        long deleted = 0;
        while (true) {
            List<Long> ids = auditLogMapper.findExpiredIds(cutoff, properties.getBatchSize());
            if (ids == null || ids.isEmpty()) {
                return deleted;
            }
            int affected = auditLogMapper.deleteExpiredByIds(ids, cutoff);
            deleted += Math.max(0, affected);
            log.debug("保留清理删除 AuditLog batch size={} affected={}", ids.size(), affected);
            if (affected <= 0 || ids.size() < properties.getBatchSize()) {
                return deleted;
            }
            pauseBetweenBatches();
        }
    }

    private void pauseBetweenBatches() {
        long pause = properties.getPauseMs();
        if (pause <= 0) {
            return;
        }
        try {
            Thread.sleep(pause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("保留清理在批次间隔被中断");
        }
    }

    public record CleanupSummary(long runsDeleted, long auditLogsDeleted,
                                 long runCandidates, long auditCandidates, boolean dryRun) {
    }
}
