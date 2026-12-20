package com.xyzw.helper.metrics;

import com.xyzw.helper.integration.game.GameSessionManager;
import com.xyzw.helper.mapper.ScheduledTaskRunMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class XyzwMetricsTest {

    @Test
    void registersAllSixCoreMetricsWithBoundedTagsOnly() {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        XyzwMetrics metrics = new XyzwMetrics(registry);

        ScheduledTaskRunMapper runMapper = mock(ScheduledTaskRunMapper.class);
        when(runMapper.countPendingRuns()).thenReturn(3L);
        GameSessionManager sessionManager = mock(GameSessionManager.class);
        when(sessionManager.activeSessionCount()).thenReturn(2);
        MetricsConfig config = new MetricsConfig();
        Gauge pending = config.xyzwTaskQueuePendingGauge(registry, new PendingQueueGauge(runMapper));
        Gauge sessions = config.xyzwGameSessionsActiveGauge(registry, sessionManager);

        metrics.recordCommand("role_getroleinfo", "success", 12_000_000L);
        metrics.recordCommand("UNKNOWN_CMD", "weird-outcome", 1_000_000L);
        metrics.recordCommandError("role_getroleinfo", 200760);
        metrics.recordCommandError("role_getroleinfo", 999999);
        metrics.recordCommandError("role_getroleinfo", null);
        metrics.recordStepUnknown("daily_routine", 1);
        metrics.recordStepUnknown("custom-step", 1);
        metrics.recordRefreshReplay("detected");
        metrics.recordRefreshReplay("rejected");
        metrics.recordRefreshReplay("anything-else");

        String scrape = registry.scrape();
        assertTrue(scrape.contains("xyzw_task_queue_pending 3.0"), scrape);
        assertTrue(scrape.contains("xyzw_game_sessions_active 2.0"), scrape);
        assertTrue(scrape.contains("xyzw_game_command_duration_seconds_count{command=\"role_getroleinfo\",outcome=\"success\"}"), scrape);
        assertTrue(scrape.contains("xyzw_game_command_duration_seconds_count{command=\"other\",outcome=\"transport_error\"}"), scrape);
        assertTrue(scrape.contains("xyzw_game_command_errors_total{command=\"role_getroleinfo\",error_code=\"200760\"}"));
        assertTrue(scrape.contains("xyzw_game_command_errors_total{command=\"role_getroleinfo\",error_code=\"other\"}"));
        assertTrue(scrape.contains("xyzw_task_step_unknown_total{action=\"daily_routine\"}"));
        assertTrue(scrape.contains("xyzw_task_step_unknown_total{action=\"other\"}"));
        assertTrue(scrape.contains("xyzw_refresh_replay_total{result=\"detected\"}"));
        assertTrue(scrape.contains("xyzw_refresh_replay_total{result=\"rejected\"}"));

        for (String forbidden : new String[]{"tokenId=", "userId=", "accountName=", "authorization=", "credential="}) {
            assertFalse(scrape.contains(forbidden), "不应包含敏感标签: " + forbidden);
        }
        assertNotNull(pending);
        assertNotNull(sessions);
    }

    @Test
    void pendingGaugeCachesSuccessKeepsLastValueOnFailureAndUsesNaNWithoutSuccess() {
        AtomicLong now = new AtomicLong(0L);
        ScheduledTaskRunMapper runMapper = mock(ScheduledTaskRunMapper.class);
        when(runMapper.countPendingRuns()).thenReturn(7L);
        PendingQueueGauge gauge = new PendingQueueGauge(runMapper, now::get);

        assertEquals(7.0, gauge.get().doubleValue());
        when(runMapper.countPendingRuns()).thenThrow(new IllegalStateException("db down"));
        now.addAndGet(1_000_000_000L);
        assertEquals(7.0, gauge.get().doubleValue(), "5 秒窗口内应使用缓存");
        verify(runMapper, times(1)).countPendingRuns();

        now.addAndGet(6_000_000_000L);
        assertEquals(7.0, gauge.get().doubleValue(), "刷新失败时必须保留上次成功值");
        verify(runMapper, times(2)).countPendingRuns();

        PendingQueueGauge neverSucceeded = new PendingQueueGauge(runMapper, now::get);
        assertTrue(Double.isNaN(neverSucceeded.get().doubleValue()), "从未成功时必须为 NaN 而不是 0");
    }
}
