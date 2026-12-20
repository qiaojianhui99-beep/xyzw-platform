package com.xyzw.helper.service;

import com.xyzw.helper.mapper.DashboardMapper;
import com.xyzw.helper.model.dto.DashboardOverviewView;
import com.xyzw.helper.persistence.DashboardCountRow;
import com.xyzw.helper.persistence.DashboardDailyRunRow;
import com.xyzw.helper.persistence.DashboardRecentRunRow;
import com.xyzw.helper.task.TaskWorkerProperties;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** P8-3.4 Dashboard 聚合服务：令牌状态、近 24h/7 天 Run、最近 Run 与 UNKNOWN/EXPIRED 提醒数据。 */
@Service
public class DashboardService {

    private final DashboardMapper dashboardMapper;
    private final TaskWorkerProperties workerProperties;

    public DashboardService(DashboardMapper dashboardMapper, TaskWorkerProperties workerProperties) {
        this.dashboardMapper = dashboardMapper;
        this.workerProperties = workerProperties;
    }

    public DashboardOverviewView overview(UUID userId) {
        ZoneId zone = workerProperties.resolveCronZone();
        OffsetDateTime now = OffsetDateTime.now();

        Map<String, Long> tokenCounts = new HashMap<>();
        for (DashboardCountRow row : dashboardMapper.countTokensByStatus(userId)) {
            tokenCounts.put(row.getBucket(), row.getTotal());
        }
        long activeTokens = tokenCounts.getOrDefault("ACTIVE", 0L);
        long expiredTokens = tokenCounts.getOrDefault("EXPIRED", 0L);
        long revokedTokens = tokenCounts.getOrDefault("REVOKED", 0L);

        long totalSchedules = dashboardMapper.countSchedules(userId);
        long enabledSchedules = dashboardMapper.countEnabledSchedules(userId);

        long total24h = 0;
        long succeeded24h = 0;
        long failed24h = 0;
        long timeout24h = 0;
        long canceled24h = 0;
        long pendingOrRunning24h = 0;
        for (DashboardCountRow row : dashboardMapper.countRunsByStatusSince(userId, now.minusHours(24))) {
            long total = row.getTotal();
            total24h += total;
            switch (row.getBucket()) {
                case "SUCCEEDED" -> succeeded24h += total;
                case "FAILED" -> failed24h += total;
                case "TIMEOUT" -> timeout24h += total;
                case "CANCELED" -> canceled24h += total;
                case "PENDING", "RUNNING" -> pendingOrRunning24h += total;
                default -> { }
            }
        }

        LocalDate today = LocalDate.now(zone);
        LocalDate startDay = today.minusDays(6);
        OffsetDateTime trendSince = startDay.atStartOfDay(zone).toOffsetDateTime();
        Map<String, DashboardDailyRunRow> daily = new HashMap<>();
        for (DashboardDailyRunRow row : dashboardMapper.countDailyRunsSince(userId, trendSince, zone.getId())) {
            daily.put(row.getDay(), row);
        }
        List<DashboardOverviewView.DailyRunTrend> trend = new ArrayList<>(7);
        for (int i = 0; i < 7; i++) {
            String date = startDay.plusDays(i).toString();
            DashboardDailyRunRow row = daily.get(date);
            trend.add(new DashboardOverviewView.DailyRunTrend(date,
                    row == null ? 0 : row.getTotal(),
                    row == null ? 0 : row.getSucceeded(),
                    row == null ? 0 : row.getFailed()));
        }

        List<DashboardOverviewView.RecentRunView> recentRuns = dashboardMapper.findRecentRuns(userId, 8)
                .stream().map(this::toRecent).toList();
        long unknownSteps = dashboardMapper.countUnknownSteps(userId);
        long unknownRuns = dashboardMapper.countUnknownRuns(userId);

        return new DashboardOverviewView(activeTokens, expiredTokens, revokedTokens,
                activeTokens + expiredTokens + revokedTokens, enabledSchedules, totalSchedules,
                new DashboardOverviewView.RunStats(total24h, succeeded24h, failed24h, timeout24h,
                        canceled24h, pendingOrRunning24h),
                trend, recentRuns, unknownSteps, unknownRuns);
    }

    private DashboardOverviewView.RecentRunView toRecent(DashboardRecentRunRow row) {
        return new DashboardOverviewView.RecentRunView(
                row.getRunId() == null ? null : row.getRunId().toString(),
                row.getTaskId() == null ? null : row.getTaskId().toString(),
                row.getTemplateName(), row.getTemplateKind(), row.getStatus(),
                row.getScheduledFor(), row.getStartedAt(), row.getFinishedAt(), row.getUnknownStepCount());
    }
}
