package com.xyzw.helper.task;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** 兑换码规范化和日志脱敏辅助。 */
public final class RedeemCodeSupport {

    private RedeemCodeSupport() {
    }

    public static List<String> normalize(Object rawCodes) {
        List<String> parts = new ArrayList<>();
        if (rawCodes == null) {
            return List.of();
        }
        if (rawCodes instanceof List<?> list) {
            for (Object item : list) {
                if (item == null) {
                    continue;
                }
                String text = String.valueOf(item).trim();
                if (!text.isEmpty()) {
                    parts.add(text);
                }
            }
        } else if (rawCodes instanceof CharSequence text) {
            String source = text.toString();
            if (!source.isBlank()) {
                for (String item : source.split("[\\s,，;；]+")) {
                    String trimmed = item.trim();
                    if (!trimmed.isEmpty()) {
                        parts.add(trimmed);
                    }
                }
            }
        } else {
            throw new StepExecutionException("codes 必须为字符串或字符串数组");
        }
        return List.copyOf(new LinkedHashSet<>(parts));
    }

    public static String normalizePlatformType(Object raw) {
        if (raw == null) {
            return "h5";
        }
        if (!(raw instanceof CharSequence text)) {
            throw new StepExecutionException("platformType 必须为字符串");
        }
        String normalized = text.toString().trim();
        return normalized.isEmpty() ? "h5" : normalized;
    }

    public static boolean isRedeemed(Map<String, Object> role, String code) {
        if (role == null || code == null) {
            return false;
        }
        Object statisticsObj = role.get("statistics");
        if (!(statisticsObj instanceof Map<?, ?> statistics)) {
            return false;
        }
        Object value = statistics.get("cdk:" + code + "_0");
        if (value == null) {
            value = statistics.get("cdk:" + code + "_0".toLowerCase());
        }
        return isTruthy(value);
    }

    public static boolean isTruthy(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof Number number) {
            return number.doubleValue() != 0.0;
        }
        if (value instanceof CharSequence text) {
            return !text.toString().isBlank();
        }
        if (value instanceof Map<?, ?> map) {
            return !map.isEmpty();
        }
        if (value instanceof Iterable<?> iterable) {
            return iterable.iterator().hasNext();
        }
        return true;
    }

    /** 日志只展示不可还原的脱敏片段，任何长度都不会输出完整兑换码。 */
    public static String mask(String code) {
        if (code == null || code.isEmpty()) {
            return "***";
        }
        int length = code.length();
        if (length <= 2) {
            return "***";
        }
        if (length <= 5) {
            return code.charAt(0) + "***" + code.charAt(length - 1);
        }
        return code.substring(0, 2) + "***" + code.substring(length - 2);
    }
}
