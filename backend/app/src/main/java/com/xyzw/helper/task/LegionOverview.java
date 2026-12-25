package com.xyzw.helper.task;

import tools.jackson.databind.json.JsonMapper;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.xyzw.helper.task.BatchActionSupport.integralLongOrNull;
import static com.xyzw.helper.task.BatchActionSupport.map;

/** 只读盐场快照。仅输出日期、汇总数值和匿名点位，不转发玩家、战场 ID 或连接信息。 */
final class LegionOverview {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    private LegionOverview() {}

    private static boolean monthly(LocalDate day) {
        return day.getDayOfWeek() == DayOfWeek.SUNDAY && day.getDayOfMonth() >= 22 && day.getDayOfMonth() <= 28;
    }

    private static boolean matchDay(LocalDate day) {
        return monthly(day) || day.getDayOfWeek() == DayOfWeek.SATURDAY;
    }

    static boolean open(OffsetDateTime now) {
        var day = now.toLocalDate();
        int minute = now.getHour() * 60 + now.getMinute();
        return matchDay(day) && minute >= 1195 && minute <= (monthly(day) ? 1290 : 1260);
    }

    static void read(BatchOps ops) {
        var role = ops.role();
        long time = ops.serverTime();
        if (time <= 0) throw new StepExecutionException("服务器时间不可用，无法确定盐场日期");
        var now = Instant.ofEpochMilli(time).atOffset(BatchActionSupport.SERVER_ZONE);
        LocalDate day = now.toLocalDate();
        boolean live = open(now);
        if (!live) {
            if (now.getHour() < 20) day = day.minusDays(1);
            while (!matchDay(day)) day = day.minusDays(1);
        }
        String date = DATE.format(day);
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("date", date);
        snapshot.put("time", time);
        snapshot.put("live", live);
        if (live) {
            var result = ops.send("legion_getbattlefield", Map.of());
            var info = map(result.get("info"));
            snapshot.put("matched", info.get("battlefieldId") != null);
            List<List<Integer>> nodes = points(map(result.get("battlefield")));
            if (info.get("battlefieldId") != null && info.get("phase") != null) {
                var opponents = ops.send("legion_getopponent", Map.of(
                        "phase", info.get("phase"), "battlefieldId", info.get("battlefieldId")));
                if (opponents.get("opponentList") instanceof List<?> list) snapshot.put("opponents", list.size());
                if (nodes.isEmpty()) nodes = points(map(opponents.get("battlefield")));
            }
            if (!nodes.isEmpty()) {
                // 限制每条消息的长度，避免被日志存储截断。
                for (int i = 0; i < nodes.size(); i += 80) {
                    ops.log("INFO", "盐场点位 " + JSON.writeValueAsString(nodes.subList(i, Math.min(i + 80, nodes.size()))));
                }
            }
        }
        Long own = integralLongOrNull(role.getOrDefault("roleId", role.get("id")));
        try {
            var detail = ops.send("legionwar_getdetails", Map.of("date", date));
            if (detail.get("roleDetailsList") instanceof List<?> list && !list.isEmpty()) {
                snapshot.put("members", list.size());
                for (String key : List.of("winCnt", "loseCnt", "buildingCnt")) {
                    long total = 0;
                    boolean complete = true;
                    for (Object value : list) {
                        var member = map(value);
                        Long n = integralLongOrNull(member.get(key));
                        if (n == null || n < 0 || n > Integer.MAX_VALUE) {
                            complete = false;
                            continue;
                        }
                        total += n;
                        if (own != null && own > 0 && own.equals(integralLongOrNull(member.get("roleId")))) {
                            snapshot.put("my_" + key, n);
                        }
                    }
                    if (complete) snapshot.put(key, total);
                }
            }
        } catch (ActionSkipped | StepExecutionException unavailable) {
            if (!live) throw unavailable;
            ops.log("INFO", "本场战绩暂未开放，可在结算后查看");
        }
        ops.log("INFO", "盐场概览 " + JSON.writeValueAsString(snapshot));
    }

    // 仅在已注册的只读响应附带真实建筑数据时绘图。按当前快照顺序为队伍分配临时编号。
    private static List<List<Integer>> points(Map<String, Object> battlefield) {
        List<List<Integer>> points = new ArrayList<>();
        Map<Long, Integer> teams = new LinkedHashMap<>();
        for (Object value : map(battlefield.get("buildingData")).values()) {
            var building = map(value);
            var pos = map(building.get("position"));
            Integer x = BatchActionSupport.integralIntOrNull(pos.get("x"));
            Integer y = BatchActionSupport.integralIntOrNull(pos.get("y"));
            Integer type = BatchActionSupport.integralIntOrNull(building.get("type"));
            if (x == null || y == null || x < 0 || y < 0 || x >= 41 || y >= 32 || type == null) continue;
            Long team = integralLongOrNull(building.get("belongsLegionId"));
            int label = team != null && team > 0 ? teams.computeIfAbsent(team, k -> teams.size() + 1) : 0;
            points.add(List.of(x, y, label, type));
            if (points.size() == 41 * 32) break;
        }
        return points;
    }
}
