package com.xyzw.helper.task;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ActivityActionsTest {
    private static class Fake implements BatchOps {
        final List<String> commands = new ArrayList<>();
        final List<Map<String, Object>> arguments = new ArrayList<>();
        final Deque<Map<String, Object>> replies = new ArrayDeque<>();
        final List<String> logs = new ArrayList<>();
        Map<String, Object> role = Map.of();
        long time = Instant.parse("2026-12-27T03:00:00Z").toEpochMilli();

        @Override public Map<String, Object> send(String command, Map<String, Object> params) {
            commands.add(command);
            arguments.add(params);
            return replies.remove();
        }
        @Override public long serverTime() { return time; }
        @Override public Map<String, Object> role() { return role; }
        @Override public void log(String level, String message) { logs.add(message); }
        @Override public void sleep(long ms) {}
        @Override public void formation(int id, String label, Runnable action) { fail(); }
        @Override public void arena(int count, int id) { fail(); }
        @Override public void fish(int count, int type, boolean exchange) { fail(); }
    }

    private final Fake ops = new Fake();

    private static Map<String, Object> battle(int hp) {
        return Map.of("battleData", Map.of("result", Map.of("accept", Map.of("ext", Map.of("curHP", hp)))));
    }

    @Test
    void campUsesChosenPresetWithoutSwitchingOrConsumingExtraItems() {
        var team = Map.of("teamInfo", Map.of("0", Map.of("heroId", 125)));
        ops.replies.add(Map.of("presetTeamInfo", Map.of("presetTeamInfo", Map.of("2", team))));
        ops.replies.add(battle(0));
        ActivityActions.execute("camp_pet", Map.of("formationId", 2, "maxChallenges", 3), ops);
        assertEquals(List.of("presetteam_getinfo", "club_attackmonster"), ops.commands);
        assertEquals(false, ops.arguments.get(1).get("useItem"));
    }

    @Test
    void sweepChoosesHighestUnlockedAndCannotExceedAvailableTickets() {
        ops.role = Map.of("genie", Map.of(1, 3, 2, 9), "items", Map.of(1021, Map.of("quantity", 23)));
        ops.replies.add(Map.of("role", Map.of()));
        ops.replies.add(Map.of("role", Map.of()));
        ActivityActions.execute("genie_sweep", Map.of("count", 30), ops);
        assertEquals(List.of(Map.of("genieId", 2, "sweepCnt", 20), Map.of("genieId", 2, "sweepCnt", 3)), ops.arguments);
        assertThrows(StepExecutionException.class, () -> ActivityActions.validate("genie_sweep", Map.of("count", -1)));
    }

    @Test
    void blessingClaimsOnlyCompletedUnclaimedMissionsAndFreePass() {
        var order = Map.of("complete", Map.of(1, 1, 2, 2, 3, 0), "taskClaimed", Map.of(2, true));
        Map<String, Object> data = Map.of("activity", Map.of("warOrderActivityInfo", Map.of(2612251, order)));
        ops.replies.add(data);
        ops.replies.add(data);
        ops.replies.add(Map.of("reward", List.of(1)));
        ops.replies.add(Map.of("reward", List.of(2)));
        ActivityActions.execute("xuanwu_blessing", Map.of(), ops);
        assertEquals(List.of("activity_get", "activity_warorderget", "activity_warordertaskclaim",
                "activity_warorderrewardclaim"), ops.commands);
        assertEquals(1, ops.arguments.get(2).get("missionId"));
    }

    @Test
    void peachFiltersAchievementsAndReadsPointsAgain() {
        var progress = Map.of("typ", 2, "progress", 24, "claimedProgress", 5);
        ops.replies.add(Map.of("payloadTask", Map.of("taskMap", Map.of(2, progress))));
        ops.replies.add(Map.of("reward", List.of(1)));
        ops.replies.add(Map.of("payloadTask", Map.of("progressMap", Map.of(1, 5, 2, 6), "legionPoint", 6, "selfPoint", 6)));
        ops.replies.add(Map.of());
        ActivityActions.execute("peach_claim", Map.of(), ops);
        assertEquals(List.of(Map.of(), Map.of("taskId", 5), Map.of(), Map.of("taskGroup", 1)), ops.arguments);
    }

    @Test
    void dreamClosedDayOrExistingSelectionMakesNoWrite() {
        ops.role = Map.of("dungeon", Map.of("battleTeam", Map.of("0", 107)));
        assertThrows(ActionSkipped.class, () -> ActivityActions.execute("dream_select", Map.of(), ops));
        ops.time = Instant.parse("2026-12-22T11:00:00Z").toEpochMilli();
        ops.role = Map.of("dungeon", Map.of("battleTeam", Map.of()));
        assertThrows(ActionSkipped.class, () -> ActivityActions.execute("dream_select", Map.of(), ops));
        assertTrue(ops.commands.isEmpty());
    }

    @Test
    void dreamShopNeedsPriceAndConfirmationAndChecksBudget() {
        ops.role = Map.of("levelId", 4000, "dungeon", Map.of("merchant", Map.of(1, List.of(5))));
        var unconfirmed = Map.<String, Object>of("itemIndex", 5, "maxPrice", 100);
        var confirmed = Map.<String, Object>of("itemIndex", 5, "maxPrice", 100, "confirmed", true);
        assertThrows(StepExecutionException.class, () -> ActivityActions.execute("dream_shop", unconfirmed, ops));
        assertThrows(ActionSkipped.class, () -> ActivityActions.execute("dream_shop", confirmed, ops));
        var offer = Map.of("index", 5, "price", 101, "currency", "gold");
        ops.role = Map.of("levelId", 4000, "dungeon", Map.of("merchant", Map.of(1, List.of(offer))));
        assertThrows(ActionSkipped.class, () -> ActivityActions.execute("dream_shop", confirmed, ops));
        assertTrue(ops.commands.isEmpty());
        ops.replies.add(Map.of("reward", List.of(1)));
        ActivityActions.execute("dream_shop", Map.of("itemIndex", 5, "maxPrice", 101, "confirmed", true), ops);
        assertEquals(List.of("dungeon_buymerchant"), ops.commands);
        assertEquals(Map.of("pos", 0, "id", 1, "index", 5), ops.arguments.getFirst());
    }

    @Test
    void towerResultWithoutProgressDoesNotRetry() {
        Map<String, Object> state = Map.of("actId", 2612251, "levelRewardMap", Map.of(3001, true));
        ops.replies.add(state);
        ops.replies.add(Map.of());
        ops.replies.add(battle(0));
        ops.replies.add(state);
        assertThrows(StepUnknownResultException.class, () -> ActivityActions.execute("skin_challenge", Map.of(), ops));
        assertEquals(List.of("towers_getinfo", "towers_start", "towers_fight", "towers_getinfo"), ops.commands);
        assertEquals(3, ops.arguments.get(1).get("towerType"));
    }

    @Test
    void retiredActionsCannotRunOrFallBackToMock() {
        var mapper = tools.jackson.databind.json.JsonMapper.builder().build();
        for (String action : List.of("football_preview", "apex_preview", "war_cheer_preview")) {
            assertThrows(StepExecutionException.class, () -> StepPlanner.validateAction(action, Map.of(), true));
            assertThrows(IllegalArgumentException.class, () -> StepPlanner.plan(action, "{}", mapper));
            String steps = """
                    {"steps":[{"type":"game_action","action":"%s"}]}
                    """.formatted(action);
            assertThrows(IllegalArgumentException.class, () -> StepPlanner.plan("batch_daily", steps, mapper));
        }
    }
}
