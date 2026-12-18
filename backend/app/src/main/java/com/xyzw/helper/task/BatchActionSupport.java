package com.xyzw.helper.task;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 批量专项动作的纯函数解析：宝库/怪异塔、营地阵容与目标、物品数量与服务器日期。 */
public final class BatchActionSupport {

    public static final ZoneOffset SERVER_ZONE = ZoneOffset.ofHours(8);
    private static final DateTimeFormatter DAY_KEY_FORMAT = DateTimeFormatter.ofPattern("yyMMdd");

    private BatchActionSupport() {
    }

    public record TowerState(long energy, long towerId) {
    }

    public record EvoTowerState(long energy, long towerId, long rewardTowerId,
                                Map<String, Object> taskClaimMap, boolean taskClaimMapPresent) {
        public long pendingChapterRewards() {
            long clearedChapter = Math.floorDiv(towerId, 10L);
            return Math.max(clearedChapter - rewardTowerId, 0L);
        }

        public boolean taskClaimed(String dateKey, int taskId) {
            Object day = lookup(taskClaimMap, dateKey);
            if (!(day instanceof Map<?, ?> map)) {
                return false;
            }
            return RedeemCodeSupport.isTruthy(lookup(map, taskId));
        }
    }

    public record GridPair(int itemId, GridPosition source, GridPosition target) {
    }

    public record GridPosition(int gridX, int gridY) {
    }

    public record MergeBoxState(Map<String, Object> taskMap,
                                Map<String, Object> taskClaimMap,
                                Map<String, Object> gridMap) {
        public List<Integer> pendingMergeTasks() {
            List<Integer> result = new ArrayList<>();
            for (Map.Entry<String, Object> entry : taskMap.entrySet()) {
                Integer taskId = positiveIntOrNull(entry.getKey());
                if (taskId == null || isZero(entry.getValue())) {
                    continue;
                }
                if (!RedeemCodeSupport.isTruthy(lookup(taskClaimMap, taskId))) {
                    result.add(taskId);
                }
            }
            Collections.sort(result);
            return List.copyOf(result);
        }

        public boolean autoMergeEnabled() {
            return !isZero(lookup(taskMap, 251212208));
        }

        public List<GridPair> mergePairs() {
            Map<Integer, List<GridPosition>> grouped = new TreeMap<>();
            for (Map.Entry<?, ?> xEntry : gridMap.entrySet()) {
                Integer x = integralIntOrNull(xEntry.getKey());
                if (x == null || !(xEntry.getValue() instanceof Map<?, ?> column)) {
                    continue;
                }
                for (Map.Entry<?, ?> yEntry : column.entrySet()) {
                    Integer y = integralIntOrNull(yEntry.getKey());
                    if (y == null || !(yEntry.getValue() instanceof Map<?, ?> cell)) {
                        continue;
                    }
                    if (!isZero(cell.get("gridConfId")) || RedeemCodeSupport.isTruthy(cell.get("isLock"))) {
                        continue;
                    }
                    Long itemId = integralLongOrNull(cell.get("gridItemId"));
                    if (itemId == null || itemId <= 0 || itemId > Integer.MAX_VALUE) {
                        continue;
                    }
                    grouped.computeIfAbsent(itemId.intValue(), ignored -> new ArrayList<>())
                            .add(new GridPosition(x, y));
                }
            }
            List<GridPair> pairs = new ArrayList<>();
            for (Map.Entry<Integer, List<GridPosition>> entry : grouped.entrySet()) {
                List<GridPosition> positions = entry.getValue();
                positions.sort(Comparator.comparingInt(GridPosition::gridX)
                        .thenComparingInt(GridPosition::gridY));
                for (int i = 0; i + 1 < positions.size(); i += 2) {
                    pairs.add(new GridPair(entry.getKey(), positions.get(i), positions.get(i + 1)));
                }
            }
            return List.copyOf(pairs);
        }
    }

    public record CampTarget(long oppoKey, long nodeId, long roleId, long challengeCnt, long failCnt) {
    }

    public record CampTaskClaimState(boolean available, List<Integer> claimableConfIds) {
    }

    public static Map<String, Object> map(Object value) {
        if (!(value instanceof Map<?, ?> source)) {
            return Map.of();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            result.put(entry.getKey() == null ? null : String.valueOf(entry.getKey()), entry.getValue());
        }
        return result;
    }

