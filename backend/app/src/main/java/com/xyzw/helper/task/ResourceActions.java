package com.xyzw.helper.task;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static com.xyzw.helper.task.BatchActionSupport.SERVER_ZONE;
import static com.xyzw.helper.task.BatchActionSupport.integralLongOrNull;
import static com.xyzw.helper.task.BatchActionSupport.itemQuantity;
import static com.xyzw.helper.task.BatchActionSupport.map;

/** 单个账号的资源、俱乐部和月度任务。所有操作都沿用 Worker 的取消检查和写后未知保护。 */
final class ResourceActions {
    private static final long MAX_ID = 9_007_199_254_740_991L;
    private static final int FRAGMENT = 37007;
    static final Set<String> KINDS = Set.of(
            "legion_apply", "weird_use_items", "open_box_points", "box_point_claim",
            "hero_upgrade", "book_upgrade", "book_reward_claim",
            "legion_buy_shard", "legion_buy_skin", "legacy_gift", "month_fish", "month_arena");
    static final Set<String> MANUAL_ONLY = Set.of(
            "legion_apply", "hero_upgrade", "book_upgrade", "legion_buy_shard", "legion_buy_skin", "legacy_gift");

    private ResourceActions() {}

    static void validate(String action, Map<String, Object> params) {
        if (action == null || params == null || !KINDS.contains(action)) {
            throw new StepExecutionException("未知资源操作或参数缺失");
        }
        boolean manual = MANUAL_ONLY.contains(action);
        if (manual && !Boolean.TRUE.equals(params.get("confirmed"))) {
            throw new StepExecutionException("请先核对目标及消耗并确认本次操作");
        }
        var fields = switch (action) {
            case "legion_apply" -> {
                number(params, "legionId", 1, MAX_ID);
                yield Set.of("legionId");
            }
            case "weird_use_items" -> {
                number(params, "count", 1, 100);
                yield Set.of("count");
            }
            case "open_box_points" -> {
                number(params, "targetPoints", 10, 50_000);
                number(params, "maxBoxes", 1, 1_000);
                yield Set.of("targetPoints", "maxBoxes");
            }
            case "hero_upgrade", "book_upgrade" -> {
                number(params, "heroId", 1, Integer.MAX_VALUE);
                yield Set.of("heroId");
            }
            case "legion_buy_shard", "legion_buy_skin" -> {
                number(params, "count", 1, action.equals("legion_buy_skin") ? 5 : 1);
                number(params, "maxUnitPrice", 1, 1_000_000);
                yield Set.of("count", "maxUnitPrice");
            }
            case "legacy_gift" -> {
                number(params, "recipientId", 1, MAX_ID);
                number(params, "quantity", 1, 9_999);
                yield Set.of("recipientId", "quantity");
            }
            case "month_fish" -> {
                number(params, "limit", 1, 320);
                yield Set.of("limit");
            }
            case "month_arena" -> {
                number(params, "limit", 1, 30);
                number(params, "formationId", 1, 6);
                yield Set.of("limit", "formationId");
            }
            case "box_point_claim", "book_reward_claim" -> Set.<String>of();
            default -> throw new StepExecutionException("未知资源操作");
        };
        for (var key : params.keySet()) {
            if (!(manual && "confirmed".equals(key)) && !fields.contains(key)) {
                throw new StepExecutionException("包含不支持的参数");
            }
        }
    }

    private static long number(Map<String, Object> params, String name, long min, long max) {
        Object input = params.get(name);
        Long n = integralLongOrNull(input);
        if (!(input instanceof Number) || n == null || n < min || n > max) {
            throw new StepExecutionException(name + " 必须为 " + min + " 到 " + max + " 的整数");
        }
        return n;
    }

    private static long param(Map<String, Object> params, String key) {
        return ((Number) params.get(key)).longValue();
    }

    static void execute(String action, Map<String, Object> params, BatchOps ops) {
        validate(action, params);
        switch (action) {
            case "legion_apply" -> apply(ops, param(params, "legionId"));
            case "weird_use_items" -> useItems(ops, (int) param(params, "count"));
            case "open_box_points" -> openForPoints(ops, (int) param(params, "targetPoints"), (int) param(params, "maxBoxes"));
            case "box_point_claim" -> write(ops, "item_batchclaimboxpointreward", Map.of(), "领取宝箱积分");
            case "hero_upgrade", "book_upgrade" -> upgrade(ops, (int) param(params, "heroId"), action.equals("hero_upgrade"));
            case "book_reward_claim" -> write(ops, "book_claimpointreward", Map.of(), "领取图鉴奖励");
            case "legion_buy_shard", "legion_buy_skin" -> buy(ops, action.equals("legion_buy_shard") ? 6 : 1,
                    (int) param(params, "count"), param(params, "maxUnitPrice"));
            case "legacy_gift" -> gift(ops, param(params, "recipientId"), (int) param(params, "quantity"));
            case "month_fish" -> topUp(ops, true, (int) param(params, "limit"), 1);
            case "month_arena" -> topUp(ops, false, (int) param(params, "limit"), (int) param(params, "formationId"));
            default -> throw new StepExecutionException("未知资源操作");
        }
    }

