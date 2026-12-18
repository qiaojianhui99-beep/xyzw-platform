package com.xyzw.helper.task;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** 日常闭环中的纯函数：服务端 UTC+8 时间窗、竞技场目标与每日 BOSS 映射。 */
public final class DailyBossAndArenaSupport {

    public static final ZoneOffset SERVER_ZONE = ZoneOffset.ofHours(8);
    public static final int MAX_LEGION_BOSS_TIMES = 4;
    public static final int DAILY_BOSS_KEY_LIMIT = 3;

    private static final int[] DAY_BOSS_MAP = {9904, 9905, 9901, 9902, 9903, 9904, 9905};
    private static final List<String> ARENA_TARGET_LISTS =
            List.of("rankList", "roleList", "targets", "targetList", "list");
    private static final List<String> ARENA_TARGET_ID_FIELDS = List.of("roleId", "id", "targetId");
    private static final Pattern POSITIVE_DIGITS = Pattern.compile("^\\d+$");

    private DailyBossAndArenaSupport() {
    }

    /** 竞技场每日 [06:00, 22:00)，只使用游戏响应中的服务器时间。 */
    public static boolean isArenaOpen(long serverTimeMs) {
        if (serverTimeMs <= 0) {
            return false;
        }
        int hour = OffsetDateTime.ofInstant(
                Instant.ofEpochMilli(serverTimeMs),
                SERVER_ZONE
        ).getHour();
        return hour >= 6 && hour < 22;
    }

    /** 从 rankList/roleList/targets/targetList/list 或数组首项提取 targetId。 */
    public static Long pickArenaTargetId(Object payload) {
        if (payload instanceof List<?> list) {
            return list.isEmpty() ? null : extractCandidate(list.get(0));
        }
        if (!(payload instanceof Map<?, ?> map)) {
            return null;
        }
        for (String field : ARENA_TARGET_LISTS) {
            Object listObj = map.get(field);
            if (listObj instanceof List<?> list && !list.isEmpty()) {
                Long id = extractCandidate(list.get(0));
                if (id != null) {
                    return id;
                }
            }
        }
        return extractCandidate(map);
    }

    /** 以 dailyTime 的 UTC+8 日历星期映射每日 BOSS ID（周日～周六）。 */
    public static int todayBossId(long dailyTime) {
        if (dailyTime <= 0) {
            throw new DailyRoutineState.InvalidServerStateException("服务器 dailyTime 缺失，无法计算每日 BOSS");
        }
        long epochSeconds;
        long epochMillis;
        try {
            epochSeconds = Math.addExact(dailyTime, 8L * 3600L);
            epochMillis = Math.multiplyExact(epochSeconds, 1000L);
        } catch (ArithmeticException e) {
            throw new DailyRoutineState.InvalidServerStateException("服务器 dailyTime 超出范围，无法计算每日 BOSS");
        }
        int dayIndex = Instant.ofEpochMilli(epochMillis)
                .atOffset(ZoneOffset.UTC)
                .getDayOfWeek()
                .getValue() % 7;
        return DAY_BOSS_MAP[dayIndex];
    }

    /** 用 statisticsTime 与 dailyTime 的边界计算军团 BOSS 今日剩余目标次数。 */
    public static int legionBossRemaining(Map<String, Object> role, int bossTimes) {
        int target = Math.max(0, Math.min(MAX_LEGION_BOSS_TIMES, bossTimes));
        if (target == 0) {
            return 0;
        }
        long dailyTime = DailyRoutineState.dailyTime(role);
        Map<?, ?> statistics = optionalMap(role == null ? null : role.get("statistics"), "服务器 statistics 格式错误");
        Map<?, ?> statisticsTime = optionalMap(role == null ? null : role.get("statisticsTime"),
                "服务器 statisticsTime 格式错误");
        long todayCount = 0L;
        if (statisticsTime.containsKey("legion:boss")) {
            Object stampObj = statisticsTime.get("legion:boss");
            long stamp = exactLong(stampObj, "服务器 legion:boss 统计时间无效");
            if (stamp >= dailyTime && statistics.containsKey("legion:boss")) {
                Object countObj = statistics.get("legion:boss");
                todayCount = exactLong(countObj, "服务器 legion:boss 次数无效");
                if (todayCount < 0) {
                    throw new DailyRoutineState.InvalidServerStateException("服务器 legion:boss 次数无效");
                }
            }
        }
        return todayCount >= target ? 0 : (int) (target - todayCount);
    }

    private static Long extractCandidate(Object candidate) {
        if (!(candidate instanceof Map<?, ?> map)) {
            return null;
        }
        for (String field : ARENA_TARGET_ID_FIELDS) {
            Object value = map.get(field);
            Long id = positiveLong(value);
            if (id != null) {
                return id;
            }
        }
        return null;
    }

    private static Long positiveLong(Object value) {
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            long number = ((Number) value).longValue();
            return number > 0 ? number : null;
        }
        if (value instanceof Number number) {
            double d = number.doubleValue();
            if (Double.isFinite(d) && d > 0 && d <= Long.MAX_VALUE && d == Math.rint(d)) {
                return (long) d;
            }
            return null;
        }
        if (value instanceof CharSequence text) {
            String normalized = text.toString().trim();
            if (!POSITIVE_DIGITS.matcher(normalized).matches()) {
                return null;
            }
            try {
                long parsed = Long.parseLong(normalized);
                return parsed > 0 ? parsed : null;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Map<?, ?> optionalMap(Object value, String message) {
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new DailyRoutineState.InvalidServerStateException(message);
        }
        return map;
    }

    private static long exactLong(Object value, String message) {
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            return ((Number) value).longValue();
        }
        if (value instanceof Number number) {
            double d = number.doubleValue();
            if (Double.isFinite(d) && d == Math.rint(d)
                    && d >= Long.MIN_VALUE && d <= Long.MAX_VALUE) {
                return (long) d;
            }
        }
        throw new DailyRoutineState.InvalidServerStateException(message);
    }
}
