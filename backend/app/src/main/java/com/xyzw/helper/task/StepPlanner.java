package com.xyzw.helper.task;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 将任务模板 config JSON 解析为步骤计划。
 * 约定：
 * - config.steps 为非空数组时逐一映射；支持 mock / sleep / protocol / game / game_action；
 * - 缺失 steps 时：
 *   - 若 kind 命中内置真实游戏预设（daily_routine / 9 类批量动作 / hang_up_claim / game_sign_in / role_sync /
 *     open_box / black_market / claim_mail / club_sign_in / bottle_claim / collection_free），
 *     自动规划为对应的 game_action 步骤并透传 config 作为参数；
 *   - 否则保持向后兼容，生成单个 mock 步骤（不触发真实游戏外连）。
 */
public final class StepPlanner {

    public static final int MAX_STEPS = 50;
    public static final int MAX_REPEAT = 20;

    public static final Set<String> PRESET_GAME_ACTIONS = gameActions();

    private static Set<String> gameActions() {
        var kinds = new LinkedHashSet<>(Set.of(
            "study_quiz", "bottle_reset", "bottle_collect", "camp_claim", "arena_battle",
            "weird_merge", "weird_free", "push_levels", "use_torch", "legion_overview",
            "daily_routine",
            "hang_up_claim",
            "game_sign_in",
            "role_sync",
            "open_box",
            "black_market",
            "claim_mail",
            "club_sign_in",
            "bottle_claim",
            "collection_free",
            "climb_tower",
            "climb_weird_tower",
            "batch_fish",
            "batch_recruit",
            "black_market_sync",
            "redeem_codes",
            "boss_tower",
            "camp_challenge",
            "legacy_claim"
        ));
        kinds.addAll(ActivityActions.KINDS);
        kinds.addAll(ResourceActions.KINDS);
        return Set.copyOf(kinds);
    }

    private static final Set<String> RETIRED_ACTIONS = Set.of(
            "football_preview", "apex_preview", "war_cheer_preview",
            "batchfootballbet", "batchapexguess", "openwarguessmodal");

    public static boolean retiredAction(String action) {
        return action != null && RETIRED_ACTIONS.contains(action.strip().toLowerCase(Locale.ROOT));
    }

    public static boolean manualOnly(String action) {
        return "legion_overview".equals(action) || "push_levels".equals(action) || "use_torch".equals(action)
                || ActivityActions.MANUAL_ONLY.contains(action) || ResourceActions.MANUAL_ONLY.contains(action);
    }

    public static void validateAction(String action, Map<String, Object> params, boolean manual) {
        if (!PRESET_GAME_ACTIONS.contains(action)) throw new StepExecutionException("未知任务类型");
        if (manualOnly(action) && !manual) throw new StepExecutionException("此功能仅允许单次手动执行");
        if (ResourceActions.KINDS.contains(action)) ResourceActions.validate(action, params);
        if (ActivityActions.KINDS.contains(action)) ActivityActions.validate(action, params);
        BatchValidation.check(action, params);
    }

    private StepPlanner() {
    }

