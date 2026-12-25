package com.xyzw.helper.task;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.xyzw.helper.task.BatchActionSupport.*;

/** 独立活动步骤。共享请求通道和取消检查，不从浏览器接收命令或活动 ID。 */
final class ActivityActions {
    static final Set<String> MANUAL_ONLY = Set.of("dream_shop");
    static final Set<String> KINDS = Set.of("camp_pet", "genie_sweep", "xuanwu_blessing", "dream_select",
            "skin_challenge", "peach_claim", "dream_shop");
    private static final DateTimeFormatter ACT_DATE = DateTimeFormatter.ofPattern("yyMMdd");

    private ActivityActions() {}

    static void validate(String action, Map<String, Object> params) {
        switch (action) {
            case "camp_pet" -> {
                number(params, "formationId", 1, 1, 6);
                number(params, "maxChallenges", 1, 1, 3);
            }
            case "genie_sweep" -> number(params, "count", 1, 1, 100);
            case "skin_challenge" -> number(params, "maxStages", 8, 1, 32);
            case "dream_shop" -> {
                int shop = number(params, "merchantId", 1, 1, 3);
                number(params, "itemIndex", 0, 0, shop == 1 ? 6 : 7);
                int budget = number(params, "maxPrice", 0, 0, 100_000_000);
                if (budget > 0 && !Boolean.TRUE.equals(params.get("confirmed"))) {
                    throw new StepExecutionException("梦境购买须确认商人、商品和金币预算");
                }
            }
            case "xuanwu_blessing", "dream_select", "peach_claim" -> { }
            default -> throw new StepExecutionException("不支持的活动");
        }
    }

    static void execute(String action, Map<String, Object> params, BatchOps ops) {
        validate(action, params);
        switch (action) {
            case "camp_pet" -> pet(ops, number(params, "formationId", 1, 1, 6),
                    number(params, "maxChallenges", 1, 1, 3));
            case "genie_sweep" -> sweep(ops, number(params, "count", 1, 1, 100));
            case "xuanwu_blessing" -> blessing(ops);
            case "dream_select" -> dream(ops);
            case "skin_challenge" -> towers(ops, number(params, "maxStages", 8, 1, 32));
            case "peach_claim" -> PeachTasks.claim(ops);
            case "dream_shop" -> DreamShop.execute(ops, number(params, "merchantId", 1, 1, 3),
                    number(params, "itemIndex", 0, 0, 7), number(params, "maxPrice", 0, 0, 100_000_000));
            default -> throw new StepExecutionException("不支持的活动");
        }
    }

    private static int number(Map<String, Object> p, String key, int fallback, int min, int max) {
        if (!p.containsKey(key)) return fallback;
        Integer value = integralIntOrNull(p.get(key));
        if (value == null || value < min || value > max) {
            throw new StepExecutionException(key + " 必须为 " + min + " 至 " + max + " 的整数");
        }
        return value;
    }

    static OffsetDateTime now(BatchOps ops) {
        if (ops.serverTime() <= 0) ops.role();
        long time = ops.serverTime();
        if (time <= 0) throw new StepExecutionException("缺少活动服务器时间");
        return Instant.ofEpochMilli(time).atOffset(SERVER_ZONE);
    }

    private static void pet(BatchOps ops, int formationId, int limit) {
        var preset = ops.send("presetteam_getinfo", Map.of());
        var team = extractBattleTeam(preset, formationId);
        if (team.isEmpty()) throw new StepExecutionException("未找到所选宠物挑战阵容");
        // 宠物挑战随请求传递队伍，无需切换角色的当前阵容。
        var setup = Map.of("lordWeaponId", lordWeaponId(ops.role()), "petUId", "", "battleTeam", team);
        for (int i = 1; i <= limit; i++) {
            var response = ops.send("club_attackmonster", Map.of("useItem", false, "teamSetParams", setup));
            var result = map(map(response.get("battleData")).get("result"));
            var ext = map(map(result.get("accept")).get("ext"));
            Long hp = integralLongOrNull(ext.get("curHP"));
            if (hp == null || hp < 0) throw new StepUnknownResultException("宠物挑战缺少结算信息，停止后续挑战");
            ops.log("INFO", "营地宠物 " + i + "/" + limit + (hp == 0 ? " 胜利" : " 未击败"));
            if (hp == 0) break;
        }
    }

    private static void sweep(BatchOps ops, int limit) {
        var role = ops.role();
        var layers = map(role.get("genie"));
        int id = 0, best = -1;
        for (int i = 1; i <= 4; i++) {
            Integer layer = integralIntOrNull(lookup(layers, i));
            if (layer != null && layer > best) {
                id = i;
                best = layer;
            }
        }
        if (id == 0) ops.skip("无已解锁的灯神关卡");
        int remaining = (int) Math.min(limit, itemQuantity(role, 1021));
        if (remaining == 0) ops.skip("没有灯神扫荡券");
        while (remaining > 0) {
            int count = Math.min(20, remaining);
            var result = ops.send("genie_sweep", Map.of("genieId", id, "sweepCnt", count));
            if (!(result.get("role") instanceof Map<?, ?>) && !hasRewards(result)) {
                throw new StepUnknownResultException("灯神扫荡结果不明，不再消耗扫荡券");
            }
            ops.log("INFO", "灯神 " + id + " 第 " + (best + 1) + " 层，扫荡 " + count + " 次");
            remaining -= count;
        }
    }

    static void checkDreamWindow(BatchOps ops) {
        switch (now(ops).getDayOfWeek()) {
            case MONDAY, WEDNESDAY, THURSDAY, SUNDAY -> { }
            default -> ops.skip("梦境仅在周日、周一、周三、周四开放");
        }
    }

