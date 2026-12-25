package com.xyzw.helper.task;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.xyzw.helper.task.ResourceActions.execute;
import static com.xyzw.helper.task.ResourceActions.validate;
import static org.junit.jupiter.api.Assertions.*;

final class ResourceActionsTest {
    private static final long TIME = Instant.parse("2026-12-31T04:00:00Z").toEpochMilli();

    private static class Fake implements BatchOps {
        Map<String, Object> role = Map.of();
        final List<String> commands = new ArrayList<>();
        final List<Map<String, Object>> args = new ArrayList<>();
        int fishCount;
        int arenaCount;
        int arenaTeam;
        long now = TIME;

        @Override public Map<String, Object> send(String cmd, Map<String, Object> params) {
            commands.add(cmd);
            args.add(params);
            return response(cmd);
        }
        Map<String, Object> response(String cmd) { return Map.of(); }
        @Override public Map<String, Object> role() { return role; }
        @Override public long serverTime() { return now; }
        @Override public void log(String level, String message) {}
        @Override public void sleep(long ms) {}
        @Override public void formation(int id, String label, Runnable work) { work.run(); }
        @Override public void fish(int count, int type, boolean exchange) {
            assertEquals(1, type);
            assertFalse(exchange);
            fishCount += count;
        }
        @Override public void arena(int count, int team) { arenaCount += count; arenaTeam = team; }
    }

    private static Map<String, Object> item(int n) { return Map.of("quantity", n); }

    @Test void manualActionsRejectMissingConfirmationAndUnrecognizedParametersBeforeContactingGame() {
        Fake game = new Fake();
        ResourceActions.MANUAL_ONLY.forEach(action ->
                assertThrows(StepExecutionException.class, () -> execute(action, Map.of(), game)));
        assertThrows(StepExecutionException.class, () -> execute("legacy_gift",
                Map.of("recipientId", 1, "quantity", 2, "confirmed", true, "password", "discard"), game));
        assertThrows(StepExecutionException.class, () -> execute("weird_use_items", Map.of("count", 1.5), game));
        assertThrows(StepExecutionException.class, () -> execute("month_fish", Map.of("limit", 321), game));
        assertThrows(StepExecutionException.class, () -> execute("legion_buy_skin",
                Map.of("confirmed", true, "count", 3, "maxUnitPrice", 0), game));
        assertThrows(StepExecutionException.class, () -> validate("unsupported", Map.of()));
        assertTrue(game.commands.isEmpty());
    }

    @Test void boxPlannerHonorsReserveAndUsesFewestBoxesEvenWhenLargestDoesNotFit() {
        var role = Map.<String, Object>of("items", Map.of(2001, item(200), 2003, item(4), 2004, item(1)));
        assertEquals(Map.of(2003, 3), ResourceActions.boxPlan(role, 60, 3));
        assertEquals(Map.of(2004, 1, 2003, 1), ResourceActions.boxPlan(role, 70, 2));
        assertTrue(ResourceActions.boxPlan(role, 60, 2).isEmpty());
        assertTrue(ResourceActions.boxPlan(role, 51, 20).isEmpty());
        assertEquals(Map.of(2001, 10), ResourceActions.boxPlan(Map.of("items", Map.of("2001", item(210))), 10, 10));
    }

    @Test void openOnlyThePlannedBoxesInBatchesOfTenAndNeverClaimPoints() {
        Fake game = new Fake();
        game.role = Map.of("items", Map.of("2001", item(230)));
        execute("open_box_points", Map.of("targetPoints", 24, "maxBoxes", 24), game);
        assertEquals(List.of("item_openbox", "item_openbox", "item_openbox"), game.commands);
        assertEquals(List.of(10, 10, 4), game.args.stream().map(p -> p.get("number")).toList());
        assertThrows(ActionSkipped.class, () -> execute("open_box_points",
                Map.of("targetPoints", 31, "maxBoxes", 31), game));
        assertEquals(3, game.commands.size());
    }

    @Test void rewardCommandsDoNotConsumeBoxesOrUpgradeHeroes() {
        Fake game = new Fake();
        execute("box_point_claim", Map.of(), game);
        execute("book_reward_claim", Map.of(), game);
        assertEquals(List.of("item_batchclaimboxpointreward", "book_claimpointreward"), game.commands);
    }

    @Test void itemUseIsLimitedByStockAndDoesNotMergeOrFight() {
        Fake game = new Fake() {
            @Override Map<String, Object> response(String cmd) {
                return switch (cmd) {
                    case "evotower_getinfo" -> Map.of("evoTower", Map.of("lotteryLeftCnt", 2));
                    case "mergebox_getinfo" -> Map.of("mergeBox", Map.of("costTotalCnt", 1));
                    default -> Map.of();
                };
            }
        };
        execute("weird_use_items", Map.of("count", 50), game);
        assertEquals(List.of("evotower_getinfo", "mergebox_getinfo", "mergebox_openbox", "mergebox_openbox"), game.commands);
        assertEquals(Map.of("gridX", 4, "gridY", 5), game.args.get(2).get("pos"));
        assertEquals(Map.of("gridX", 7, "gridY", 3), game.args.get(3).get("pos"));
    }

