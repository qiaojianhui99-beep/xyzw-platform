package com.xyzw.helper.task;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** P7-2B 纯函数：黑市清单、兑换码、怪异塔/合并、营地目标与模板 kind 注册。 */
class BatchActionSupportTest {

    @Test
    void normalizesBlackMarketListsDeduplicatesSortsAndComparesWireFields() {
        List<Map<String, Object>> raw = List.of(
                Map.of("itemId", "2002", "discount", 12, "note", "not-sent"),
                Map.of("itemId", 1012),
                Map.of("itemId", 2003, "discount", 0),
                Map.of("itemId", 2002, "discount", 4)
        );
        List<BlackMarketSupport.PurchaseItem> normalized = BlackMarketSupport.normalizeTarget(raw);
        assertEquals(List.of(
                new BlackMarketSupport.PurchaseItem(1012, 7),
                new BlackMarketSupport.PurchaseItem(2002, 4),
                new BlackMarketSupport.PurchaseItem(2003, 1)
        ), normalized);

        List<Map<String, Object>> wire = BlackMarketSupport.toWireList(normalized);
        assertTrue(wire.stream().allMatch(row -> row.keySet().equals(java.util.Set.of("itemId", "discount"))));

        List<BlackMarketSupport.PurchaseItem> server = BlackMarketSupport.normalizeServerList(List.of(
                Map.of("itemId", 2003, "discount", 1, "note", "ignored"),
                Map.of("itemId", 1012, "discount", 7),
                Map.of("itemId", 2002, "discount", 4)
        ));
        assertTrue(BlackMarketSupport.sameList(normalized, server));
        assertFalse(BlackMarketSupport.sameList(normalized, List.of(
                new BlackMarketSupport.PurchaseItem(1012, 8),
                new BlackMarketSupport.PurchaseItem(2002, 4),
                new BlackMarketSupport.PurchaseItem(2003, 1)
        )));
        assertEquals(4, BlackMarketSupport.defaultPurchaseList().size());
        assertThrows(StepExecutionException.class, () -> BlackMarketSupport.normalizeTarget(List.of()));
        assertThrows(StepExecutionException.class,
                () -> BlackMarketSupport.normalizeTarget(List.of(Map.of("itemId", 0))));
    }

    @Test
    void normalizesRedeemCodesMasksSecretsAndReadsRedeemedStatistics() {
        assertEquals(List.of("A1", "B2", "C3"),
                RedeemCodeSupport.normalize(" A1, B2，A1; C3  "));
        assertEquals(List.of("X1", "Y2"),
                RedeemCodeSupport.normalize(List.of(" X1 ", "", "Y2", "X1")));
        assertTrue(RedeemCodeSupport.normalize(null).isEmpty());
        assertTrue(RedeemCodeSupport.normalize(" , ； ").isEmpty());

        assertEquals("***", RedeemCodeSupport.mask("AB"));
        assertEquals("A***D", RedeemCodeSupport.mask("ABCD"));
        assertEquals("AB***YZ", RedeemCodeSupport.mask("ABCDE-FXYZ"));
        String full = "SUPER-SECRET-CODE";
        String masked = RedeemCodeSupport.mask(full);
        assertFalse(masked.contains(full));
        assertTrue(masked.startsWith("SU") && masked.endsWith("DE"));

        Map<String, Object> role = Map.of("statistics", Map.of(
                "cdk:USED_0", 1,
                "cdk:FALSE_0", false,
                "cdk:ZERO_0", 0
        ));
        assertTrue(RedeemCodeSupport.isRedeemed(role, "USED"));
        assertFalse(RedeemCodeSupport.isRedeemed(role, "FALSE"));
        assertFalse(RedeemCodeSupport.isRedeemed(role, "ZERO"));
        assertFalse(RedeemCodeSupport.isRedeemed(role, "MISSING"));
    }