    private static Object first(Map<String, Object> data, String... keys) {
        for (String key : keys) {
            if (data.get(key) != null) return data.get(key);
        }
        return null;
    }

    private static long state(Object input, String label) {
        Long n = integralLongOrNull(input);
        if (n == null || n < 0 || n > MAX_ID) {
            throw new StepExecutionException("服务器未返回有效的" + label);
        }
        return n;
    }

    private static void write(BatchOps ops, String command, Map<String, Object> args, String label) {
        var result = ops.send(command, args);
        if (Boolean.FALSE.equals(result.get("success")) || result.get("error") != null
                || (result.get("code") != null && !Long.valueOf(0).equals(integralLongOrNull(result.get("code"))))
                || (result.get("result") instanceof Number n && n.longValue() != 0)) {
            throw new StepExecutionException(label + "被拒绝");
        }
        ops.log("INFO", label + "已收到响应");
    }

    private static void apply(BatchOps ops, long id) {
        var role = ops.role();
        Object existing = first(role, "legionId", "legionID", "clubId", "clubID", "guildId", "guildID");
        if (state(existing, "俱乐部状态") > 0) {
            ops.skip("已有俱乐部，不会自动退出");
            return;
        }
        var result = ops.send("legion_getinfobyid", Map.of("legionId", id));
        var target = map(first(result, "legionData", "info", "legionInfo"));
        if (state(first(target, "id", "legionId"), "目标俱乐部 ID") != id) {
            throw new StepExecutionException("俱乐部 ID 与目标不一致");
        }
        if (Boolean.TRUE.equals(target.get("applied")) || Boolean.TRUE.equals(result.get("applied"))
                || map(role.get("legionApplyList")).containsKey(String.valueOf(id))) {
            ops.skip("入会申请待处理");
            return;
        }
        write(ops, "legion_applyjoin", Map.of("legionId", id), "申请俱乐部 " + id);
    }

    private static void useItems(BatchOps ops, int limit) {
        var tower = map(ops.send("evotower_getinfo", Map.of()).get("evoTower"));
        long remaining = state(tower.get("lotteryLeftCnt"), "怪异塔道具数量");
        if (remaining == 0) {
            ops.skip("没有可使用的怪异塔道具");
            return;
        }
        var box = map(ops.send("mergebox_getinfo", Map.of("actType", 1)).get("mergeBox"));
        long used = state(box.get("costTotalCnt"), "怪异塔累计使用量");
        long count = Math.min(limit, remaining);
        for (int i = 0; i < count; ++i) {
            var pos = used < 2 ? Map.of("gridX", 4, "gridY", 5)
                    : Map.of("gridX", used < 102 ? 7 : 6, "gridY", 3);
            write(ops, "mergebox_openbox", Map.of("actType", 1, "pos", pos), "使用怪异塔道具 " + (i + 1) + "/" + count);
            used++;
        }
    }

    /** 旧版目标按本次新增积分计。保留 200 木箱，精确凑分，优先选择箱数最少的方案。 */
    static Map<Integer, Integer> boxPlan(Map<String, Object> role, int points, int maxBoxes) {
        long wood = Math.max(0, itemQuantity(role, 2001) - 200);
        long bronze = itemQuantity(role, 2002);
        long gold = itemQuantity(role, 2003);
        long platinum = itemQuantity(role, 2004);
        // 黄金、青铜、木质面值成倍，只需枚举铂金数量，余数按面值降序取即可。
        int bestSize = maxBoxes + 1;
        Map<Integer, Integer> best = Map.of();
        for (int p = (int) Math.min(platinum, Math.min(points / 50, maxBoxes)); p >= 0; p--) {
            int left = points - 50 * p;
            int g = (int) Math.min(gold, left / 20);
            left -= 20 * g;
            int b = (int) Math.min(bronze, left / 10);
            int w = left - 10 * b;
            int size = p + g + b + w;
            if (w > wood || size >= bestSize) continue;
            bestSize = size;
            best = new LinkedHashMap<>();
            if (p > 0) best.put(2004, p);
            if (g > 0) best.put(2003, g);
            if (b > 0) best.put(2002, b);
            if (w > 0) best.put(2001, w);
        }
        return best;
    }

