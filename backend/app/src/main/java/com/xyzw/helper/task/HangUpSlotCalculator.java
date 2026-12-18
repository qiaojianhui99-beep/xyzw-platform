package com.xyzw.helper.task;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 挂机助力槽位计算器（逐逻辑对齐旧版 src/utils/dailyTaskState.js 的 getHangUpState）。
 * 严格依赖服务端 role.hangUp 与 serverTime 判断空槽位，不依赖本地缓存或本机时钟。
 */
public final class HangUpSlotCalculator {

    public static final int MAX_HELP_SLOTS = 4;

    private HangUpSlotCalculator() {
    }

    public record HangUpState(int active, int remaining) {
    }

    public static final class HangUpStateUnavailableException extends RuntimeException {
        public HangUpStateUnavailableException(String message) {
            super(message);
        }
    }

    public static HangUpState calculate(Map<String, Object> role, long serverTimeMs) {
        if (role == null || serverTimeMs <= 0) {
            throw new HangUpStateUnavailableException("服务器挂机槽位或时间不完整，不能判断加钟状态");
        }
        Object hangUpObj = role.get("hangUp");
        if (!(hangUpObj instanceof Map<?, ?> hangUp)) {
            throw new HangUpStateUnavailableException("服务器挂机数据缺失，不能判断加钟状态");
        }
        Object checkTimeObj = hangUp.get("checkTime");
        Object helpFriendObj = hangUp.get("helpFriend");
        if (!(checkTimeObj instanceof Number checkTimeNum) || !(helpFriendObj instanceof List<?> helpers)) {
            throw new HangUpStateUnavailableException("服务器挂机槽位或时间不完整，不能判断加钟状态");
        }
        double checkTime = checkTimeNum.doubleValue();
        if (!Double.isFinite(checkTime) || checkTime < 0 || helpers.size() > MAX_HELP_SLOTS) {
            throw new HangUpStateUnavailableException("服务器挂机槽位数据异常，不能判断加钟状态");
        }

        Set<Integer> seenSlots = new HashSet<>();
        long[] helpTimes = new long[helpers.size()];
        for (int i = 0; i < helpers.size(); i++) {
            Object item = helpers.get(i);
            if (!(item instanceof Map<?, ?> helper)) {
                throw new HangUpStateUnavailableException("服务器挂机助力项格式无效");
            }
            Long helpTime = exactIntegral(helper.get("helpTime"));
            Long slot = exactIntegral(helper.get("slot"));
            if (helpTime == null || helpTime <= 0 || slot == null || slot < 0 || slot >= MAX_HELP_SLOTS) {
                throw new HangUpStateUnavailableException("服务器挂机槽位字段无效");
            }
            if (!seenSlots.add(slot.intValue())) {
                throw new HangUpStateUnavailableException("服务器挂机槽位编号重复");
            }
            helpTimes[i] = helpTime;
        }

        double elapsed = Math.max(serverTimeMs / 1000.0 - checkTime, 0.0);
        int active = 0;
        for (long helpTime : helpTimes) {
            if (elapsed >= helpTime) {
                elapsed -= helpTime;
            } else {
                active++;
            }
        }
        return new HangUpState(active, MAX_HELP_SLOTS - active);
    }

    private static Long exactIntegral(Object value) {
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            return ((Number) value).longValue();
        }
        if (value instanceof Double d && Double.isFinite(d) && d == Math.rint(d)) {
            return (long) d.doubleValue();
        }
        return null;
    }
}
