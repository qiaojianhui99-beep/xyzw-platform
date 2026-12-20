package com.xyzw.helper.service;

import com.xyzw.helper.config.RetentionProperties;
import com.xyzw.helper.mapper.AuditLogMapper;
import com.xyzw.helper.mapper.ScheduledTaskRunMapper;
import com.xyzw.helper.task.RedisLeaderLock;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RetentionCleanupServiceTest {

    @Test
    void deletesExpiredRunsAndAuditsInBatches() {
        ScheduledTaskRunMapper runMapper = mock(ScheduledTaskRunMapper.class);
        AuditLogMapper auditLogMapper = mock(AuditLogMapper.class);
        RetentionProperties properties = properties(true, false, 2);
        RetentionCleanupService service = new RetentionCleanupService(
                runMapper, auditLogMapper, properties, mock(RedisLeaderLock.class));
        OffsetDateTime now = OffsetDateTime.parse("2026-12-20T00:00:00Z");
        OffsetDateTime runCutoff = now.minusDays(30);
        OffsetDateTime auditCutoff = now.minusDays(180);
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        when(runMapper.findExpiredTerminalIds(runCutoff, 2))
                .thenReturn(List.of(a, b), List.of(c), List.of());
        when(runMapper.deleteExpiredRunIds(List.of(a, b), runCutoff)).thenReturn(2);
        when(runMapper.deleteExpiredRunIds(List.of(c), runCutoff)).thenReturn(1);
        when(auditLogMapper.findExpiredIds(auditCutoff, 2))
                .thenReturn(List.of(11L, 12L), List.of());
        when(auditLogMapper.deleteExpiredByIds(List.of(11L, 12L), auditCutoff)).thenReturn(2);

        RetentionCleanupService.CleanupSummary summary = service.cleanupOnce(now, false);

        assertEquals(3, summary.runsDeleted());
        assertEquals(2, summary.auditLogsDeleted());
        verify(runMapper).deleteExpiredRunIds(List.of(a, b), runCutoff);
        verify(runMapper).deleteExpiredRunIds(List.of(c), runCutoff);
        verify(auditLogMapper).deleteExpiredByIds(List.of(11L, 12L), auditCutoff);
    }

    @Test
    void dryRunCountsCandidatesWithoutDeleting() {
        ScheduledTaskRunMapper runMapper = mock(ScheduledTaskRunMapper.class);
        AuditLogMapper auditLogMapper = mock(AuditLogMapper.class);
        RetentionCleanupService service = new RetentionCleanupService(
                runMapper, auditLogMapper, properties(true, true, 1000), mock(RedisLeaderLock.class));
        OffsetDateTime now = OffsetDateTime.parse("2026-12-20T00:00:00Z");
        when(runMapper.countExpiredTerminalRuns(now.minusDays(30))).thenReturn(5L);
        when(auditLogMapper.countExpired(now.minusDays(180))).thenReturn(9L);

        RetentionCleanupService.CleanupSummary summary = service.cleanupOnce(now, true);

        assertTrue(summary.dryRun());
        assertEquals(5, summary.runCandidates());
        assertEquals(9, summary.auditCandidates());
        verify(runMapper, never()).deleteExpiredRunIds(any(), any());
        verify(auditLogMapper, never()).deleteExpiredByIds(any(), any());
    }

    @Test
    void stopsBatchLoopWhenDeleteAffectsZeroRows() {
        ScheduledTaskRunMapper runMapper = mock(ScheduledTaskRunMapper.class);
        AuditLogMapper auditLogMapper = mock(AuditLogMapper.class);
        RetentionCleanupService service = new RetentionCleanupService(
                runMapper, auditLogMapper, properties(true, false, 2), mock(RedisLeaderLock.class));
        OffsetDateTime now = OffsetDateTime.parse("2026-12-20T00:00:00Z");
        OffsetDateTime runCutoff = now.minusDays(30);
        OffsetDateTime auditCutoff = now.minusDays(180);
        List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID());
        when(runMapper.findExpiredTerminalIds(runCutoff, 2)).thenReturn(ids);
        when(runMapper.deleteExpiredRunIds(ids, runCutoff)).thenReturn(0);
        when(auditLogMapper.findExpiredIds(auditCutoff, 2)).thenReturn(List.of());

        RetentionCleanupService.CleanupSummary summary = service.cleanupOnce(now, false);

        assertEquals(0, summary.runsDeleted());
        verify(runMapper).deleteExpiredRunIds(ids, runCutoff);
    }

    @Test
    void scheduledRunRequiresEnabledAndLeaderLock() {
        ScheduledTaskRunMapper runMapper = mock(ScheduledTaskRunMapper.class);
        AuditLogMapper auditLogMapper = mock(AuditLogMapper.class);
        RedisLeaderLock leaderLock = mock(RedisLeaderLock.class);
        RetentionProperties disabled = properties(false, false, 1000);
        RetentionCleanupService disabledService = new RetentionCleanupService(
                runMapper, auditLogMapper, disabled, leaderLock);
        assertTrue(disabledService.runScheduled().isEmpty());
        verifyNoInteractions(leaderLock);

        RetentionProperties enabled = properties(true, false, 1000);
        RetentionCleanupService enabledService = new RetentionCleanupService(
                runMapper, auditLogMapper, enabled, leaderLock);
        RetentionCleanupService.CleanupSummary summary =
                new RetentionCleanupService.CleanupSummary(1, 2, 0, 0, false);
        when(leaderLock.runWithLock(eq("retention"), any(Duration.class), any()))
                .thenAnswer(invocation -> {
                    Supplier<RetentionCleanupService.CleanupSummary> supplier = invocation.getArgument(2);
                    return supplier.get();
                });
        when(runMapper.findExpiredTerminalIds(any(), anyInt())).thenReturn(List.of());
        when(auditLogMapper.findExpiredIds(any(), anyInt())).thenReturn(List.of());

        Optional<RetentionCleanupService.CleanupSummary> result = enabledService.runScheduled();

        assertTrue(result.isPresent());
    }

    private static RetentionProperties properties(boolean enabled, boolean dryRun, int batchSize) {
        RetentionProperties properties = new RetentionProperties();
        properties.setEnabled(enabled);
        properties.setDryRun(dryRun);
        properties.setBatchSize(batchSize);
        properties.setPauseMs(0);
        properties.setRunDays(30);
        properties.setAuditDays(180);
        return properties;
    }
}