    public static Object lookup(Map<?, ?> map, Object key) {
        if (map == null || key == null) {
            return null;
        }
        if (map.containsKey(key)) {
            return map.get(key);
        }
        String stringKey = String.valueOf(key);
        if (map.containsKey(stringKey)) {
            return map.get(stringKey);
        }
        if (key instanceof CharSequence text) {
            String normalized = text.toString().trim();
            if (map.containsKey(normalized)) {
                return map.get(normalized);
            }
            Integer intKey = positiveIntOrNull(normalized);
            if (intKey != null && map.containsKey(intKey)) {
                return map.get(intKey);
            }
            Long longKey = integralLongOrNull(normalized);
            if (longKey != null && map.containsKey(longKey)) {
                return map.get(longKey);
            }
        }
        if (key instanceof Number number) {
            Integer intKey = integralIntOrNull(number);
            if (intKey != null && map.containsKey(intKey)) {
                return map.get(intKey);
            }
        }
        return null;
    }

    public static long integralLong(Object raw, long fallback, String message) {
        if (raw == null) {
            return fallback;
        }
        Long parsed = integralLongOrNull(raw);
        if (parsed == null) {
            throw new StepExecutionException(message);
        }
        return parsed;
    }

    public static Long integralLongOrNull(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Byte || raw instanceof Short || raw instanceof Integer || raw instanceof Long) {
            return ((Number) raw).longValue();
        }
        if (raw instanceof Number number) {
            double d = number.doubleValue();
            if (!Double.isFinite(d) || d != Math.rint(d)
                    || d < Long.MIN_VALUE || d > Long.MAX_VALUE) {
                return null;
            }
            return (long) d;
        }
        if (raw instanceof CharSequence text) {
            String value = text.toString().trim();
            if (!value.matches("^[+-]?\\d+$")) {
                return null;
            }
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    public static Integer integralIntOrNull(Object raw) {
        Long value = integralLongOrNull(raw);
        if (value == null || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            return null;
        }
        return value.intValue();
    }

    public static Integer positiveIntOrNull(Object raw) {
        Long value = integralLongOrNull(raw);
        if (value == null || value <= 0 || value > Integer.MAX_VALUE) {
            return null;
        }
        return value.intValue();
    }

    public static boolean isZero(Object raw) {
        Long value = integralLongOrNull(raw);
        if (value != null) {
            return value == 0L;
        }
        return raw instanceof Number number && number.doubleValue() == 0.0;
    }

    public static long itemQuantity(Map<String, Object> role, int itemId) {
        if (role == null) {
            return 0L;
        }
        Object itemsObj = role.get("items");
        if (!(itemsObj instanceof Map<?, ?> items)) {
            return 0L;
        }
        Object itemObj = lookup(items, itemId);
        if (itemObj == null) {
            return 0L;
        }
        if (!(itemObj instanceof Map<?, ?> item)) {
            throw new StepExecutionException("服务器道具 " + itemId + " 格式错误");
        }
        Object quantity = lookup(item, "quantity");
        long value = integralLong(quantity, 0L, "服务器道具 " + itemId + " 数量无效");
        if (value < 0) {
            throw new StepExecutionException("服务器道具 " + itemId + " 数量无效");
        }
        return value;
    }

    public static TowerState parseTowerState(Map<String, Object> role) {
        Map<String, Object> tower = map(role == null ? null : role.get("tower"));
        long energy = integralLong(lookup(tower, "energy"), 0L, "服务器爬塔体力无效");
        long towerId = integralLong(lookup(tower, "id"), 0L, "服务器爬塔层数无效");
        if (energy < 0 || towerId < 0) {
            throw new StepExecutionException("服务器爬塔状态无效");
        }
        return new TowerState(energy, towerId);
    }

    public static EvoTowerState parseEvoTowerState(Map<String, Object> body) {
        Map<String, Object> evoTower = map(body == null ? null : body.get("evoTower"));
        long energy = integralLong(lookup(evoTower, "energy"), 0L, "服务器怪异塔能量无效");
        long towerId = integralLong(lookup(evoTower, "towerId"), 0L, "服务器怪异塔层数无效");
        long rewardTowerId = integralLong(lookup(evoTower, "rewardTowerId"), 0L,
                "服务器怪异塔已领章节无效");
        if (energy < 0 || towerId < 0 || rewardTowerId < 0) {
            throw new StepExecutionException("服务器怪异塔状态无效");
        }
        Object taskClaimObj = evoTower.get("taskClaimMap");
        Map<String, Object> taskClaimMap = map(taskClaimObj);
        return new EvoTowerState(energy, towerId, rewardTowerId,
                Collections.unmodifiableMap(taskClaimMap), taskClaimObj instanceof Map<?, ?>);
    }

    public static MergeBoxState parseMergeBoxState(Map<String, Object> body) {
        Map<String, Object> mergeBox = map(body == null ? null : body.get("mergeBox"));
        return new MergeBoxState(
                Collections.unmodifiableMap(map(mergeBox.get("taskMap"))),
                Collections.unmodifiableMap(map(mergeBox.get("taskClaimMap"))),
                Collections.unmodifiableMap(map(mergeBox.get("gridMap")))
        );
    }

    public static String serverDateKey(long serverTimeMs) {
        if (serverTimeMs <= 0) {
            throw new StepExecutionException("服务器时间不可用，不能计算服务器日期");
        }
        return OffsetDateTime.ofInstant(Instant.ofEpochMilli(serverTimeMs), SERVER_ZONE)
                .format(DAY_KEY_FORMAT);
    }

    public static Map<String, Object> extractBattleTeam(Object presetteamPayload, int formationId) {
        var normalized = PresetTeamInfoNormalizer.normalize(presetteamPayload);
        Object teamObj = normalized.teams().get(String.valueOf(formationId));
        if (!(teamObj instanceof Map<?, ?> team)) {
            return Map.of();
        }
        Object teamInfoObj = team.get("teamInfo");
        Map<?, ?> teamInfo = teamInfoObj instanceof Map<?, ?> map ? map : team;
        List<HeroSlot> slots = new ArrayList<>();
        for (Map.Entry<?, ?> entry : teamInfo.entrySet()) {
            if (!(entry.getValue() instanceof Map<?, ?> hero)) {
                continue;
            }
            Object heroObj = lookup(hero, "heroId");
            if (heroObj == null) {
                heroObj = lookup(hero, "id");
            }
            Long heroId = integralLongOrNull(heroObj);
            if (heroId == null || heroId <= 0) {
                continue;
            }
            String pos = String.valueOf(entry.getKey());
            Integer numericPos = integralIntOrNull(entry.getKey());
            slots.add(new HeroSlot(pos, numericPos, heroId));
        }
        slots.sort(Comparator.comparing((HeroSlot slot) -> slot.numericPos() == null)
                .thenComparing(slot -> slot.numericPos() == null ? Integer.MAX_VALUE : slot.numericPos())
                .thenComparing(HeroSlot::position));
        Map<String, Object> battleTeam = new LinkedHashMap<>();
        for (HeroSlot slot : slots) {
            battleTeam.put(slot.position(), slot.heroId());
        }
        return Collections.unmodifiableMap(battleTeam);
    }

    public static long lordWeaponId(Map<String, Object> role) {
        long value = integralLong(role == null ? null : role.get("lordWeaponId"), 0L,
                "服务器 lordWeaponId 无效");
        if (value < 0) {
            throw new StepExecutionException("服务器 lordWeaponId 无效");
        }
        return value;
    }

    public static int campAttackCount(Map<String, Object> clubBody, String dateKey) {
        Map<String, Object> siege = map(clubBody == null ? null : clubBody.get("siege"));
        Map<String, Object> attackMap = map(siege.get("attackMap"));
        Map<String, Object> today = map(lookup(attackMap, dateKey));
        long attackCnt = integralLong(lookup(today, "attackCnt"), 0L, "服务器营地挑战次数无效");
        if (attackCnt < 0) {
            throw new StepExecutionException("服务器营地挑战次数无效");
        }
        return attackCnt > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) attackCnt;
    }

