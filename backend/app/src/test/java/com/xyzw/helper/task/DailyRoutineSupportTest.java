package com.xyzw.helper.task;

import com.xyzw.helper.integration.game.OfficialGameConfig;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 覆盖阵容 BFS、日常三态/奖励阈值、竞技场目标与时间窗、BOSS 日期映射等纯函数。 */
class DailyRoutineSupportTest {

    @Test
    void normalizesPresetTeamInfoAcrossVariantsWrappersAndInvalidValues() {
        Map<String, Object> nested = Map.of(
                "presetTeamInfo", Map.of(
                        "useTeamId", 3,
                        "presetTeamInfo", Map.of(
                                "1", Map.of("teamInfo", Map.of()),
                                "3", Map.of("teamInfo", Map.of())
                        )));
        var normalized = PresetTeamInfoNormalizer.normalize(nested);
        assertEquals(3, normalized.useTeamId());
        assertEquals(java.util.Set.of("1", "3"), new HashSet<>(normalized.teams().keySet()));

        assertNull(PresetTeamInfoNormalizer.findUseTeamId(Map.of(
                "presetTeamInfo", Map.of("1", Map.of("teamId", 1)))));
        assertEquals(2, PresetTeamInfoNormalizer.findUseTeamId(
                Map.of("presetTeamInfo", Map.of("used_team_id", "2"))));
        assertEquals(4, PresetTeamInfoNormalizer.findUseTeamId(
                Map.of("current-team-id", 4L)));
        assertEquals(5, PresetTeamInfoNormalizer.findUseTeamId(
                Map.of("selectedTeamId", 5.0)));
        assertEquals(6, PresetTeamInfoNormalizer.findUseTeamId(
                List.of(Map.of("presetTeamInfo", Map.of("use_team_id", "6")))));

        Object wrapped = Map.of("presetTeamInfo", Map.of("useTeamId", 7));
        for (int i = 0; i < 8; i++) {
            wrapped = Map.of(i % 2 == 0 ? "rawData" : "_rawData", wrapped);
        }
        assertEquals(7, PresetTeamInfoNormalizer.findUseTeamId(wrapped));

        for (Object invalid : List.of(0, -1, "abc", 1.5, true, Map.of())) {
            assertNull(PresetTeamInfoNormalizer.findUseTeamId(
                    Map.of("presetTeamInfo", Map.of("useTeamId", invalid))), "invalid=" + invalid);
        }
        assertNull(PresetTeamInfoNormalizer.findUseTeamId(null));
    }

