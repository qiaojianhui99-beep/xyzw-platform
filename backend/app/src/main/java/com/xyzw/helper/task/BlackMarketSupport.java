package com.xyzw.helper.task;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 黑市采购清单的规范化、比较与 wire 结构转换。 */
public final class BlackMarketSupport {

    public record PurchaseItem(int itemId, int discount) {
    }

    private static final Map<Integer, Integer> CATALOG_DEFAULT_DISCOUNT = Map.ofEntries(
            Map.entry(1001, 10),
            Map.entry(1011, 10),
            Map.entry(1012, 7),
            Map.entry(1013, 10),
            Map.entry(1019, 10),
            Map.entry(1020, 10),
            Map.entry(1021, 10),
            Map.entry(1022, 10),
            Map.entry(1023, 10),
            Map.entry(2001, 10),
            Map.entry(2002, 10),
            Map.entry(2003, 10),
            Map.entry(2004, 10),
            Map.entry(2005, 10)
    );

    private BlackMarketSupport() {
    }

    public static List<PurchaseItem> defaultPurchaseList() {
        return List.of(
                new PurchaseItem(1012, 7),
                new PurchaseItem(2002, 10),
                new PurchaseItem(2003, 10),
                new PurchaseItem(2004, 10)
        );
    }

    public static List<PurchaseItem> normalizeTarget(Object rawList) {
        if (!(rawList instanceof List<?> list) || list.isEmpty()) {
            throw new StepExecutionException("purchaseItemList 必须为非空数组");
        }
        TreeMap<Integer, PurchaseItem> merged = new TreeMap<>();
        for (Object raw : list) {
            if (!(raw instanceof Map<?, ?> entry)) {
                throw new StepExecutionException("purchaseItemList 条目必须为对象");
            }
            Integer itemId = positiveInt(entry.get("itemId"));
            if (itemId == null) {
                throw new StepExecutionException("purchaseItemList.itemId 必须为正整数");
            }
            int discount = entry.get("discount") == null
                    ? defaultDiscount(itemId)
                    : normalizeDiscount(entry.get("discount"));
            // 与旧配置一致：重复 itemId 后出现的配置覆盖之前配置。
            merged.put(itemId, new PurchaseItem(itemId, discount));
        }
        return List.copyOf(merged.values());
    }

    public static List<PurchaseItem> normalizeServerList(Object rawList) {
        if (!(rawList instanceof List<?> list)) {
            return List.of();
        }
        TreeMap<Integer, PurchaseItem> merged = new TreeMap<>();
        for (Object raw : list) {
            if (!(raw instanceof Map<?, ?> entry)) {
                continue;
            }
            Integer itemId = positiveInt(entry.get("itemId"));
            if (itemId == null) {
                continue;
            }
            int discount = entry.get("discount") == null
                    ? defaultDiscount(itemId)
                    : normalizeDiscount(entry.get("discount"));
            merged.put(itemId, new PurchaseItem(itemId, discount));
        }
        return List.copyOf(merged.values());
    }

    public static List<Map<String, Object>> toWireList(List<PurchaseItem> items) {
        List<Map<String, Object>> wire = new ArrayList<>(items.size());
        for (PurchaseItem item : items) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("itemId", item.itemId());
            row.put("discount", item.discount());
            wire.add(row);
        }
        return wire;
    }

    public static boolean sameList(List<PurchaseItem> left, List<PurchaseItem> right) {
        return List.copyOf(left).equals(List.copyOf(right));
    }

    public static int defaultDiscount(int itemId) {
        return CATALOG_DEFAULT_DISCOUNT.getOrDefault(itemId, 10);
    }

    private static int normalizeDiscount(Object raw) {
        if (!(raw instanceof Number) && !(raw instanceof CharSequence)) {
            return 10;
        }
        double parsed;
        try {
            parsed = raw instanceof Number number
                    ? number.doubleValue()
                    : Double.parseDouble(String.valueOf(raw).trim());
        } catch (RuntimeException ignored) {
            return 10;
        }
        if (!Double.isFinite(parsed)) {
            return 10;
        }
        int truncated = (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, parsed));
        return Math.max(1, Math.min(10, truncated));
    }

    private static Integer positiveInt(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number number) {
            double d = number.doubleValue();
            if (!Double.isFinite(d) || d <= 0 || d != Math.rint(d) || d > Integer.MAX_VALUE) {
                return null;
            }
            return (int) d;
        }
        if (raw instanceof CharSequence text) {
            String value = text.toString().trim();
            if (!value.matches("^\\d+$")) {
                return null;
            }
            try {
                int parsed = Integer.parseInt(value);
                return parsed > 0 ? parsed : null;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
