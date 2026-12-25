package com.xyzw.helper.task;

import java.util.Map;

final class LevelActions {
    private LevelActions() {}

    static void push(BatchOps ops, int maxLevels, int maxRetries) {
        ops.send("fight_startlevel", Map.of());
        int cleared = 0;
        int retries = 0;
        ops.metric("clearedLevels", 0);
        ops.metric("maxLevels", maxLevels);
        ops.metric("consecutiveFailures", 0);
        ops.metric("maxRetries", maxRetries);
        while (cleared < maxLevels) {
            var state = ops.send("fight_calcleveltime", Map.of());
            if (!(state.get("battleTime") instanceof Number duration)
                    || !Double.isFinite(duration.doubleValue()) || duration.doubleValue() <= 0
                    || duration.doubleValue() > 600) {
                throw new StepExecutionException("战斗时间无效，停止推关");
            }
            long waitSec = (long) Math.ceil(duration.doubleValue());
            ops.metric("battleTimeSec", waitSec);
            Object level = state.getOrDefault("currLevel", state.get("levelId"));
            if (level instanceof Number n && n.longValue() > 0) {
                ops.metric("currLevel", n.longValue());
            }
            String label = level instanceof Number n ? "关卡 " + n.longValue() : "本关";
            ops.log("INFO", label + "，预计 " + duration + " 秒");
            ops.sleep((long) Math.ceil(duration.doubleValue() * 1000));
            var result = ops.send("fight_level", Map.of());
            Object won = result.getOrDefault("success", result.get("isWin"));
            if (Boolean.TRUE.equals(won) || won instanceof Number n && n.doubleValue() == 1) {
                retries = 0;
                cleared++;
                ops.metric("clearedLevels", cleared);
                ops.metric("consecutiveFailures", 0);
                ops.log("INFO", label + " 胜利，已完成 " + cleared + "/" + maxLevels);
            } else if (Boolean.FALSE.equals(won) || won instanceof Number n && n.doubleValue() == 0) {
                if (retries >= maxRetries) {
                    ops.metric("consecutiveFailures", retries + 1L);
                    throw new StepExecutionException(label + " 已达重试上限");
                }
                retries++;
                ops.metric("consecutiveFailures", retries);
                ops.log("WARN", label + " 挑战失败，重试 " + retries + "/" + maxRetries);
            } else {
                throw new StepUnknownResultException("战斗结果不明，已停止推关");
            }
        }
    }

    static void torch(BatchOps ops, int item, int quantity) {
        if (BatchActionSupport.itemQuantity(ops.role(), item) < quantity) {
            ops.metric("torchItemId", item);
            ops.metric("torchQuantity", 0);
            ops.skip("火把库存不足，本次未消耗");
            return;
        }
        ops.send("item_consume", Map.of("itemId", item, "quantity", quantity));
        ops.metric("torchItemId", item);
        ops.metric("torchQuantity", quantity);
        ops.log("INFO", "已使用火把 " + quantity + " 个");
    }
}