    @Test void skipMembersAndNeverLeaveClubOrApplyToAnotherTarget() {
        Fake game = new Fake() {
            @Override Map<String, Object> response(String cmd) { return Map.of("legionInfo", Map.of("id", 44)); }
        };
        Map<String, Object> p = Map.of("confirmed", true, "legionId", 44);
        game.role = Map.of("legionId", 7);
        assertThrows(ActionSkipped.class, () -> execute("legion_apply", p, game));
        assertTrue(game.commands.isEmpty());
        game.role = Map.of("legionId", 0);
        assertThrows(StepExecutionException.class, () -> execute("legion_apply",
                Map.of("confirmed", true, "legionId", 45), game));
        execute("legion_apply", p, game);
        assertEquals(List.of("legion_getinfobyid", "legion_getinfobyid", "legion_applyjoin"), game.commands);
        assertEquals(Map.of("legionId", 44L), game.args.getLast());
    }

    @Test void upgradesRespectLocksAndAreSingleStep() {
        Fake game = new Fake();
        Map<String, Object> p = Map.of("confirmed", true, "heroId", 101);
        game.role = Map.of("heroes", Map.of("101", Map.of("locked", 1)));
        assertThrows(ActionSkipped.class, () -> execute("hero_upgrade", p, game));
        game.role = Map.of("heroes", Map.of("101", Map.of("locked", 0)));
        execute("hero_upgrade", p, game);
        execute("book_upgrade", p, game);
        assertEquals(List.of("hero_heroupgradestar", "book_upgrade"), game.commands);
        assertEquals(Map.of("heroId", 101), game.args.getFirst());
    }

    private static Map<String, Object> quote(int balance, int unitPrice) {
        return Map.of("saltIngot", balance, "legionStore", Map.of("goods", Map.of("1", Map.of(
                "name", "皮肤币", "id", 1, "currency", "盐锭", "remaining", 5, "unitPrice", unitPrice))));
    }

    @Test void purchaseRequiresMatchingPriceAndChecksEachDebitBeforeNextPurchase() {
        Map<String, Object> p = Map.of("confirmed", true, "count", 2, "maxUnitPrice", 6);
        Fake game = new Fake();
        assertThrows(StepExecutionException.class, () -> execute("legion_buy_skin", p, game));
        game.role = quote(30, 7);
        assertThrows(StepExecutionException.class, () -> execute("legion_buy_skin", p, game));
        game.role = quote(11, 6);
        assertThrows(ActionSkipped.class, () -> execute("legion_buy_skin", p, game));
        assertTrue(game.commands.isEmpty());
        game.role = quote(12, 6);
        assertThrows(StepUnknownResultException.class, () -> execute("legion_buy_skin", p, game));
        assertEquals(List.of("legion_storebuygoods"), game.commands);
        Fake changing = new Fake() {
            @Override public Map<String, Object> role() {
                return commands.isEmpty() ? quote(22, 6) : quote(16, 8);
            }
        };
        assertThrows(StepExecutionException.class, () -> execute("legion_buy_skin", p, changing));
        assertEquals(1, changing.commands.size());
    }

    @Test void giftRequiresCorrectRecipientStockAndRecentGameVerificationAndNeverReplays() {
        Map<String, Object> p = Map.of("confirmed", true, "recipientId", 88, "quantity", 2);
        Fake game = new Fake() {
            @Override Map<String, Object> response(String cmd) {
                return Map.of("roleInfo", Map.of("roleId", 88));
            }
        };
        game.role = Map.of("id", 88);
        assertThrows(ActionSkipped.class, () -> execute("legacy_gift", p, game));
        game.role = Map.of("id", 18, "items", Map.of(37007, item(2)));
        assertThrows(StepExecutionException.class, () -> execute("legacy_gift", p, game));
        assertFalse(game.commands.contains("legacy_sendgift"));
        game.role = Map.of("id", 18, "items", Map.of(37007, item(2)), "statistics", Map.of("que:wh:tm", TIME / 1000));
        assertThrows(StepUnknownResultException.class, () -> execute("legacy_gift", p, game));
        assertEquals(1, game.commands.stream().filter("legacy_sendgift"::equals).count());
        assertEquals(Map.of("itemCnt", 2, "targetId", 88L, "legacyUIds", List.of()), game.args.getLast());
    }

    @Test void topUpsAreBoundedByMonthlyGapAndPerRunLimit() {
        Fake game = new Fake() {
            @Override Map<String, Object> response(String cmd) {
                assertEquals("activity_get", cmd);
                return Map.of("activity", Map.of("myMonthInfo", Map.of(2, Map.of("num", 317 + fishCount)),
                        "myArenaInfo", Map.of("num", 234 + arenaCount)));
            }
        };
        game.role = Map.of("items", Map.of("1011", item(100), "1007", item(100)));
        execute("month_fish", Map.of("limit", 20), game);
        assertEquals(3, game.fishCount);
        assertThrows(ActionSkipped.class, () -> execute("month_fish", Map.of("limit", 20), game));
        execute("month_arena", Map.of("limit", 3, "formationId", 4), game);
        assertEquals(3, game.arenaCount);
        assertEquals(4, game.arenaTeam);
    }

    @Test void missingOrUnchangedProgressIsNeverTreatedAsZeroOrRetried() {
        Fake missing = new Fake();
        assertThrows(StepExecutionException.class, () -> execute("month_fish", Map.of("limit", 30), missing));
        assertEquals(0, missing.fishCount);
        Fake stalled = new Fake() {
            @Override Map<String, Object> response(String cmd) {
                return Map.of("myMonthInfo", Map.of("2", Map.of("num", 50)));
            }
        };
        stalled.role = Map.of("items", Map.of("1011", item(100)));
        assertThrows(StepUnknownResultException.class, () -> execute("month_fish", Map.of("limit", 40), stalled));
        assertEquals(10, stalled.fishCount);
    }
}