    public static List<StepDefinition> plan(String kind, String configJson, ObjectMapper objectMapper) {
        if (retiredAction(kind)) throw new IllegalArgumentException("任务功能已下线");
        JsonNode root = null;
        if (configJson != null && !configJson.isBlank()) {
            try {
                root = objectMapper.readTree(configJson);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("任务模板 config 不是合法 JSON");
            }
        }
        List<StepDefinition> steps = new ArrayList<>();
        if (root != null && root.isObject() && root.get("steps") != null && root.get("steps").isArray()
                && !root.get("steps").isEmpty()) {
            JsonNode stepsNode = root.get("steps");
            if (stepsNode.size() > MAX_STEPS) {
                throw new IllegalArgumentException("任务步骤数超过上限 " + MAX_STEPS);
            }
            int index = 1;
            for (JsonNode stepNode : stepsNode) {
                String name = text(stepNode, "name", "step-" + index);
                String explicitType = text(stepNode, "type", null);
                String action = text(stepNode, "action", null);
                String type = explicitType != null ? explicitType : (action != null ? "game_action" : "mock");
                if (retiredAction(action) || ("game_action".equalsIgnoreCase(type) && retiredAction(name))) {
                    throw new IllegalArgumentException("步骤包含已下线功能");
                }
                long sleepMs = longValue(stepNode, "sleepMs", longValue(stepNode, "durationMs", 0L));
                if (sleepMs < 0) {
                    throw new IllegalArgumentException("步骤 sleepMs 不能为负数");
                }
                boolean fail = bool(stepNode, "fail", false);
                boolean unknown = bool(stepNode, "unknown", false);
                String cmd = text(stepNode, "cmd", null);
                int repeat = (int) longValue(stepNode, "repeat", 1L);
                if (repeat < 1 || repeat > MAX_REPEAT) {
                    throw new IllegalArgumentException("步骤 repeat 须在 1~" + MAX_REPEAT + " 之间");
                }
                long timeoutMs = longValue(stepNode, "timeoutMs", 0L);
                if (timeoutMs < 0) {
                    throw new IllegalArgumentException("步骤 timeoutMs 不能为负数");
                }
                Set<Integer> allowCodes = intSet(stepNode, "allowCodes");
                Map<String, Object> params = toMap(stepNode.get("params"));
                steps.add(new StepDefinition(name, type, sleepMs, fail, unknown, cmd, params,
                        action, allowCodes, repeat, timeoutMs));
                index++;
            }
        } else {
            String normalizedKind = kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT);
            if (PRESET_GAME_ACTIONS.contains(normalizedKind)) {
                Map<String, Object> params = root != null && root.isObject() ? toMap(root) : Map.of();
                steps.add(new StepDefinition(normalizedKind, "game_action", 0, false, false,
                        null, params, normalizedKind, Set.of(), 1, 0L));
            } else {
                String name = kind == null || kind.isBlank() ? "run" : kind;
                steps.add(new StepDefinition(name, "mock", 0, false, false, null, Map.of()));
            }
        }
        return steps;
    }

    private static Map<String, Object> toMap(JsonNode node) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (node != null && node.isObject()) {
            Object converted = toJava(node);
            if (converted instanceof Map<?, ?> raw) {
                for (Map.Entry<?, ?> entry : raw.entrySet()) {
                    map.put(String.valueOf(entry.getKey()), entry.getValue());
                }
            }
        }
        return map;
    }

    private static Set<Integer> intSet(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            return Set.of();
        }
        JsonNode arr = node.get(field);
        if (arr == null || !arr.isArray() || arr.isEmpty()) {
            return Set.of();
        }
        Set<Integer> result = new LinkedHashSet<>();
        for (JsonNode child : arr) {
            if (child != null && child.isIntegralNumber()) {
                result.add(child.asInt());
            }
        }
        return result;
    }

    private static String text(JsonNode node, String field, String fallback) {
        if (node == null || !node.isObject()) {
            return fallback;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.isString()) {
            return fallback;
        }
        String s = value.asString();
        return s.isBlank() ? fallback : s;
    }

    private static long longValue(JsonNode node, String field, long fallback) {
        if (node == null || !node.isObject()) {
            return fallback;
        }
        JsonNode value = node.get(field);
        if (value == null || !value.isNumber()) {
            return fallback;
        }
        return value.asLong();
    }

    private static boolean bool(JsonNode node, String field, boolean fallback) {
        if (node == null || !node.isObject()) {
            return fallback;
        }
        JsonNode value = node.get(field);
        if (value == null || !value.isBoolean()) {
            return fallback;
        }
        return value.asBoolean();
    }

    static Object toJava(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isIntegralNumber()) {
            long v = node.asLong();
            return v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE ? (int) v : v;
        }
        if (node.isFloatingPointNumber()) {
            return node.asDouble();
        }
        if (node.isString()) {
            return node.asString();
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>(node.size());
            for (JsonNode child : node) {
                list.add(toJava(child));
            }
            return list;
        }
        if (node.isObject()) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                map.put(entry.getKey(), toJava(entry.getValue()));
            }
            return map;
        }
        return null;
    }
}
