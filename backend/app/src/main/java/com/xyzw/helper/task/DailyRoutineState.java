package com.xyzw.helper.task;

import com.xyzw.helper.integration.game.OfficialGameConfig;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 从每轮新拉取的 role_getroleinfo 解码日常任务与奖励状态，不保留任何账号进度缓存。 */
public final class DailyRoutineState {

    private static final Object MISSING = new Object();

    private DailyRoutineState() {
    }

    public enum Status {
        PENDING,
        CLAIMABLE,
        CLAIMED
    }

    public record TaskProgress(
            OfficialGameConfig.TaskDefinition definition,
            int progress,
            int remaining,
            Status status) {
    }

    public record Snapshot(
            long dailyTime,
            Map<Integer, TaskProgress> byCondition,
            Map<String, Object> dailyTask) {

        public TaskProgress task(int completeCondition) {
            return byCondition.get(completeCondition);
        }

        public int pendingRemaining(int completeCondition) {
            TaskProgress progress = task(completeCondition);
            return progress != null && progress.status() == Status.PENDING ? progress.remaining() : 0;
        }
    }

    public static Snapshot decode(Map<String, Object> role, OfficialGameConfig config) {
        if (role == null || config == null) {
            throw new InvalidServerStateException("服务器任务列表不完整，不能判断完成状态");
        }
        Map<String, Object> dailyTask = requireMap(role.get("dailyTask"), "服务器任务列表不完整，不能判断完成状态");
        long dailyTime = positiveLong(dailyTask, "dailyTime",
                "服务器任务列表缺少有效 dailyTime");
        Map<String, Object> complete = requireMap(dailyTask.get("complete"), "服务器任务完成状态缺失或格式错误");

        Map<Integer, TaskProgress> byCondition = new LinkedHashMap<>();
        for (OfficialGameConfig.TaskDefinition definition : config.tasks()) {
            Object raw = lookup(complete, definition.completeCondition());
            long progressValue = raw == MISSING ? 0L : exactLong(raw,
                    "服务器任务进度无效，停止执行");
            if (progressValue < -1) {
                throw new InvalidServerStateException("服务器任务进度无效，停止执行");
            }
            Status status;
            int progress;
            int remaining;
            if (progressValue == -1) {
                status = Status.CLAIMED;
                progress = definition.completeValue();
                remaining = 0;
            } else if (progressValue >= definition.completeValue()) {
                status = Status.CLAIMABLE;
                progress = Math.toIntExact(Math.min(progressValue, Integer.MAX_VALUE));
                remaining = 0;
            } else {
                status = Status.PENDING;
                progress = (int) progressValue;
                remaining = definition.completeValue() - progress;
            }
            byCondition.put(definition.completeCondition(),
                    new TaskProgress(definition, progress, remaining, status));
        }
        return new Snapshot(dailyTime, Collections.unmodifiableMap(byCondition),
                Collections.unmodifiableMap(new LinkedHashMap<>(dailyTask)));
    }

    public static long dailyTime(Map<String, Object> role) {
        Map<String, Object> dailyTask = requireMap(role == null ? null : role.get("dailyTask"),
                "服务器任务列表不完整，不能判断完成状态");
        return positiveLong(dailyTask, "dailyTime",
                "服务器任务列表缺少有效 dailyTime");
    }

    /** 返回当前积分已达到阈值且尚未领取的官方奖励 ID。 */
    public static List<Integer> claimableRewardIds(Map<String, Object> role,
                                                   List<OfficialGameConfig.RewardDefinition> definitions,
                                                   boolean weekly) {
        if (role == null || definitions == null) {
            throw new InvalidServerStateException("服务器积分奖励状态不完整");
        }
        Map<String, Object> dailyTask = requireMap(role.get("dailyTask"), "服务器积分奖励状态不完整");
        Object pointsObj = dailyTask.get(weekly ? "weekPoint" : "dailyPoint");
        if (!(pointsObj instanceof Number pointsNumber)) {
            throw new InvalidServerStateException("服务器积分奖励状态不完整");
        }
        double points = pointsNumber.doubleValue();
        if (!Double.isFinite(points) || points < 0) {
            throw new InvalidServerStateException("服务器积分奖励状态不完整");
        }
        Map<String, Object> claimed = requireMap(dailyTask.get(weekly ? "weekReward" : "dailyReward"),
                "服务器积分奖励状态不完整");
        Map<String, Boolean> claimedByReward = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : claimed.entrySet()) {
            if (!(entry.getValue() instanceof Boolean value)) {
                throw new InvalidServerStateException("服务器积分奖励领取状态不是布尔值");
            }
            claimedByReward.put(entry.getKey(), value);
        }
        List<Integer> claimable = new ArrayList<>();
        for (OfficialGameConfig.RewardDefinition definition : definitions) {
            if (points >= definition.limit()
                    && !Boolean.TRUE.equals(claimedByReward.get(String.valueOf(definition.id())))) {
                claimable.add(definition.id());
            }
        }
        return List.copyOf(claimable);
    }

    /** 竞技场门票数；缺失按 0 跳过，出现非整数/负值则判定服务端状态异常。 */
    public static int arenaTicketCount(Map<String, Object> role) {
        if (role == null) {
            return 0;
        }
        Object itemsObj = role.get("items");
        if (itemsObj == null) {
            return 0;
        }
        if (!(itemsObj instanceof Map<?, ?> items)) {
            throw new InvalidServerStateException("服务器道具列表格式错误");
        }
        Object ticketObj = lookup(items, 1007);
        if (ticketObj == MISSING) {
            return 0;
        }
        if (!(ticketObj instanceof Map<?, ?> ticket)) {
            throw new InvalidServerStateException("服务器竞技场门票格式错误");
        }
        Object quantityObj = ticket.containsKey("quantity") ? ticket.get("quantity") : MISSING;
        if (quantityObj == MISSING) {
            return 0;
        }
        long quantity = exactLong(quantityObj, "服务器竞技场门票数量无效");
        if (quantity < 0) {
            throw new InvalidServerStateException("服务器竞技场门票数量无效");
        }
        return quantity > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) quantity;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> requireMap(Object value, String message) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new InvalidServerStateException(message);
        }
        Map<String, Object> copied = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            copied.put(entry.getKey() == null ? null : String.valueOf(entry.getKey()), entry.getValue());
        }
        return copied;
    }

    private static long positiveLong(Object parent, String key, String message) {
        if (!(parent instanceof Map<?, ?> map)) {
            throw new InvalidServerStateException(message);
        }
        Object value = map.get(key);
        long parsed = exactLong(value, message);
        if (parsed <= 0) {
            throw new InvalidServerStateException(message);
        }
        return parsed;
    }

    private static Object lookup(Map<?, ?> map, int key) {
        String stringKey = String.valueOf(key);
        if (map.containsKey(stringKey)) {
            return map.get(stringKey);
        }
        if (map.containsKey(key)) {
            return map.get(key);
        }
        return MISSING;
    }

    private static long exactLong(Object value, String message) {
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            return ((Number) value).longValue();
        }
        if (value instanceof Number number) {
            double d = number.doubleValue();
            if (!Double.isFinite(d) || d != Math.rint(d)
                    || d < Long.MIN_VALUE || d > Long.MAX_VALUE) {
                throw new InvalidServerStateException(message);
            }
            return (long) d;
        }
        throw new InvalidServerStateException(message);
    }

    public static final class InvalidServerStateException extends StepExecutionException {
        public InvalidServerStateException(String message) {
            super(message);
        }
    }
}