    private static void openForPoints(BatchOps ops, int points, int maxBoxes) {
        var plan = boxPlan(ops.role(), points, maxBoxes);
        if (plan.isEmpty()) {
            ops.skip("在当前库存和箱数上限下无法精确凑齐 " + points + " 积分，未开箱");
            return;
        }
        ops.log("INFO", "目标新增 " + points + " 积分，宝箱编号及数量 " + plan);
        for (var entry : plan.entrySet()) {
            for (int left = entry.getValue(); left > 0; left -= 10) {
                int count = Math.min(10, left);
                write(ops, "item_openbox", Map.of("itemId", entry.getKey(), "number", count),
                        "开启宝箱 " + entry.getKey() + " × " + count);
            }
        }
    }

    private static void upgrade(BatchOps ops, int heroId, boolean hero) {
        var role = ops.role();
        var unit = map(map(first(role, "heroes", "heroMap", "heroList")).get(String.valueOf(heroId)));
        if (unit.isEmpty()) {
            ops.skip("未找到指定英雄 " + heroId);
            return;
        }
        Object returnedId = first(unit, "heroId", "id");
        if (returnedId != null && state(returnedId, "英雄 ID") != heroId) {
            throw new StepExecutionException("目标英雄不一致");
        }
        Object locked = first(unit, "isLocked", "locked", "lock", "isLock");
        if (locked != null && !Boolean.FALSE.equals(locked) && !Long.valueOf(0).equals(integralLongOrNull(locked))) {
            ops.skip("已锁定的英雄不参与升星");
            return;
        }
        if (Boolean.FALSE.equals(unit.get(hero ? "canUpgradeStar" : "canUpgradeBook"))) {
            ops.skip("当前等级或材料不满足升星条件");
            return;
        }
        write(ops, hero ? "hero_heroupgradestar" : "book_upgrade", Map.of("heroId", heroId),
                (hero ? "英雄升星 " : "图鉴升星 ") + heroId);
    }

    /** 只接受实时可核对的报价。商品、币种或库存字段缺失时不按旧版固定位置盲买。 */
    private static void buy(BatchOps ops, int id, int count, long price) {
        String expected = id == 6 ? "四圣碎片" : "皮肤币";
        var role = ops.role();
        for (int i = 0; i < count; i++) {
            var store = map(first(role, "legionStore", "clubStore"));
            var goods = map(first(store, "goods", "goodsList"));
            var entry = map(goods.get(String.valueOf(id)));
            if (entry.isEmpty()) {
                throw new StepExecutionException("当前账号未返回可核对的俱乐部报价，停止购买，请在游戏内核对");
            }
            if (state(first(entry, "id", "goodsId"), "商品编号") != id
                    || !expected.equals(first(entry, "name", "itemName"))
                    || !"盐锭".equals(first(entry, "currency", "currencyName"))
                    || state(first(entry, "unitPrice", "price"), "盐锭单价") != price) {
                throw new StepExecutionException("商品或单价与已确认的内容不符，停止购买");
            }
            long balance = state(first(role, "saltIngot", "saltIngots"), "盐锭余额");
            if (state(first(entry, "remaining", "remain"), "可购买次数") < count - i
                    || balance < price * (count - i)) {
                if (i == 0) ops.skip("余额或剩余购买次数不足");
                else throw new StepExecutionException("余额或限购发生变化，已停止后续购买");
                return;
            }
            write(ops, "legion_storebuygoods", Map.of("id", id), "购买" + expected + " " + (i + 1) + "/" + count);
            try {
                role = ops.role();
                long after = state(first(role, "saltIngot", "saltIngots"), "购买后盐锭余额");
                if (balance - after != price) throw new StepUnknownResultException("购买后扣款不符，请在游戏内核对");
            } catch (StepExecutionException e) {
                throw new StepUnknownResultException("购买后无法核对余额，请在游戏内核对");
            }
        }
    }

