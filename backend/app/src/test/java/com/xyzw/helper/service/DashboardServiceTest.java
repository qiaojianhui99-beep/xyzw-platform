package com.xyzw.helper.service;

import com.xyzw.helper.mapper.DashboardMapper;
import com.xyzw.helper.model.dto.DashboardOverviewView;
import com.xyzw.helper.persistence.DashboardCountRow;
import com.xyzw.helper.persistence.DashboardDailyRunRow;
import com.xyzw.helper.persistence.DashboardRecentRunRow;
import com.xyzw.helper.task.TaskWorkerProperties;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DashboardServiceTest {

    @Test
    void aggregatesCountsTrendsRecentRunsAndUnknownAlerts() {
        DashboardMapper mapper = mock(DashboardMapper.class);
        TaskWorkerProperties properties = new TaskWorkerProperties();
        DashboardService service = new DashboardService(mapper, properties);
        UUID userId = UUID.randomUUID();

        when(mapper.countTokensByStatus(userId)).thenReturn(List.of(
                count("ACTIVE", 2), count("EXPIRED", 1), count("REVOKED", 1)));
        when(mapper.countSchedules(userId)).thenReturn(5L);
        when(mapper.countEnabledSchedules(userId)).thenReturn(2L);
        when(mapper.countRunsByStatusSince(eq(userId), any())).thenReturn(List.of(
                count("SUCCEEDED", 3), count("FAILED", 1), count("RUNNING", 1),
                count("CANCELED", 1), count("TIMEOUT", 1)));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        String yesterday = LocalDate.now(zone).minusDays(1).toString();
        DashboardDailyRunRow day = new DashboardDailyRunRow();
        day.setDay(yesterday);
        day.setTotal(4);
        day.setSucceeded(3);
        day.setFailed(1);
        when(mapper.countDailyRunsSince(eq(userId), any(), eq("Asia/Shanghai"))).thenReturn(List.of(day));

        DashboardRecentRunRow recent = new DashboardRecentRunRow();
        recent.setRunId(UUID.randomUUID());
        recent.setTaskId(UUID.randomUUID());
        recent.setTemplateName("日常");
        recent.setTemplateKind("daily_routine");
        recent.setStatus("FAILED");
        recent.setScheduledFor(OffsetDateTime.now());
        recent.setUnknownStepCount(1);
        when(mapper.findRecentRuns(userId, 8)).thenReturn(List.of(recent));
        when(mapper.countUnknownSteps(userId)).thenReturn(2L);
        when(mapper.countUnknownRuns(userId)).thenReturn(1L);

        DashboardOverviewView view = service.overview(userId);

        assertEquals(2, view.activeTokens());
        assertEquals(1, view.expiredTokens());
        assertEquals(1, view.revokedTokens());
        assertEquals(4, view.totalTokens());
        assertEquals(2, view.enabledSchedules());
        assertEquals(5, view.totalSchedules());
        assertEquals(7, view.last24Hours().total());
        assertEquals(3, view.last24Hours().succeeded());
        assertEquals(1, view.last24Hours().failed());
        assertEquals(1, view.last24Hours().pendingOrRunning());
        assertEquals(7, view.last7Days().size());
        assertTrue(view.last7Days().stream().anyMatch(d -> d.date().equals(yesterday)
                && d.total() == 4 && d.succeeded() == 3 && d.failed() == 1));
        assertEquals(1, view.recentRuns().size());
        assertEquals("日常", view.recentRuns().get(0).templateName());
        assertEquals(2, view.unknownSteps());
        assertEquals(1, view.unknownRuns());
    }

    private static DashboardCountRow count(String bucket, long total) {
        DashboardCountRow row = new DashboardCountRow();
        row.setBucket(bucket);
        row.setTotal(total);
        return row;
    }
}
