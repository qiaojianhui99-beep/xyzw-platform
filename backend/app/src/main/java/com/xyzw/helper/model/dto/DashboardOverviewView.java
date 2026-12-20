package com.xyzw.helper.model.dto;

import java.time.OffsetDateTime;
import java.util.List;

/** P8-3.4 Dashboard 聚合视图：只返回当前用户的脱敏统计，不含凭据或账号名。 */
public record DashboardOverviewView(
        long activeTokens,
        long expiredTokens,
        long revokedTokens,
        long totalTokens,
        long enabledSchedules,
        long totalSchedules,
        RunStats last24Hours,
        List<DailyRunTrend> last7Days,
        List<RecentRunView> recentRuns,
        long unknownSteps,
        long unknownRuns) {

    public record RunStats(long total, long succeeded, long failed, long timeout, long canceled,
                           long pendingOrRunning) {
    }

    public record DailyRunTrend(String date, long total, long succeeded, long failed) {
    }

    public record RecentRunView(String id, String taskId, String templateName, String templateKind,
                                String status, OffsetDateTime scheduledFor, OffsetDateTime startedAt,
                                OffsetDateTime finishedAt, long unknownStepCount) {
    }
}
