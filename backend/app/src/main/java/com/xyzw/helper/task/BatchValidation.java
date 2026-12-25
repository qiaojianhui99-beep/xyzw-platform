package com.xyzw.helper.task;

import java.util.Map;
import static com.xyzw.helper.task.GameActionExecutor.strictIntParam;

/** 先验证整组参数，避免前序动作已消耗资源后才发现后续参数错误。 */
final class BatchValidation {
    private BatchValidation() {}

    static void check(String action, Map<String, Object> p) {
        switch (action) {
            case "push_levels", "use_torch" -> {
                if (!Boolean.TRUE.equals(p.get("confirmed"))) throw new StepExecutionException("请确认执行参数");
                if (action.equals("push_levels")) {
                    strictIntParam(p, "maxLevels", 10, 1, 100);
                    strictIntParam(p, "maxRetries", 2, 0, 10);
                } else {
                    strictIntParam(p, "itemId", 1008, 1008, 1010);
                    strictIntParam(p, "quantity", 1, 1, 999);
                }
            }
            case "study_quiz" -> {
                if (p.containsKey("claimRewards") && !(p.get("claimRewards") instanceof Boolean)) {
                    throw new StepExecutionException("答题领奖选项不正确");
                }
            }
            case "weird_merge" -> strictIntParam(p, "maxMergeRounds", 20, 1, 20);
            case "arena_battle" -> {
                strictIntParam(p, "count", 3, 1, 3);
                strictIntParam(p, "formationId", 1, 1, 6);
            }
            case "open_box" -> {
                strictIntParam(p, "itemId", 2001, 2001, 2004);
                strictIntParam(p, "number", 10, 1, 1000);
            }
            case "batch_fish", "batch_recruit" -> strictIntParam(p, "count", 100, 1, 10000);
            default -> { }
        }
    }
}
