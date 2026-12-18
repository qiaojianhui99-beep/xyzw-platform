package com.xyzw.helper.task;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 宽容解析 presetteam_getinfo 响应：先剥离 ProtoMsg 的 rawData / _rawData 包装，
 * 再按广度优先搜索当前阵容 ID。当前阵容表内的普通 teamId 不会被视为当前阵容。
 */
public final class PresetTeamInfoNormalizer {

    private static final int MAX_WRAPPER_DEPTH = 8;
    private static final int MAX_BFS_DEPTH = 8;

    private static final Set<String> CURRENT_TEAM_KEYS = Set.of(
            "useteamid", "usedteamid", "usingteamid", "curteamid", "currentteamid",
            "selectteamid", "selectedteamid", "defaultteamid", "activeteamid"
    );
    private static final Pattern POSITIVE_DIGITS = Pattern.compile("^\\d+$");
    private static final Pattern NUMERIC_TEAM_KEY = Pattern.compile("^\\d+$");

    private PresetTeamInfoNormalizer() {
    }

    public record Normalized(Integer useTeamId, Map<String, Object> teams) {
    }

    public static Normalized normalize(Object payload) {
        Object root = unwrap(payload);
        Integer useTeamId = findUseTeamIdFromRoot(root);
        Map<String, Object> teams = extractTeams(root);
        return new Normalized(useTeamId, teams);
    }

    public static Integer findUseTeamId(Object payload) {
        return findUseTeamIdFromRoot(unwrap(payload));
    }

    private static Integer findUseTeamIdFromRoot(Object root) {
        if (root == null) {
            return null;
        }
        ArrayDeque<QueueNode> queue = new ArrayDeque<>();
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        queue.add(new QueueNode(root, 0));
        while (!queue.isEmpty()) {
            QueueNode current = queue.removeFirst();
            if (current.depth() > MAX_BFS_DEPTH || current.node() == null) {
                continue;
            }
            if (!isContainer(current.node()) || !seen.add(current.node())) {
                continue;
            }
            if (current.node() instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    String key = normalizeKey(entry.getKey());
                    if (CURRENT_TEAM_KEYS.contains(key)) {
                        // A present but invalid current-team key is an invalid server snapshot,
                        // not a reason to fall through to a team table entry.
                        return toPositiveInt(entry.getValue());
                    }
                }
                for (Object value : map.values()) {
                    if (isContainer(value) && current.depth() < MAX_BFS_DEPTH) {
                        queue.addLast(new QueueNode(value, current.depth() + 1));
                    }
                }
            } else if (current.node() instanceof List<?> list) {
                for (Object value : list) {
                    if (isContainer(value) && current.depth() < MAX_BFS_DEPTH) {
                        queue.addLast(new QueueNode(value, current.depth() + 1));
                    }
                }
            }
        }
        return null;
    }

    public static Object unwrap(Object payload) {
        Object current = payload;
        for (int depth = 0; depth < MAX_WRAPPER_DEPTH && current instanceof Map<?, ?> map; depth++) {
            Object next = null;
            if (isContainer(map.get("rawData"))) {
                next = map.get("rawData");
            } else if (isContainer(map.get("_rawData"))) {
                next = map.get("_rawData");
            }
            if (next == null) {
                break;
            }
            current = next;
        }
        return current;
    }

    private static Map<String, Object> extractTeams(Object root) {
        if (!(root instanceof Map<?, ?> rootMap)) {
            return Map.of();
        }
        Map<?, ?> candidate = firstNamedMap(rootMap, "presetteaminfo", "presetteam", "teaminfo");
        if (candidate != null) {
            Map<?, ?> nested = firstNamedMap(candidate, "presetteaminfo");
            if (hasNumericKeys(nested)) {
                return numericEntries(nested);
            }
            if (hasNumericKeys(candidate)) {
                return numericEntries(candidate);
            }
        }
        Map<?, ?> direct = firstNamedMap(rootMap, "presetteaminfo");
        if (hasNumericKeys(direct)) {
            return numericEntries(direct);
        }
        return Map.of();
    }

    private static Map<?, ?> firstNamedMap(Map<?, ?> source, String... normalizedNames) {
        if (source == null) {
            return null;
        }
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            String key = normalizeKey(entry.getKey());
            for (String candidate : normalizedNames) {
                if (candidate.equals(key) && entry.getValue() instanceof Map<?, ?> map) {
                    return map;
                }
            }
        }
        return null;
    }

    private static boolean hasNumericKeys(Map<?, ?> map) {
        if (map == null) {
            return false;
        }
        for (Object key : map.keySet()) {
            if (key != null && NUMERIC_TEAM_KEY.matcher(String.valueOf(key)).matches()) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, Object> numericEntries(Map<?, ?> map) {
        Map<String, Object> teams = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = entry.getKey() == null ? "" : String.valueOf(entry.getKey());
            if (NUMERIC_TEAM_KEY.matcher(key).matches()) {
                teams.put(key, entry.getValue());
            }
        }
        return Collections.unmodifiableMap(teams);
    }

    private static boolean isContainer(Object value) {
        return value instanceof Map<?, ?> || value instanceof List<?>;
    }

    private static String normalizeKey(Object rawKey) {
        if (rawKey == null) {
            return "";
        }
        return String.valueOf(rawKey)
                .replace("_", "")
                .replace("-", "")
                .replace(" ", "")
                .toLowerCase(Locale.ROOT);
    }

    private static Integer toPositiveInt(Object value) {
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            long number = ((Number) value).longValue();
            return number > 0 && number <= Integer.MAX_VALUE ? (int) number : null;
        }
        if (value instanceof Number number) {
            double d = number.doubleValue();
            if (!Double.isFinite(d) || d <= 0 || d > Integer.MAX_VALUE || d != Math.rint(d)) {
                return null;
            }
            return (int) d;
        }
        if (value instanceof CharSequence text) {
            String normalized = text.toString().trim();
            if (!POSITIVE_DIGITS.matcher(normalized).matches()) {
                return null;
            }
            try {
                int parsed = Integer.parseInt(normalized);
                return parsed > 0 ? parsed : null;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private record QueueNode(Object node, int depth) {
    }
}