    private static void gift(BatchOps ops, long recipient, int quantity) {
        var role = ops.role();
        if (state(first(role, "roleId", "id"), "当前角色 ID") == recipient) {
            ops.skip("不能给自己赠送残卷");
            return;
        }
        long stock = itemQuantity(role, FRAGMENT);
        if (stock < quantity) {
            ops.skip("功法残卷库存不足");
            return;
        }
        var receiver = map(ops.send("rank_getroleinfo", Map.of("roleId", recipient, "bottleType", 0,
                "includeBottleTeam", false, "isSearch", false)).get("roleInfo"));
        if (state(receiver.get("roleId"), "受赠角色 ID") != recipient) {
            throw new StepExecutionException("受赠角色不匹配");
        }
        // 不接收、保存或代填游戏密码。验证仍由游戏判定，过旧或不可核实则停止。
        Long verifiedAt = integralLongOrNull(map(role.get("statistics")).get("que:wh:tm"));
        long now = ops.serverTime();
        if (verifiedAt == null || verifiedAt <= 0 || now <= 0) {
            throw new StepExecutionException("请先在游戏内完成赠送二次验证");
        }
        long verifiedMs = verifiedAt < 10_000_000_000L ? verifiedAt * 1000L : verifiedAt;
        if (now < verifiedMs || now - verifiedMs > 300_000) {
            throw new StepExecutionException("二次验证时间无法确认，请在游戏内重新验证");
        }
        write(ops, "legacy_sendgift", Map.of("itemCnt", quantity, "legacyUIds", java.util.List.of(),
                "targetId", recipient), "赠送功法残卷 × " + quantity);
        try {
            var after = ops.role();
            if (!after.containsKey("items") || stock - itemQuantity(after, FRAGMENT) != quantity) {
                throw new StepUnknownResultException("赠送后库存变化不一致，请核对游戏记录");
            }
        } catch (StepExecutionException e) {
            throw new StepUnknownResultException("无法核对赠送后库存，请核对游戏记录");
        }
    }

    private static LocalDate serverDate(BatchOps ops) {
        long ms = ops.serverTime();
        if (ms <= 0) throw new StepExecutionException("服务器日期不可用");
        return Instant.ofEpochMilli(ms).atOffset(SERVER_ZONE).toLocalDate();
    }

    private static int progress(BatchOps ops, boolean fish) {
        var result = ops.send("activity_get", Map.of());
        var activity = result.containsKey("activity") ? map(result.get("activity")) : result;
        var detail = fish ? map(map(activity.get("myMonthInfo")).get("2")) : map(activity.get("myArenaInfo"));
        long value = state(detail.get("num"), "当月进度");
        return (int) Math.min(value, Integer.MAX_VALUE);
    }

    private static void topUp(BatchOps ops, boolean fish, int limit, int formation) {
        int previous = progress(ops, fish);
        LocalDate date = serverDate(ops);
        int monthTarget = fish ? 320 : 240;
        int target = Math.ceilDiv(monthTarget * date.getDayOfMonth(), date.lengthOfMonth());
        String label = fish ? "钓鱼" : "竞技场";
        if (previous >= target) {
            ops.skip(label + "已达到当日目标 " + previous + "/" + target);
            return;
        }
        if (!fish && !DailyBossAndArenaSupport.isArenaOpen(ops.serverTime())) {
            ops.skip("竞技场不在开放时段");
            return;
        }
        int budget = limit;
        while (budget > 0 && previous < target) {
            var role = ops.role();
            if (!date.equals(serverDate(ops))) {
                ops.log("WARN", "服务器日期变化，结束本次补齐");
                return;
            }
            if (!fish && !DailyBossAndArenaSupport.isArenaOpen(ops.serverTime())) {
                ops.log("WARN", "竞技场已关闭，停止挑战");
                return;
            }
            int wanted = Math.min(Math.min(budget, target - previous), fish ? 10 : 1);
            long available = itemQuantity(role, fish ? 1011 : 1007);
            int count = (int) Math.min(wanted, available);
            if (count == 0) {
                if (budget == limit) ops.skip(label + "道具不足");
                else ops.log("WARN", label + "道具不足，已停止");
                return;
            }
            ops.log("INFO", label + "进度 " + previous + "/" + target + "，本轮最多 " + count + " 次");
            if (fish) ops.fish(count, 1, false);
            else ops.arena(count, formation);
            budget -= count;
            int after = progress(ops, fish);
            if (!date.equals(serverDate(ops))) {
                ops.log("WARN", "服务器日期变化，下一次按新日期核对进度");
                return;
            }
            if (after <= previous) {
                throw new StepUnknownResultException(label + "进度未更新，已停止，请核实后再执行");
            }
            previous = after;
        }
        ops.log("INFO", label + "补齐后进度 " + previous + "/" + target
                + (previous < target ? "，本次上限已到" : "，已达目标"));
    }
}