    public static List<CampTarget> collectCampTargets(Map<String, Object> clubBody) {
        Map<String, Object> club = map(clubBody == null ? null : clubBody.get("club"));
        Map<String, Object> oppoMap = map(club.get("oppoMap"));
        List<OpponentEntry> opponents = new ArrayList<>();
        for (Map.Entry<String, Object> entry : oppoMap.entrySet()) {
            Long numericKey = integralLongOrNull(entry.getKey());
            opponents.add(new OpponentEntry(
                    numericKey == null ? Long.MAX_VALUE : numericKey, entry.getKey(), entry.getValue()));
        }
        opponents.sort(Comparator.comparingLong(OpponentEntry::numericKey)
                .thenComparing(OpponentEntry::rawKey));

        List<CampTarget> targets = new ArrayList<>();
        for (OpponentEntry opponent : opponents) {
            Map<String, Object> opponentMap = map(opponent.value());
            Object defendersObj = opponentMap.get("defenders");
            if (defendersObj instanceof Map<?, ?> defenders) {
                for (Map.Entry<?, ?> entry : defenders.entrySet()) {
                    Long nodeId = integralLongOrNull(entry.getKey());
                    if (nodeId != null) {
                        addCampTarget(targets, opponent.numericKey(), nodeId, entry.getValue());
                    }
                }
            } else if (defendersObj instanceof List<?> list) {
                for (int i = 0; i < list.size(); i++) {
                    Map<String, Object> defender = map(list.get(i));
                    Long nodeId = integralLongOrNull(lookup(defender, "nodeId"));
                    addCampTarget(targets, opponent.numericKey(), nodeId == null ? i + 1L : nodeId, defender);
                }
            }
        }
        targets.sort(Comparator.comparingLong(CampTarget::oppoKey)
                .thenComparingLong(CampTarget::nodeId));
        return List.copyOf(targets);
    }

