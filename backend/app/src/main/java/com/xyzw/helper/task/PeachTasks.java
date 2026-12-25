package com.xyzw.helper.task;

import java.util.LinkedHashSet;
import java.util.Map;

import static com.xyzw.helper.task.BatchActionSupport.*;

/** 旧版 PeachTaskIds 的任务编号与进度档位。各类型的起始任务编号并不连续。 */
final class PeachTasks {
    private record Track(int type, int startId, int... thresholds) {}
    private static final Track[] TRACKS = {
            new Track(1, 1, 1, 2, 3), new Track(2, 4, 5, 15, 25, 35),
            new Track(3, 8, 1, 2, 3), new Track(4, 11, 1, 2, 3),
            new Track(5, 14, 4, 8, 12), new Track(6, 17, 100, 400, 800),
            new Track(7, 20, 2, 4, 6), new Track(8, 23, 5, 10, 15),
            new Track(9, 26, 1), new Track(10, 27, 1), new Track(11, 30, 1),
            new Track(12, 31, 1), new Track(13, 32, 1), new Track(14, 33, 1),
            new Track(15, 34, 1), new Track(16, 36, 1), new Track(17, 37, 1),
            new Track(18, 38, 1), new Track(19, 39, 1), new Track(35, 40, 8, 16, 24),
            new Track(36, 43, 10, 20, 30), new Track(20, 46, 5, 10, 15),
            new Track(21, 49, 1, 3, 5), new Track(22, 52, 1, 3, 5),
            new Track(23, 55, 1, 3, 5), new Track(24, 58, 1), new Track(25, 59, 1),
            new Track(26, 60, 1, 2, 3, 5), new Track(27, 64, 1),
            new Track(28, 65, 1, 3, 5), new Track(29, 68, 5, 10, 15, 20, 25),
            new Track(30, 73, 5, 10, 15), new Track(31, 76, 1, 3, 5),
            new Track(32, 79, 100, 150, 200), new Track(33, 82, 10, 20, 30, 40),
            new Track(34, 86, 1, 3, 5)
    };

    private PeachTasks() {}

    private static Map<String, Object> payload(Map<String, Object> response) {
        return map(response.containsKey("payloadTask") ? response.get("payloadTask")
                : map(response.get("data")).get("payloadTask"));
    }

    static void claim(BatchOps ops) {
        var state = payload(ops.send("legion_getpayloadtask", Map.of()));
        if (!(state.get("taskMap") instanceof Map<?, ?>)) ops.skip("蟠桃园未开放或无任务信息");
        var ready = new LinkedHashSet<Integer>();
        for (var row : map(state.get("taskMap")).values()) {
            var item = map(row);
            Integer type = positiveIntOrNull(item.get("typ"));
            Integer progress = integralIntOrNull(item.get("progress"));
            Integer claimed = integralIntOrNull(item.get("claimedProgress"));
            if (type == null || progress == null || claimed == null || claimed < 0) continue;
            for (Track track : TRACKS) {
                if (track.type != type) continue;
                for (int i = 0; i < track.thresholds.length; i++) {
                    int threshold = track.thresholds[i];
                    if (claimed < threshold && threshold <= progress) ready.add(track.startId + i);
                }
            }
        }
        for (int taskId : ready) {
            var result = ops.send("legion_claimpayloadtask", Map.of("taskId", taskId));
            if (payload(result).isEmpty() && !ActivityActions.hasRewards(result)) {
                throw new StepUnknownResultException("蟠桃园领奖未收到确认");
            }
        }
        if (!ready.isEmpty()) state = payload(ops.send("legion_getpayloadtask", Map.of()));
        int groups = 0;
        if (state.get("progressMap") instanceof Map<?, ?> claimed) {
            for (int group = 1; group <= 2; group++) {
                int points = number(state.get(group == 1 ? "legionPoint" : "selfPoint"));
                int received = number(lookup(claimed, group));
                if (received >= 0 && received < 25 && points > received) {
                    ops.send("legion_claimpayloadtaskprogress", Map.of("taskGroup", group));
                    groups++;
                }
            }
        }
        if (ready.isEmpty() && groups == 0) ops.skip("蟠桃园无可领奖励");
        ops.log("INFO", "蟠桃园任务 " + ready.size() + " 项，积分领取 " + groups + " 组");
    }

    private static int number(Object value) {
        Integer n = integralIntOrNull(value);
        return n == null ? -1 : n;
    }
}