    @Test
    void parsesWeirdTowerStateMergePairsAndCampBattleTeam() {
        Map<String, Object> evoBody = Map.of("evoTower", Map.of(
                "energy", 3,
                "towerId", 25,
                "rewardTowerId", 1,
                "taskClaimMap", Map.of("261218", Map.of("1", false, "2", true))
        ));
        BatchActionSupport.EvoTowerState evo = BatchActionSupport.parseEvoTowerState(evoBody);
        assertEquals(3, evo.energy());
        assertEquals(1, evo.pendingChapterRewards());
        assertFalse(evo.taskClaimed("261218", 1));
        assertTrue(evo.taskClaimed("261218", 2));

        long local = OffsetDateTime.of(2026, 12, 18, 10, 0, 0, 0,
                ZoneOffset.ofHours(8)).toInstant().toEpochMilli();
        assertEquals("261218", BatchActionSupport.serverDateKey(local));

        Map<String, Object> gridMap = new LinkedHashMap<>();
        gridMap.put("1", Map.of("2", Map.of("gridConfId", 0, "gridItemId", 10, "isLock", false)));
        gridMap.put("0", Map.of(
                "0", Map.of("gridConfId", 0, "gridItemId", 10, "isLock", false),
                "1", Map.of("gridConfId", 0, "gridItemId", 10, "isLock", true),
                "2", Map.of("gridConfId", 1, "gridItemId", 10, "isLock", false),
                "3", Map.of("gridConfId", 0, "gridItemId", 11, "isLock", false)
        ));
        BatchActionSupport.MergeBoxState merge = BatchActionSupport.parseMergeBoxState(Map.of("mergeBox", Map.of(
                "taskMap", Map.of("251212207", 1, "251212208", 0),
                "taskClaimMap", Map.of("251212207", true),
                "gridMap", gridMap
        )));
        assertFalse(merge.autoMergeEnabled());
        assertEquals(List.of(), merge.pendingMergeTasks());
        assertEquals(1, merge.mergePairs().size());
        BatchActionSupport.GridPair pair = merge.mergePairs().get(0);
        assertEquals(new BatchActionSupport.GridPosition(0, 0), pair.source());
        assertEquals(new BatchActionSupport.GridPosition(1, 2), pair.target());

        BatchActionSupport.MergeBoxState autoMerge = BatchActionSupport.parseMergeBoxState(Map.of("mergeBox", Map.of(
                "taskMap", Map.of("251212208", 1),
                "taskClaimMap", Map.of()
        )));
        assertTrue(autoMerge.autoMergeEnabled());

        Map<String, Object> preset = Map.of("presetTeamInfo", Map.of(
                "useTeamId", 1,
                "presetTeamInfo", Map.of(
                        "1", Map.of("teamInfo", Map.of("1", Map.of("heroId", 101))),
                        "2", Map.of("teamInfo", Map.of(
                                "2", Map.of("heroId", 202),
                                "1", Map.of("id", 201)
                        ))
                )
        ));
        Map<String, Object> team = BatchActionSupport.extractBattleTeam(preset, 2);
        assertEquals(List.of("1", "2"), List.copyOf(team.keySet()));
        assertEquals(201L, ((Number) team.get("1")).longValue());
        assertEquals(202L, ((Number) team.get("2")).longValue());
        assertTrue(BatchActionSupport.extractBattleTeam(preset, 6).isEmpty());
    }

    @Test
    void parsesBossTowerRangesAndCampTargetsTaskClaims() {
        assertTrue(BatchActionSupport.bossTowerRangeAllows("auto", 1));
        assertTrue(BatchActionSupport.bossTowerRangeAllows("auto", 5));
        assertFalse(BatchActionSupport.bossTowerRangeAllows("auto", 6));
        assertTrue(BatchActionSupport.bossTowerRangeAllows("1-3", 3));
        assertFalse(BatchActionSupport.bossTowerRangeAllows("1-3", 4));
        assertTrue(BatchActionSupport.bossTowerRangeAllows("4-5", 4));
        assertFalse(BatchActionSupport.bossTowerRangeAllows("4-5", 3));
        assertEquals("auto", BatchActionSupport.parseBossTowerRange(null));
        assertThrows(StepExecutionException.class, () -> BatchActionSupport.parseBossTowerRange("6-9"));

        Map<String, Object> clubBody = Map.of(
                "siege", Map.of(
                        "attackMap", Map.of("261218", Map.of("attackCnt", 8)),
                        "taskProgress", Map.of("1", 1, "2", 0, "3", 1, "4", 3),
                        "taskClaimedMap", Map.of("1", true, "3", false)
                ),
                "club", Map.of("oppoMap", Map.of(
                        "10", Map.of("defenders", Map.of(
                                "1", Map.of("roleId", 500, "challengeCnt", 1, "failCnt", 2, "defeated", false),
                                "2", Map.of("roleId", 501, "defeated", true)
                        )),
                        "2", Map.of("defenders", Map.of(
                                "5", Map.of("roleId", 502, "challengeCnt", 3, "failCnt", 1)
                        ))
                ))
        );
        assertEquals(8, BatchActionSupport.campAttackCount(clubBody, "261218"));
        List<BatchActionSupport.CampTarget> targets = BatchActionSupport.collectCampTargets(clubBody);
        assertEquals(List.of(502L, 500L), targets.stream().map(BatchActionSupport.CampTarget::roleId).toList());
        assertEquals(List.of(5L, 1L), targets.stream().map(BatchActionSupport.CampTarget::nodeId).toList());
        assertEquals(2, targets.get(0).oppoKey());
        assertEquals(10, targets.get(1).oppoKey());
        BatchActionSupport.CampTaskClaimState claims = BatchActionSupport.campTaskClaims(clubBody);
        assertTrue(claims.available());
        assertEquals(List.of(3, 4), claims.claimableConfIds());
        assertFalse(BatchActionSupport.campTaskClaims(Map.of("siege", Map.of())).available());
        assertTrue(BatchActionSupport.battleWonByCurHp(Map.of(
                "battleData", Map.of("result", Map.of("accept", Map.of("ext", Map.of("curHP", 0)))))));
        assertFalse(BatchActionSupport.battleWonByCurHp(Map.of(
                "battleData", Map.of("result", Map.of("accept", Map.of("ext", Map.of("curHP", 12)))))));
    }

    @Test
    void stepPlannerRecognizesAllNineBatchActionKinds() {
        JsonMapper mapper = JsonMapper.builder().build();
        List<String> kinds = List.of(
                "climb_tower", "climb_weird_tower", "batch_fish", "batch_recruit",
                "black_market_sync", "redeem_codes", "boss_tower", "camp_challenge", "legacy_claim"
        );
        for (String kind : kinds) {
            List<StepDefinition> plan = StepPlanner.plan(kind, "{}", mapper);
            assertEquals(1, plan.size(), kind);
            assertEquals("game_action", plan.get(0).type(), kind);
            assertEquals(kind, plan.get(0).action(), kind);
        }
    }
}