    @Test
    void decodesDailyProgressIntoPendingClaimableAndClaimedStates() {
        OfficialGameConfig config = new OfficialGameConfig(
                List.of(
                        new OfficialGameConfig.TaskDefinition(101, 2, 1),
                        new OfficialGameConfig.TaskDefinition(106, 6, 3),
                        new OfficialGameConfig.TaskDefinition(113, 13, 1),
                        new OfficialGameConfig.TaskDefinition(114, 14, 2)
                ),
                List.of(
                        new OfficialGameConfig.RewardDefinition(1, 20),
                        new OfficialGameConfig.RewardDefinition(2, 40)
                ),
                List.of(new OfficialGameConfig.RewardDefinition(1, 60)),
                0L
        );
        Map<String, Object> complete = new LinkedHashMap<>();
        complete.put("2", -1);
        complete.put("6", 1);
        complete.put("13", 1);
        Map<String, Object> dailyTask = new LinkedHashMap<>();
        dailyTask.put("dailyTime", 1_766_000_000L);
        dailyTask.put("complete", complete);
        dailyTask.put("dailyPoint", 40);
        dailyTask.put("dailyReward", Map.of("1", true, "2", false));
        dailyTask.put("weekPoint", 60);
        dailyTask.put("weekReward", Map.of("1", true));
        Map<String, Object> role = Map.of("dailyTask", dailyTask);

        DailyRoutineState.Snapshot snapshot = DailyRoutineState.decode(role, config);
        assertEquals(DailyRoutineState.Status.CLAIMED, snapshot.task(2).status());
        assertEquals(0, snapshot.task(2).remaining());
        assertEquals(DailyRoutineState.Status.PENDING, snapshot.task(6).status());
        assertEquals(2, snapshot.task(6).remaining());
        assertEquals(DailyRoutineState.Status.CLAIMABLE, snapshot.task(13).status());
        assertEquals(0, snapshot.task(13).remaining());
        assertEquals(DailyRoutineState.Status.PENDING, snapshot.task(14).status());
        assertEquals(2, snapshot.task(14).remaining());
        assertEquals(List.of(2), DailyRoutineState.claimableRewardIds(role, config.dailyRewards(), false));
        assertEquals(List.of(), DailyRoutineState.claimableRewardIds(role, config.weeklyRewards(), true));

        Map<String, Object> badComplete = new LinkedHashMap<>(complete);
        badComplete.put("6", -2);
        assertThrows(DailyRoutineState.InvalidServerStateException.class,
                () -> DailyRoutineState.decode(Map.of("dailyTask", Map.of(
                        "dailyTime", 1_766_000_000L, "complete", badComplete)), config));
        badComplete.put("6", null);
        assertThrows(DailyRoutineState.InvalidServerStateException.class,
                () -> DailyRoutineState.decode(Map.of("dailyTask", Map.of(
                        "dailyTime", 1_766_000_000L, "complete", badComplete)), config));
        assertEquals(0, DailyRoutineState.arenaTicketCount(Map.of()));
        assertEquals(3, DailyRoutineState.arenaTicketCount(Map.of(
                "items", Map.of("1007", Map.of("quantity", 3)))));
        assertThrows(DailyRoutineState.InvalidServerStateException.class,
                () -> DailyRoutineState.arenaTicketCount(Map.of(
                        "items", Map.of("1007", Map.of("quantity", -1)))));

        Map<String, Object> badClaimed = new LinkedHashMap<>(dailyTask);
        badClaimed.put("dailyReward", Map.of("1", "yes"));
        assertThrows(DailyRoutineState.InvalidServerStateException.class,
                () -> DailyRoutineState.claimableRewardIds(
                        Map.of("dailyTask", badClaimed), config.dailyRewards(), false));
    }

    @Test
    void validatesOfficialConfigProjectionAndThresholds() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("DailyTaskConf", Map.of(
                "a", Map.of("id", 101, "completeCondition", 2, "completeValue", 1)));
        raw.put("DayLimitConf", Map.of("a", Map.of("id", 1, "limit", 20)));
        raw.put("WeekLimitConf", Map.of("a", Map.of("id", 1, "limit", 60)));
        raw.put("ConstantConf", Map.of("stayRewardTime", 1800));
        raw.put("role", Map.of("shouldNeverBeCached", true));
        OfficialGameConfig config = OfficialGameConfig.fromMap(raw);
        assertEquals(1, config.tasks().size());
        assertEquals(1_800_000L, config.hangUpClaimIntervalMs());
        assertFalse(config.toString().contains("shouldNeverBeCached"));