    private static void dream(BatchOps ops) {
        checkDreamWindow(ops);
        var dungeon = map(ops.role().get("dungeon"));
        if (dungeon.isEmpty()) ops.skip("未获取到当前梦境进度");
        if (!map(dungeon.get("battleTeam")).isEmpty()) ops.skip("梦境已有出战队伍");
        if (Boolean.TRUE.equals(dungeon.get("finished"))) ops.skip("梦境已结算");
        ops.send("dungeon_selecthero", Map.of("battleTeam", Map.of("0", 107)));
        ops.log("INFO", "梦境选将已提交，未购买任何商品");
    }

    private static int activityId(LocalDate date) {
        return Integer.parseInt(ACT_DATE.format(date) + "1");
    }

    private static void blessing(BatchOps ops) {
        var today = now(ops).toLocalDate();
        // 先查账号已有活动记录，避免把另一个活动的 ID 当作当前通行证。
        var activity = map(ops.send("activity_get", Map.of()).get("activity"));
        var orders = map(activity.get("warOrderActivityInfo"));
        int id = 0;
        for (int i = 0; i < 7; i++) {
            int candidate = activityId(today.minusDays(i));
            if (lookup(orders, candidate) instanceof Map<?, ?>) {
                id = candidate;
                break;
            }
        }
        if (id == 0) ops.skip("近期没有可核对的玄武通行证");
        var response = ops.send("activity_warorderget", Map.of("actId", id));
        var info = map(lookup(map(map(response.get("activity")).get("warOrderActivityInfo")), id));
        if (info.isEmpty()) ops.skip("玄武通行证未开放");
        var claimed = new HashMap<>(map(info.get("taskClaimed")));
        int tasks = 0;
        for (var mission : map(info.get("complete")).entrySet()) {
            Integer missionId = positiveIntOrNull(mission.getKey());
            if (missionId == null || positiveIntOrNull(mission.getValue()) == null
                    || Boolean.TRUE.equals(lookup(claimed, missionId))) continue;
            var result = ops.send("activity_warordertaskclaim", Map.of("actId", id, "missionId", missionId));
            if (hasRewards(result)) tasks++;
            var updated = map(map(result.get("activity")).get("warOrderActivityInfo"));
            claimed.putAll(map(map(lookup(updated, id)).get("taskClaimed")));
        }
        var rewards = ops.send("activity_warorderrewardclaim", Map.of("actId", id));
        if (!hasRewards(rewards) && tasks == 0) ops.skip("暂无可领的玄武免费奖励");
        ops.log("INFO", "玄武任务领奖 " + tasks + " 项，通行证领奖 " + (hasRewards(rewards) ? 1 : 0) + " 次。未购买、抽奖或补签");
    }

    static boolean hasRewards(Map<String, Object> result) {
        return result.get("reward") instanceof List<?> entries && !entries.isEmpty();
    }

    private static Map<String, Object> towerState(BatchOps ops, int id) {
        var result = ops.send("towers_getinfo", Map.of("actId", id));
        var data = result.containsKey("actId") ? result : map(result.get("towerData"));
        if (!Integer.valueOf(id).equals(integralIntOrNull(data.get("actId")))) ops.skip("换皮闯关未开放或活动已切换");
        if (!(data.get("levelRewardMap") instanceof Map<?, ?>)) throw new StepExecutionException("未获取换皮闯关进度");
        return map(data.get("levelRewardMap"));
    }

    private static int cleared(Map<String, Object> progress, int tower) {
        for (int i = 8; i > 0; i--) {
            Object reward = lookup(progress, tower * 1000 + i);
            if (Boolean.TRUE.equals(reward) || positiveIntOrNull(reward) != null) return i;
        }
        return 0;
    }

    private static void towers(BatchOps ops, int limit) {
        LocalDate date = now(ops).toLocalDate();
        var friday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.FRIDAY));
        int id = activityId(friday);
        int day = (int) (date.toEpochDay() - friday.toEpochDay());
        var state = towerState(ops, id);
        int fights = 0;
        for (int tower = 1; tower <= 6 && fights < limit; tower++) {
            if (day != 6 && tower != day + 1) continue;
            int level = cleared(state, tower);
            var params = Map.<String, Object>of("actId", id, "towerType", tower);
            boolean start = true;
            int failures = 0;
            while (level < 8 && fights < limit) {
                if (!now(ops).toLocalDate().equals(date)) throw new StepExecutionException("活动已跨日，请刷新后再试");
                if (start) ops.send("towers_start", params);
                var result = ops.send("towers_fight", params);
                fights++;
                var battle = map(map(result.get("battleData")).get("result"));
                var ext = map(map(battle.get("accept")).get("ext"));
                Long hp = integralLongOrNull(ext.get("curHP"));
                if (hp == null || hp < 0) {
                    throw new StepUnknownResultException("换皮闯关缺少结算数据");
                }
                if (hp != 0) {
                    if (++failures >= 3) throw new StepExecutionException("连续三次未通过，停止换皮闯关");
                    start = true;
                    ops.log("WARN", "换皮闯关 " + tower + " 未通过，本层失败 " + failures + " 次");
                    continue;
                }
                state = towerState(ops, id);
                int next = cleared(state, tower);
                if (next <= level) throw new StepUnknownResultException("换皮闯关进度未更新，不重复挑战");
                level = next;
                failures = 0;
                start = false;
                ops.log("INFO", "换皮闯关 " + tower + " 已过 " + level + "/8");
            }
        }
        if (fights == 0) ops.skip("今日可挑战的换皮关卡已通关");
        ops.log("INFO", "换皮闯关已挑战 " + fights + " 次");
    }
}
