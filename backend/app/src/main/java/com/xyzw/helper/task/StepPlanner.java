package com.xyzw.helper.task;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 将任务模板 config JSON 解析为步骤计划。
 * 约定：
 * - config.steps 为非空数组时逐一映射；每项可含 name / type / sleepMs / fail / unknown / cmd / params；
 * - 缺失 steps 或为空时生成单个 mock 步骤（步骤名取模板 kind）。
 */
public final class StepPlanner {

    public static final int MAX_STEPS = 50;

    private StepPlanner() {
    }

    public static List<StepDefinition> plan(String kind, String configJson, ObjectMapper objectMapper) {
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
                String type = text(stepNode, "type", text(stepNode, "action", "mock"));
                long sleepMs = longValue(stepNode, "sleepMs", longValue(stepNode, "durationMs", 0L));
                if (sleepMs < 0) {
                    throw new IllegalArgumentException("步骤 sleepMs 不能为负数");
                }
                boolean fail = bool(stepNode, "fail", false);
                boolean unknown = bool(stepNode, "unknown", false);
                String cmd = text(stepNode, "cmd", null);
                Map<String, Object> params = new LinkedHashMap<>();
                JsonNode paramsNode = stepNode.get("params");
                if (paramsNode != null && paramsNode.isObject()) {
                    Object converted = toJava(paramsNode);
                    if (converted instanceof Map<?, ?> map) {
                        for (Map.Entry<?, ?> entry : map.entrySet()) {
                            params.put(String.valueOf(entry.getKey()), entry.getValue());
                        }
                    }
                }
                steps.add(new StepDefinition(name, type, sleepMs, fail, unknown, cmd, params));
                index++;
            }
        } else {
            String name = kind == null || kind.isBlank() ? "run" : kind;
            steps.add(new StepDefinition(name, "mock", 0, false, false, null, Map.of()));
        }
        return steps;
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
