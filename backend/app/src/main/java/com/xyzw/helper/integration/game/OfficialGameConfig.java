package com.xyzw.helper.integration.game;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 从官方 config.json 校验并投影出的最小不可变配置。
 * 只保留日常/周常任务定义、积分奖励阈值和可选挂机间隔，绝不承载 role 进度或账号结果。
 */
public record OfficialGameConfig(
        List<TaskDefinition> tasks,
        List<RewardDefinition> dailyRewards,
        List<RewardDefinition> weeklyRewards,
        long hangUpClaimIntervalMs) {

    public OfficialGameConfig {
        tasks = List.copyOf(tasks);
        dailyRewards = List.copyOf(dailyRewards);
        weeklyRewards = List.copyOf(weeklyRewards);
    }

    public record TaskDefinition(int id, int completeCondition, int completeValue) {
    }

    public record RewardDefinition(int id, double limit) {
    }

    public static OfficialGameConfig fromMap(Object rawPayload) {
        if (!(rawPayload instanceof Map<?, ?> root)) {
            throw new InvalidOfficialConfigException("官方每日任务配置不是对象");
        }
        Map<?, ?> dailyTaskConf = requireObject(root, "DailyTaskConf");
        Map<?, ?> dayLimitConf = requireObject(root, "DayLimitConf");
        Map<?, ?> weekLimitConf = requireObject(root, "WeekLimitConf");

        List<TaskDefinition> tasks = new ArrayList<>();
        Set<Integer> taskIds = new HashSet<>();
        Set<Integer> conditions = new HashSet<>();
        for (Object value : dailyTaskConf.values()) {
            if (!(value instanceof Map<?, ?> item)) {
                throw new InvalidOfficialConfigException("DailyTaskConf 项不是对象");
            }
            int id = requirePositiveInt(item, "id");
            int condition = requirePositiveInt(item, "completeCondition");
            int completeValue = requirePositiveInt(item, "completeValue");
            if (!taskIds.add(id) || !conditions.add(condition)) {
                throw new InvalidOfficialConfigException("DailyTaskConf 存在重复 id 或 completeCondition");
            }
            tasks.add(new TaskDefinition(id, condition, completeValue));
        }
        if (tasks.isEmpty()) {
            throw new InvalidOfficialConfigException("DailyTaskConf 不能为空");
        }

        List<RewardDefinition> dailyRewards = parseRewards(dayLimitConf, "DayLimitConf");
        List<RewardDefinition> weeklyRewards = parseRewards(weekLimitConf, "WeekLimitConf");
        long hangUpClaimIntervalMs = parseHangUpInterval(root);
        return new OfficialGameConfig(tasks, dailyRewards, weeklyRewards, hangUpClaimIntervalMs);
    }

    public TaskDefinition task(int completeCondition) {
        for (TaskDefinition task : tasks) {
            if (task.completeCondition() == completeCondition) {
                return task;
            }
        }
        return null;
    }

    private static List<RewardDefinition> parseRewards(Map<?, ?> conf, String name) {
        if (conf.isEmpty()) {
            throw new InvalidOfficialConfigException(name + " 不能为空");
        }
        List<RewardDefinition> rewards = new ArrayList<>();
        Set<Integer> ids = new HashSet<>();
        for (Object value : conf.values()) {
            if (!(value instanceof Map<?, ?> item)) {
                throw new InvalidOfficialConfigException(name + " 项不是对象");
            }
            int id = requirePositiveInt(item, "id");
            if (!ids.add(id)) {
                throw new InvalidOfficialConfigException(name + " 存在重复 id");
            }
            Object limitValue = item.get("limit");
            if (!(limitValue instanceof Number number)) {
                throw new InvalidOfficialConfigException(name + " limit 不是数字");
            }
            double limit = number.doubleValue();
            if (!Double.isFinite(limit) || limit < 0) {
                throw new InvalidOfficialConfigException(name + " limit 必须为有限非负数");
            }
            rewards.add(new RewardDefinition(id, limit));
        }
        return rewards;
    }

    private static long parseHangUpInterval(Map<?, ?> root) {
        if (!root.containsKey("ConstantConf")) {
            return 0L;
        }
        Object constantObj = root.get("ConstantConf");
        if (!(constantObj instanceof Map<?, ?> constantConf)) {
            throw new InvalidOfficialConfigException("ConstantConf 缺失或不是对象");
        }
        if (!constantConf.containsKey("stayRewardTime")) {
            return 0L;
        }
        Object value = constantConf.get("stayRewardTime");
        if (!(value instanceof Number number)) {
            throw new InvalidOfficialConfigException("ConstantConf.stayRewardTime 不是数字");
        }
        double seconds = number.doubleValue();
        if (!Double.isFinite(seconds)) {
            throw new InvalidOfficialConfigException("ConstantConf.stayRewardTime 非法");
        }
        if (seconds <= 0) {
            return 0L;
        }
        double millis = seconds * 1000.0;
        if (!Double.isFinite(millis) || millis > Long.MAX_VALUE) {
            throw new InvalidOfficialConfigException("ConstantConf.stayRewardTime 超出范围");
        }
        return Math.max(1L, Math.round(millis));
    }

    private static Map<?, ?> requireObject(Map<?, ?> source, String key) {
        Object value = source.get(key);
        if (!(value instanceof Map<?, ?> map)) {
            throw new InvalidOfficialConfigException(key + " 缺失或不是对象");
        }
        return map;
    }

    private static int requirePositiveInt(Map<?, ?> source, String key) {
        Object value = source.get(key);
        if (!(value instanceof Number number)) {
            throw new InvalidOfficialConfigException(key + " 不是整数");
        }
        double d = number.doubleValue();
        if (!Double.isFinite(d) || d <= 0 || d > Integer.MAX_VALUE || d != Math.rint(d)) {
            throw new InvalidOfficialConfigException(key + " 必须为正整数");
        }
        return (int) d;
    }

    public static final class InvalidOfficialConfigException extends RuntimeException {
        public InvalidOfficialConfigException(String message) {
            super(message);
        }
    }
}