        Map<String, Object> duplicate = new LinkedHashMap<>(raw);
        duplicate.put("DailyTaskConf", Map.of(
                "a", Map.of("id", 101, "completeCondition", 2, "completeValue", 1),
                "b", Map.of("id", 101, "completeCondition", 3, "completeValue", 1)));
        assertThrows(OfficialGameConfig.InvalidOfficialConfigException.class,
                () -> OfficialGameConfig.fromMap(duplicate));
        assertThrows(OfficialGameConfig.InvalidOfficialConfigException.class,
                () -> OfficialGameConfig.fromMap(Map.of("DailyTaskConf", Map.of())));
    }

    @Test
    void checksArenaWindowAtUtcPlus8Boundaries() {
        ZoneOffset zone = ZoneOffset.ofHours(8);
        assertFalse(DailyBossAndArenaSupport.isArenaOpen(at(2026, 12, 18, 5, 59, zone)));
        assertTrue(DailyBossAndArenaSupport.isArenaOpen(at(2026, 12, 18, 6, 0, zone)));
        assertTrue(DailyBossAndArenaSupport.isArenaOpen(at(2026, 12, 18, 21, 59, zone)));
        assertFalse(DailyBossAndArenaSupport.isArenaOpen(at(2026, 12, 18, 22, 0, zone)));
        assertFalse(DailyBossAndArenaSupport.isArenaOpen(0L));
    }

    @Test
    void extractsArenaTargetFromAllSupportedShapes() {
        assertEquals(7001L, DailyBossAndArenaSupport.pickArenaTargetId(
                Map.of("rankList", List.of(Map.of("roleId", "7001", "id", 7002)))));
        assertEquals(7002L, DailyBossAndArenaSupport.pickArenaTargetId(
                Map.of("roleList", List.of(Map.of("id", 7002)))));
        assertEquals(7003L, DailyBossAndArenaSupport.pickArenaTargetId(
                Map.of("targets", List.of(Map.of("targetId", 7003)))));
        assertEquals(7004L, DailyBossAndArenaSupport.pickArenaTargetId(
                Map.of("targetList", List.of(Map.of("targetId", "7004")))));
        assertEquals(7005L, DailyBossAndArenaSupport.pickArenaTargetId(
                Map.of("list", List.of(Map.of("id", 7005L)))));
        assertEquals(7006L, DailyBossAndArenaSupport.pickArenaTargetId(
                List.of(Map.of("id", 7006))));
        assertNull(DailyBossAndArenaSupport.pickArenaTargetId(Map.of("rankList", List.of(Map.of("id", 0)))));
        assertNull(DailyBossAndArenaSupport.pickArenaTargetId(null));
    }

    @Test
    void mapsDailyBossByServerDailyTimeAndResetsLegionCountAcrossBoundary() {
        long sundayLocal = OffsetDateTime.of(2026, 12, 20, 0, 0, 0, 0,
                ZoneOffset.ofHours(8)).toEpochSecond();
        int[] expected = {9904, 9905, 9901, 9902, 9903, 9904, 9905};
        for (int day = 0; day < expected.length; day++) {
            assertEquals(expected[day], DailyBossAndArenaSupport.todayBossId(sundayLocal + day * 86400L));
        }

        long dailyTime = 1_766_000_000L;
        Map<String, Object> roleSameDay = Map.of(
                "dailyTask", Map.of("dailyTime", dailyTime),
                "statistics", Map.of("legion:boss", 2),
                "statisticsTime", Map.of("legion:boss", dailyTime + 100));
        assertEquals(0, DailyBossAndArenaSupport.legionBossRemaining(roleSameDay, 2));

        Map<String, Object> roleBeforeBoundary = Map.of(
                "dailyTask", Map.of("dailyTime", dailyTime),
                "statistics", Map.of("legion:boss", 2),
                "statisticsTime", Map.of("legion:boss", dailyTime - 1));
        assertEquals(2, DailyBossAndArenaSupport.legionBossRemaining(roleBeforeBoundary, 2));
        assertEquals(4, DailyBossAndArenaSupport.legionBossRemaining(roleBeforeBoundary, 4));

        Map<String, Object> roleMissingTime = Map.of(
                "dailyTask", Map.of("dailyTime", dailyTime),
                "statistics", Map.of("legion:boss", 3));
        assertEquals(2, DailyBossAndArenaSupport.legionBossRemaining(roleMissingTime, 2));

        Map<String, Object> roleBadCount = Map.of(
                "dailyTask", Map.of("dailyTime", dailyTime),
                "statistics", Map.of("legion:boss", -1),
                "statisticsTime", Map.of("legion:boss", dailyTime + 1));
        assertThrows(DailyRoutineState.InvalidServerStateException.class,
                () -> DailyBossAndArenaSupport.legionBossRemaining(roleBadCount, 2));
    }

    private static long at(int year, int month, int day, int hour, int minute, ZoneOffset zone) {
        return OffsetDateTime.of(year, month, day, hour, minute, 0, 0, zone)
                .toInstant().toEpochMilli();
    }
}