    private static void addCampTarget(List<CampTarget> targets, long oppoKey, long nodeId, Object rawDefender) {
        Map<String, Object> defender = map(rawDefender);
        if (RedeemCodeSupport.isTruthy(defender.get("defeated"))) {
            return;
        }
        Object roleIdObj = lookup(defender, "roleId");
        if (roleIdObj == null) {
            roleIdObj = lookup(defender, "id");
        }
        Long roleId = integralLongOrNull(roleIdObj);
        if (roleId == null || roleId <= 0) {
            return;
        }
        long challengeCnt = Math.max(0L, integralLong(defender.get("challengeCnt"), 0L, "challengeCnt 无效"));
        long failCnt = Math.max(0L, integralLong(defender.get("failCnt"), 0L, "failCnt 无效"));
        targets.add(new CampTarget(oppoKey, nodeId, roleId, challengeCnt, failCnt));
    }

    public static boolean battleWonByCurHp(Map<String, Object> attackBody) {
        Map<String, Object> battleData = map(attackBody == null ? null : attackBody.get("battleData"));
        Map<String, Object> result = map(battleData.get("result"));
        Map<String, Object> accept = map(result.get("accept"));
        Map<String, Object> ext = map(accept.get("ext"));
        Object curHp = ext.get("curHP");
        Long value = integralLongOrNull(curHp);
        return value != null && value == 0L;
    }

    public static CampTaskClaimState campTaskClaims(Map<String, Object> clubBody) {
        Map<String, Object> siege = map(clubBody == null ? null : clubBody.get("siege"));
        if (!(siege.get("taskProgress") instanceof Map<?, ?> progress)
                || !(siege.get("taskClaimedMap") instanceof Map<?, ?> claimed)) {
            return new CampTaskClaimState(false, List.of());
        }
        List<Integer> claimable = new ArrayList<>();
        for (int confId = 1; confId <= 4; confId++) {
            Long progressValue = integralLongOrNull(lookup(progress, confId));
            if (progressValue == null) {
                continue;
            }
            boolean reached = confId <= 3 ? progressValue == 1 : progressValue >= 3;
            if (reached && !RedeemCodeSupport.isTruthy(lookup(claimed, confId))) {
                claimable.add(confId);
            }
        }
        return new CampTaskClaimState(true, List.copyOf(claimable));
    }

    public static String parseBossTowerRange(Object raw) {
        if (raw == null) {
            return "auto";
        }
        if (!(raw instanceof CharSequence text)) {
            throw new StepExecutionException("towerRange 必须为 auto/1-3/4-5");
        }
        String normalized = text.toString().trim().toLowerCase(Locale.ROOT);
        if (!Set.of("auto", "1-3", "4-5").contains(normalized)) {
            throw new StepExecutionException("towerRange 必须为 auto/1-3/4-5");
        }
        return normalized;
    }

    public static int bossTowerId(Map<String, Object> body) {
        Map<String, Object> bossTower = map(body == null ? null : body.get("bossTower"));
        Long towerId = integralLongOrNull(lookup(bossTower, "towerId"));
        if (towerId == null || towerId < 0 || towerId > Integer.MAX_VALUE) {
            throw new StepExecutionException("服务器宝库层数无效");
        }
        return towerId.intValue();
    }

    public static boolean bossTowerRangeAllows(String towerRange, int towerId) {
        return switch (towerRange) {
            case "auto" -> towerId >= 1 && towerId <= 5;
            case "1-3" -> towerId >= 1 && towerId <= 3;
            case "4-5" -> towerId >= 4 && towerId <= 5;
            default -> false;
        };
    }

    private record OpponentEntry(long numericKey, String rawKey, Object value) {
    }

    private record HeroSlot(String position, Integer numericPos, long heroId) {
    }
}