package com.xyzw.helper.task;

import com.xyzw.helper.integration.game.GameCommandFailedException;
import com.xyzw.helper.integration.game.GameCommandResult;
import com.xyzw.helper.integration.game.GameCommandUncertainException;
import com.xyzw.helper.integration.game.GameErrorCodes;
import com.xyzw.helper.service.TokenExpiryService;
import com.xyzw.helper.integration.game.GameSession;
import com.xyzw.helper.integration.game.GameSessionManager;
import com.xyzw.helper.integration.game.OfficialConfigCache;
import com.xyzw.helper.integration.game.OfficialGameConfig;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 真实游戏业务步骤执行器：
 * - 支持通用单命令（type = game / game_cmd）与高频预设业务动作（type = game_action）；
 * - 日常闭环只以服务器快照为进度真相源，官方配置资源只作为不可变配置缓存；
 * - 凭据仅在 GameSessionManager 内部经 TokenCipher 解密使用，日志只输出账号名、命令名与脱敏摘要；
 * - 遇到 GameCommandUncertainException 立即转抛 StepUnknownResultException（UNKNOWN 不重发）。
 */
@Component
public class GameActionExecutor {

    private static final int MAX_BOX_NUMBER = 1000;
    private static final int MAX_BUY_GOLD_TIMES = 5;
    private static final int MAX_FORMATION_ID = 6;
    private static final int MAX_ARENA_BATTLES = 3;
    private static final int MAX_LEGION_BOSS_TIMES = 4;
    private static final int MAX_DAILY_BOSS_TIMES = 3;
    private static final int ARENA_TASK_CONDITION = 13;
    private static final Set<Integer> HANDLED_DAILY_CONDITIONS = Set.of(2, 3, 4, 5, 6, 7, 12, 13, 14);
    private static final Set<Integer> ARENA_SKIP_CODES = Set.of(4800080, 2100010);
    private static final Set<Integer> LEGION_BOSS_SKIP_CODES = Set.of(2300250, 2300070, 2100010);
    private static final Set<Integer> DAILY_BOSS_SKIP_CODES = Set.of(2300250, 2100010, 7900023);
    private static final Set<Integer> REWARD_SKIP_CODES = Set.of(3500020, 700020);

    private final GameSessionManager sessionManager;
    private final OfficialConfigCache officialConfigCache;
    private final TokenExpiryService tokenExpiryService;

    public GameActionExecutor(GameSessionManager sessionManager, OfficialConfigCache officialConfigCache,
                              TokenExpiryService tokenExpiryService) {
        this.sessionManager = sessionManager;
        this.officialConfigCache = officialConfigCache;
        this.tokenExpiryService = tokenExpiryService;
    }

    public String executeCommandStep(StepContext context, StepDefinition step) {
        String cmd = step.cmd();
        if (cmd == null || cmd.isBlank()) {
            throw new StepExecutionException("game 步骤缺少 cmd");
        }
        List<UUID> targets = requireTargets(context);
        Duration timeout = step.timeoutMs() > 0 ? Duration.ofMillis(step.timeoutMs()) : null;
        int repeat = Math.max(1, step.repeat());
        Set<Integer> allowCodes = step.allowCodes() == null ? Set.of() : step.allowCodes();

        int okCount = 0;
        int skippedCount = 0;
        for (UUID tokenId : targets) {
            context.checkActive();
            GameSessionManager.AccountSession account = acquireAccount(context, tokenId);
            for (int i = 0; i < repeat; i++) {
                context.checkActive();
                CommandOutcome outcome = sendWithHandling(
                        context, account, cmd, step.params(), timeout, allowCodes, false);
                if (outcome.skipped()) {
                    skippedCount++;
                } else {
                    okCount++;
                }
                pauseBetweenCommands(context);
            }
        }
        return "game cmd=" + cmd + " targets=" + targets.size()
                + " ok=" + okCount + (skippedCount > 0 ? " skipped=" + skippedCount : "");
    }

    public String executeActionStep(StepContext context, StepDefinition step) {
        String action = step.action() != null ? step.action() : step.name();
        if (action == null || action.isBlank()) {
            throw new StepExecutionException("game_action 步骤缺少 action");
        }
        String normalized = action.trim().toLowerCase(Locale.ROOT);
        List<UUID> targets = requireTargets(context);
        Map<String, Object> params = step.params() == null ? Map.of() : step.params();
        Duration timeout = step.timeoutMs() > 0 ? Duration.ofMillis(step.timeoutMs()) : null;

        if (context.taskId() != null && StepPlanner.manualOnly(normalized)) {
            throw new StepExecutionException("此功能仅支持手动执行");
        }
        int completedAccounts = 0;
        for (UUID tokenId : targets) {
            context.checkActive();
            GameSessionManager.AccountSession account = acquireAccount(context, tokenId);
            try {
                runPresetForAccount(context, account, normalized, params, timeout);
            } catch (ActionSkipped skipped) {
                if (context.taskId() == null || targets.size() == 1) {
                    context.log("INFO", "[" + account.accountName() + "] " + skipped.getMessage());
                    throw skipped;
                }
                context.log("INFO", "[" + account.accountName() + "] 跳过 " + skipped.getMessage());
                continue;
            }
            completedAccounts++;
        }
        return "game_action=" + normalized + " accounts=" + completedAccounts + "/" + targets.size();
    }

    private void runPresetForAccount(StepContext context,
                                     GameSessionManager.AccountSession account,
                                     String action,
                                     Map<String, Object> params,
                                     Duration timeout) {
        if (ResourceActions.KINDS.contains(action)) {
            ResourceActions.execute(action, params, operations(context, account, timeout));
            return;
        }
        if (ActivityActions.KINDS.contains(action)) {
            ActivityActions.execute(action, params, operations(context, account, timeout));
            return;
        }
        switch (action) {
            case "legion_overview" -> LegionOverview.read(operations(context, account, timeout));
            case "study_quiz" -> StudyQuiz.run(operations(context, account, timeout),
                    boolParam(params, "claimRewards", true));
            case "arena_battle" -> operations(context, account, timeout).arena(
                    strictIntParam(params, "count", 3, 1, 3), strictIntParam(params, "formationId", 1, 1, 6));
            case "weird_free" -> claimWeirdFreeEnergy(context, account, timeout);
            case "weird_merge" -> runWeirdMergeItems(context, account,
                    strictIntParam(params, "maxMergeRounds", 20, 1, 20), timeout);
            case "camp_claim" -> {
                if (claimCampTasks(context, account, timeout) == 0) {
                    throw new ActionSkipped("没有可领的营地任务奖励");
                }
            }
            case "bottle_reset" -> {
                var ops = operations(context, account, timeout);
                ops.send("bottlehelper_stop", Map.of());
                ops.send("bottlehelper_start", Map.of());
                ops.log("INFO", "已重置盐罐计时");
            }
            case "bottle_collect" -> operations(context, account, timeout).send("bottlehelper_claim", Map.of());
            case "push_levels" -> LevelActions.push(operations(context, account, timeout),
                    strictIntParam(params, "maxLevels", 10, 1, 100),
                    strictIntParam(params, "maxRetries", 2, 0, 10));
            case "use_torch" -> LevelActions.torch(operations(context, account, timeout),
                    strictIntParam(params, "itemId", 1008, 1008, 1010),
                    strictIntParam(params, "quantity", 1, 1, 999));
            case "role_sync" -> runRoleSync(context, account, timeout);
            case "game_sign_in", "sign_in" -> runSignIn(context, account, timeout);
            case "club_sign_in" -> runSingleIdempotent(context, account, "legion_signin", Map.of(),
                    timeout, Set.of(2300190, 2300070), "俱乐部签到");
            case "hang_up_claim" -> runHangUpClaimAndFill(context, account, params, timeout, 1);
            case "open_box" -> runOpenBox(context, account, params, timeout);
            case "black_market" -> runSingleIdempotent(context, account, "store_purchase", Map.of(),
                    timeout, Set.of(1300050, 3300050), "黑市采购");
            case "claim_mail" -> runSingleIdempotent(context, account, "mail_claimallattachment", Map.of(),
                    timeout, Set.of(3500020), "领取邮件附件");
            case "collection_free" -> runSingleIdempotent(context, account, "collection_claimfreereward", Map.of(),
                    timeout, Set.of(12000116, 3500020), "领取珍宝阁免费奖励");
            case "bottle_claim" -> runBottleClaim(context, account, timeout);
            case "daily_routine" -> runDailyRoutine(context, account, params, timeout);
            case "climb_tower" -> runClimbTower(context, account, params, timeout);
            case "climb_weird_tower" -> runClimbWeirdTower(context, account, params, timeout);
            case "batch_fish" -> runBatchFish(context, account, params, timeout);
            case "batch_recruit" -> runBatchRecruit(context, account, params, timeout);
            case "black_market_sync" -> runBlackMarketSync(context, account, params, timeout);
            case "redeem_codes" -> runRedeemCodes(context, account, params, timeout);
            case "boss_tower" -> runBossTower(context, account, params, timeout);
            case "camp_challenge" -> runCampChallenge(context, account, params, timeout);
            case "legacy_claim" -> runLegacyClaim(context, account, timeout);
            default -> throw new StepExecutionException("不支持的游戏预设动作: " + action);
        }
    }

    private BatchOps operations(StepContext ctx, GameSessionManager.AccountSession account, Duration timeout) {
        return new BatchOps() {
            @Override
            public Map<String, Object> send(String cmd, Map<String, Object> params) {
                var outcome = sendWithHandling(ctx, account, cmd, params, timeout,
                        Set.of(200160, 2100010, 2300070, 600020), true);
                pauseBetweenCommands(ctx);
                if (outcome.skipped()) {
                    throw new ActionSkipped(cmd + " " + outcome.skipReason());
                }
                return outcome.result().bodyMap();
            }

            @Override
            public Map<String, Object> role() {
                return asMap(send("role_getroleinfo", Map.of()).get("role"));
            }

            @Override
            public long serverTime() {
                return account.session().serverTime();
            }

            @Override
            public void log(String level, String message) {
                ctx.log(level, "[" + account.accountName() + "] " + message);
            }

            @Override
            public void sleep(long ms) {
                ctx.sleep(ms);
            }

            @Override
            public void metric(String key, long value) {
                ctx.metric(key, value);
            }

            @Override
            public void formation(int id, String label, Runnable action) {
                runFormationScoped(ctx, account, id, timeout, label, action);
            }

            @Override
            public void fish(int count, int fishType, boolean claimExchange) {
                runBatchFish(ctx, account, Map.of("count", count, "fishType", fishType,
                        "claimExchange", claimExchange), timeout);
            }

            @Override
            public void arena(int count, int formation) {
                var info = role();
                if (!DailyBossAndArenaSupport.isArenaOpen(serverTime())) {
                    throw new ActionSkipped("竞技场未开放");
                }
                int battles = Math.min(count, DailyRoutineState.arenaTicketCount(info));
                if (battles < 1) {
                    throw new ActionSkipped("竞技场门票不足");
                }
                runArenaBattles(ctx, account, formation, timeout, battles);
            }
        };
    }

    private Map<String, Object> runRoleSync(StepContext context,
                                            GameSessionManager.AccountSession account,
                                            Duration timeout) {
        var role = fetchRole(context, account, timeout, true);
        for (String key : List.of("level", "power", "levelId")) {
            Long value = BatchActionSupport.integralLongOrNull(role.get(key));
            if (value != null && value >= 0) {
                context.metric(key, value);
            }
        }
        var items = BatchActionSupport.map(role.get("items"));
        for (int id : List.of(1005, 1007, 1008, 1009, 1010, 1011, 1012, 2001, 2002, 2003, 2004)) {
            if (BatchActionSupport.lookup(items, id) instanceof Map<?, ?> item) {
                Long quantity = BatchActionSupport.integralLongOrNull(item.get("quantity"));
                if (quantity != null && quantity >= 0) {
                    context.metric("item" + id, quantity);
                }
            }
        }
        return role;
    }

    private Map<String, Object> fetchRole(StepContext context,
                                          GameSessionManager.AccountSession account,
                                          Duration timeout,
                                          boolean logSummary) {
        CommandOutcome outcome = sendWithHandling(context, account, "role_getroleinfo", Map.of(),
                timeout, Set.of(), false);
        Map<String, Object> body = outcome.result() == null ? Map.of() : outcome.result().bodyMap();
        Map<String, Object> role = asMap(body.get("role"));
        if (logSummary) {
            Object name = role.get("name");
            Object level = role.get("level");
            Object power = role.get("power");
            StringBuilder sb = new StringBuilder();
            sb.append('[').append(account.accountName()).append("] 角色同步成功");
            if (name != null) {
                sb.append(" name=").append(name);
            }
            if (level != null) {
                sb.append(" lv=").append(level);
            }
            if (power != null) {
                sb.append(" power=").append(power);
            }
            context.log("INFO", sb.toString());
        }
        return role;
    }

    private void runSignIn(StepContext context, GameSessionManager.AccountSession account, Duration timeout) {
        runSingleIdempotent(context, account, "system_signinreward", Map.of(),
                timeout, Set.of(400190, 1000020, 3500020), "每日签到");
        pauseBetweenCommands(context);
        runSingleIdempotent(context, account, "legion_signin", Map.of(),
                timeout, Set.of(2300190, 2300070), "俱乐部签到");
    }

    private void runHangUpClaimAndFill(StepContext context,
                                       GameSessionManager.AccountSession account,
                                       Map<String, Object> params,
                                       Duration timeout,
                                       int maxClaims) {
        boolean claimReward = boolParam(params, "claimReward", true);
        boolean fillHelpSlots = boolParam(params, "fillHelpSlots", true);
        if (claimReward && maxClaims > 0) {
            for (int i = 0; i < maxClaims; i++) {
                boolean continueTask = runSingleIdempotent(context, account, "system_claimhangupreward", Map.of(),
                        timeout, Set.of(12400000, 3500020), "领取挂机奖励 " + (i + 1) + "/" + maxClaims);
                if (!continueTask) {
                    break;
                }
                pauseBetweenCommands(context);
            }
        }
        if (!fillHelpSlots) {
            return;
        }
        Map<String, Object> role = fetchRole(context, account, timeout, false);
        HangUpSlotCalculator.HangUpState before;
        try {
            before = HangUpSlotCalculator.calculate(role, account.session().serverTime());
        } catch (HangUpSlotCalculator.HangUpStateUnavailableException e) {
            context.log("WARN", "[" + account.accountName() + "] " + e.getMessage() + "，跳过加钟");
            return;
        }
        if (before.remaining() <= 0) {
            context.log("INFO", "[" + account.accountName() + "] 服务器确认挂机助力槽位已满 ("
                    + before.active() + "/" + HangUpSlotCalculator.MAX_HELP_SLOTS + ")，跳过加钟");
            return;
        }
        context.log("INFO", "[" + account.accountName() + "] 挂机槽位 " + before.active() + "/"
                + HangUpSlotCalculator.MAX_HELP_SLOTS + "，精准补加钟 " + before.remaining() + " 次");
        Map<String, Object> shareParams = Map.of("isSkipShareCard", true, "type", 2);
        for (int i = 0; i < before.remaining(); i++) {
            context.checkActive();
            sendWithHandling(context, account, "system_mysharecallback", shareParams, timeout, Set.of(), false);
            pauseBetweenCommands(context);
        }
        Map<String, Object> verifiedRole = fetchRole(context, account, timeout, false);
        try {
            HangUpSlotCalculator.HangUpState after =
                    HangUpSlotCalculator.calculate(verifiedRole, account.session().serverTime());
            context.log("INFO", "[" + account.accountName() + "] 补加钟后服务器确认槽位 "
                    + after.active() + "/" + HangUpSlotCalculator.MAX_HELP_SLOTS);
        } catch (HangUpSlotCalculator.HangUpStateUnavailableException ignored) {
            // 已完成发送，仅记录状态复查缺失
        }
    }

    private void runOpenBox(StepContext context,
                            GameSessionManager.AccountSession account,
                            Map<String, Object> params,
                            Duration timeout) {
        int itemId = clampedIntParam(params, "itemId", 2001, 2001, 2004);
        int number = clampedIntParam(params, "number", 10, 1, MAX_BOX_NUMBER);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("itemId", itemId);
        body.put("number", number);
        runSingleIdempotent(context, account, "item_openbox", body, timeout, Set.of(400010, 400000),
                "开启宝箱 itemId=" + itemId + " number=" + number);
    }

    private void runBottleClaim(StepContext context, GameSessionManager.AccountSession account, Duration timeout) {
        runSingleIdempotent(context, account, "bottlehelper_stop", Map.of(), timeout, Set.of(200160), "停止盐罐计时");
        pauseBetweenCommands(context);
        runSingleIdempotent(context, account, "bottlehelper_start", Map.of(), timeout, Set.of(200160), "启动盐罐计时");
        pauseBetweenCommands(context);
        runSingleIdempotent(context, account, "bottlehelper_claim", Map.of(), timeout, Set.of(3500020, 200160), "领取盐罐奖励");
    }

    private void runClimbTower(StepContext context,
                               GameSessionManager.AccountSession account,
                               Map<String, Object> params,
                               Duration timeout) {
        int formationId = strictIntParam(params, "formationId", 1, 1, MAX_FORMATION_ID);
        int maxClimb = strictIntParam(params, "maxClimb", 100, 1, 100);
        boolean autoClaimRewards = boolParam(params, "autoClaimRewards", true);

        context.checkActive();
        readBody(context, account, "tower_getinfo", Map.of(), timeout);
        Map<String, Object> role = fetchRole(context, account, timeout, false);
        long energy = BatchActionSupport.parseTowerState(role).energy();
        if (energy <= 0) {
            context.log("INFO", "[" + account.accountName() + "] 初始爬塔体力为 0，跳过");
            return;
        }
        pauseBetweenCommands(context);

        long[] energyHolder = {energy};
        int[] climbed = {0};
        int[] rewardClaims = {0};
        runFormationScoped(context, account, formationId, timeout, "爬塔", () -> {
            while (energyHolder[0] > 0 && climbed[0] < maxClimb) {
                context.checkActive();
                BusinessOutcome fight = sendWithFastRetry(context, account, "fight_starttower",
                        Map.of(), timeout, "爬塔战斗");
                if (fight.businessCode() != null) {
                    int code = fight.businessCode();
                    if (code == 1500010) {
                        context.log("INFO", "[" + account.accountName() + "] 爬塔已全部通关，停止");
                        return;
                    }
                    if (code == 1500020) {
                        context.log("INFO", "[" + account.accountName() + "] 爬塔体力不足，停止");
                        energyHolder[0] = 0;
                        return;
                    }
                    if (code == 1500040) {
                        if (!autoClaimRewards) {
                            context.log("WARN", "[" + account.accountName()
                                    + "] 上座塔奖励未领取且 autoClaimRewards=false，停止爬塔");
                            return;
                        }
                        if (++rewardClaims[0] > 5) {
                            context.log("WARN", "[" + account.accountName()
                                    + "] 补领塔奖励后仍持续返回 1500040，停止爬塔避免循环");
                            return;
                        }
                        Map<String, Object> freshRole = fetchRole(context, account, timeout, false);
                        long rewardFloor = Math.floorDiv(
                                BatchActionSupport.parseTowerState(freshRole).towerId(), 10L);
                        if (rewardFloor <= 0) {
                            context.log("WARN", "[" + account.accountName()
                                    + "] 无法从服务器 tower.id 计算奖励层，停止爬塔");
                            return;
                        }
                        Map<String, Object> claimParams = new LinkedHashMap<>();
                        claimParams.put("rewardId", rewardFloor);
                        boolean claimed = runSingleIdempotent(context, account, "tower_claimreward", claimParams,
                                timeout, Set.of(3500020), "领取爬塔奖励 rewardId=" + rewardFloor);
                        pauseBetweenCommands(context);
                        Map<String, Object> afterClaimRole = fetchRole(context, account, timeout, false);
                        energyHolder[0] = BatchActionSupport.parseTowerState(afterClaimRole).energy();
                        if (!claimed) {
                            context.log("WARN", "[" + account.accountName()
                                    + "] 塔奖励领奖命令被幂等跳过，停止爬塔并等待下次补差");
                            return;
                        }
                        continue;
                    }
                    throwUnexpectedBusiness(account, "fight_starttower", fight);
                }

                climbed[0]++;
                context.log("INFO", "[" + account.accountName() + "] 爬塔第 " + climbed[0] + " 次成功");
                pauseBetweenCommands(context);
                boolean energyInResponse = findField(fight.bodyMap(), "energy", 6) != null;
                if (climbed[0] % 5 == 0 || energyInResponse) {
                    Map<String, Object> refreshedRole = fetchRole(context, account, timeout, false);
                    energyHolder[0] = BatchActionSupport.parseTowerState(refreshedRole).energy();
                }
            }
        });
        context.log("INFO", "[" + account.accountName() + "] 爬塔结束 成功次数=" + climbed[0]
                + " 最大次数=" + maxClimb + " 剩余体力=" + energyHolder[0]);
    }
    private void runClimbWeirdTower(StepContext context,
                                    GameSessionManager.AccountSession account,
                                    Map<String, Object> params,
                                    Duration timeout) {
        int formationId = strictIntParam(params, "formationId", 1, 1, MAX_FORMATION_ID);
        int maxClimb = strictIntParam(params, "maxClimb", 100, 1, 100);
        boolean claimFreeEnergy = boolParam(params, "claimFreeEnergy", true);
        boolean mergeItems = boolParam(params, "mergeItems", true);
        int maxMergeRounds = strictIntParam(params, "maxMergeRounds", 20, 1, 20);
        boolean autoClaimTasks = boolParam(params, "autoClaimTasks", true);

        context.checkActive();
        if (claimFreeEnergy) {
            claimWeirdFreeEnergy(context, account, timeout);
        }

        BatchActionSupport.EvoTowerState current = readEvoTowerState(context, account, timeout);
        if (current.pendingChapterRewards() > 0) {
            claimPendingEvoTowerRewards(context, account, current, timeout);
            current = readEvoTowerState(context, account, timeout);
            if (current.pendingChapterRewards() > 0) {
                context.log("WARN", "[" + account.accountName()
                        + "] 怪异塔仍有未领取章节奖励，跳过爬塔但仍尝试后续任务与合成");
            }
        }

        int[] climbed = {0};
        int[] rewardRecoveryAttempts = {0};
        if (current.energy() > 0 && current.pendingChapterRewards() == 0) {
            BatchActionSupport.EvoTowerState[] stateHolder = {current};
            runFormationScoped(context, account, formationId, timeout, "怪异塔", () -> {
                while (stateHolder[0].energy() > 0 && climbed[0] < maxClimb) {
                    context.checkActive();
                    BusinessOutcome ready = sendWithFastRetry(context, account, "evotower_readyfight",
                            Map.of(), timeout, "怪异塔准备战斗");
                    if (ready.businessCode() != null) {
                        if (ready.businessCode() == 12200020) {
                            if (!recoverEvoTowerRewardAndRefresh(context, account, stateHolder,
                                    rewardRecoveryAttempts, timeout)) {
                                return;
                            }
                            continue;
                        }
                        throwUnexpectedBusiness(account, "evotower_readyfight", ready);
                    }
                    pauseBetweenCommands(context);

                    context.checkActive();
                    Map<String, Object> fightParams = new LinkedHashMap<>();
                    fightParams.put("battleNum", 1);
                    fightParams.put("winNum", 1);
                    BusinessOutcome fight = sendWithFastRetry(context, account, "evotower_fight",
                            fightParams, timeout, "怪异塔战斗");
                    if (fight.businessCode() != null) {
                        if (fight.businessCode() == 12200020) {
                            if (!recoverEvoTowerRewardAndRefresh(context, account, stateHolder,
                                    rewardRecoveryAttempts, timeout)) {
                                return;
                            }
                            continue;
                        }
                        throwUnexpectedBusiness(account, "evotower_fight", fight);
                    }

                    climbed[0]++;
                    context.log("INFO", "[" + account.accountName() + "] 怪异塔第 " + climbed[0] + " 次成功");
                    pauseBetweenCommands(context);
                    stateHolder[0] = readEvoTowerState(context, account, timeout);
                    if (stateHolder[0].pendingChapterRewards() > 0) {
                        claimPendingEvoTowerRewards(context, account, stateHolder[0], timeout);
                        stateHolder[0] = readEvoTowerState(context, account, timeout);
                        if (stateHolder[0].pendingChapterRewards() > 0) {
                            context.log("WARN", "[" + account.accountName()
                                    + "] 章节奖励补领后仍未清空，停止怪异塔爬塔");
                            return;
                        }
                    }
                }
            });
            current = stateHolder[0];
        } else {
            context.log("INFO", "[" + account.accountName() + "] 怪异塔当前无可爬能量或奖励未清空，跳过战斗");
        }

        if (autoClaimTasks) {
            claimEvoTowerDailyTasks(context, account, current, timeout);
        }
        int mergeRounds = mergeItems
                ? runWeirdMergeItems(context, account, maxMergeRounds, timeout)
                : 0;
        context.log("INFO", "[" + account.accountName() + "] 怪异塔结束 成功次数=" + climbed[0]
                + " 最大次数=" + maxClimb + " 合并轮数=" + mergeRounds);
    }

    private void claimWeirdFreeEnergy(StepContext context,
                                      GameSessionManager.AccountSession account,
                                      Duration timeout) {
        CommandOutcome infoOutcome = sendWithHandling(context, account, "mergebox_getinfo",
                Map.of("actType", 1), timeout, Set.of(200160, 2100010), false);
        if (infoOutcome.skipped()) {
            throw new ActionSkipped("怪异塔未开启或活动未开放 (" + infoOutcome.skipReason() + ")");
        }
        Map<String, Object> body = infoOutcome.result() == null ? Map.of() : infoOutcome.result().bodyMap();
        Map<String, Object> mergeBox = BatchActionSupport.map(body.get("mergeBox"));
        long freeEnergy = BatchActionSupport.integralLong(
                BatchActionSupport.lookup(mergeBox, "freeEnergy"), 0L, "服务器怪异塔免费能量无效");
        if (freeEnergy <= 0) {
            context.log("INFO", "[" + account.accountName() + "] 怪异塔 freeEnergy=0，跳过领取免费能量");
            return;
        }
        runSingleIdempotent(context, account, "mergebox_claimfreeenergy", Map.of("actType", 1),
                timeout, Set.of(3500020), "领取怪异塔免费能量 freeEnergy=" + freeEnergy);
        pauseBetweenCommands(context);
    }

    private BatchActionSupport.EvoTowerState readEvoTowerState(StepContext context,
                                                               GameSessionManager.AccountSession account,
                                                               Duration timeout) {
        Map<String, Object> body = readBody(context, account, "evotower_getinfo", Map.of(), timeout);
        return BatchActionSupport.parseEvoTowerState(body);
    }

    private EvoRewardClaimResult claimPendingEvoTowerRewards(StepContext context,
                                                              GameSessionManager.AccountSession account,
                                                              BatchActionSupport.EvoTowerState state,
                                                              Duration timeout) {
        long pending = state.pendingChapterRewards();
        if (pending <= 0) {
            return new EvoRewardClaimResult(0, true);
        }
        int claimed = 0;
        for (long i = 0; i < pending; i++) {
            context.checkActive();
            BusinessOutcome outcome = sendBusinessCommand(context, account, "evotower_claimreward",
                    Map.of(), timeout);
            if (outcome.businessCode() != null) {
                context.log("WARN", "[" + account.accountName() + "] 补领怪异塔章节奖励失败 code="
                        + outcome.businessCode() + "，已补领=" + claimed + "/" + pending);
                return new EvoRewardClaimResult(claimed, false);
            }
            claimed++;
            context.log("INFO", "[" + account.accountName() + "] 怪异塔章节奖励已补领 " + claimed + "/" + pending);
            pauseBetweenCommands(context);
        }
        return new EvoRewardClaimResult(claimed, true);
    }

    private boolean recoverEvoTowerRewardAndRefresh(StepContext context,
                                                     GameSessionManager.AccountSession account,
                                                     BatchActionSupport.EvoTowerState[] stateHolder,
                                                     int[] attempts,
                                                     Duration timeout) {
        if (++attempts[0] > 5) {
            context.log("WARN", "[" + account.accountName()
                    + "] 怪异塔持续返回 12200020，超过补领尝试上限，停止爬塔");
            return false;
        }
        context.checkActive();
        BusinessOutcome outcome = sendBusinessCommand(context, account, "evotower_claimreward",
                Map.of(), timeout);
        if (outcome.businessCode() != null) {
            context.log("WARN", "[" + account.accountName()
                    + "] 12200020 补领章节奖励失败 code=" + outcome.businessCode() + "，停止怪异塔爬塔");
            return false;
        }
        context.log("INFO", "[" + account.accountName() + "] 12200020 已补领 1 个怪异塔章节奖励");
        pauseBetweenCommands(context);
        stateHolder[0] = readEvoTowerState(context, account, timeout);
        if (stateHolder[0].pendingChapterRewards() > 0) {
            EvoRewardClaimResult result = claimPendingEvoTowerRewards(context, account, stateHolder[0], timeout);
            stateHolder[0] = readEvoTowerState(context, account, timeout);
            if (result.claimed() <= 0 && stateHolder[0].pendingChapterRewards() > 0) {
                context.log("WARN", "[" + account.accountName()
                        + "] 12200020 补领章节奖励仍未清空，停止怪异塔爬塔");
                return false;
            }
        }
        if (stateHolder[0].pendingChapterRewards() > 0) {
            context.log("WARN", "[" + account.accountName()
                    + "] 12200020 补领章节奖励仍未清空，停止怪异塔爬塔");
            return false;
        }
        return true;
    }
    private void claimEvoTowerDailyTasks(StepContext context,
                                         GameSessionManager.AccountSession account,
                                         BatchActionSupport.EvoTowerState state,
                                         Duration timeout) {
        if (!state.taskClaimMapPresent()) {
            context.log("WARN", "[" + account.accountName()
                    + "] 怪异塔响应缺少 taskClaimMap，跳过每日任务领奖");
            return;
        }
        long serverTime = account.session().serverTime();
        if (serverTime <= 0) {
            state = readEvoTowerState(context, account, timeout);
            serverTime = account.session().serverTime();
        }
        if (serverTime <= 0) {
            context.log("WARN", "[" + account.accountName()
                    + "] 服务器时间不可用，跳过怪异塔每日任务领奖");
            return;
        }
        String dateKey = BatchActionSupport.serverDateKey(serverTime);
        for (int taskId = 1; taskId <= 3; taskId++) {
            if (state.taskClaimed(dateKey, taskId)) {
                continue;
            }
            context.checkActive();
            Map<String, Object> claimParams = new LinkedHashMap<>();
            claimParams.put("taskId", taskId);
            BusinessOutcome outcome = sendBusinessCommand(context, account, "evotower_claimtask",
                    claimParams, timeout);
            if (outcome.businessCode() != null) {
                context.log("WARN", "[" + account.accountName() + "] 领取怪异塔每日任务奖励失败 taskId="
                        + taskId + " code=" + outcome.businessCode());
            } else {
                context.log("INFO", "[" + account.accountName() + "] 已领取怪异塔每日任务奖励 taskId="
                        + taskId);
            }
            pauseBetweenCommands(context);
        }
    }

    private int runWeirdMergeItems(StepContext context,
                                   GameSessionManager.AccountSession account,
                                   int maxMergeRounds,
                                   Duration timeout) {
        int completedRounds = 0;
        for (int round = 1; round <= maxMergeRounds; round++) {
            context.checkActive();
            CommandOutcome infoOutcome = sendWithHandling(context, account, "mergebox_getinfo",
                    Map.of("actType", 1), timeout, Set.of(200160, 2100010), false);
            if (infoOutcome.skipped()) {
                throw new ActionSkipped("怪异塔未开启或活动未开放 (" + infoOutcome.skipReason() + ")");
            }
            Map<String, Object> body = infoOutcome.result() == null ? Map.of() : infoOutcome.result().bodyMap();
            BatchActionSupport.MergeBoxState state = BatchActionSupport.parseMergeBoxState(body);

            for (int taskId : state.pendingMergeTasks()) {
                context.checkActive();
                Map<String, Object> claimParams = new LinkedHashMap<>();
                claimParams.put("actType", 1);
                claimParams.put("taskId", taskId);
                BusinessOutcome outcome = sendBusinessCommand(context, account,
                        "mergebox_claimmergeprogress", claimParams, timeout);
                if (outcome.businessCode() != null) {
                    context.log("WARN", "[" + account.accountName() + "] 领取合成进度奖励失败 taskId="
                            + taskId + " code=" + outcome.businessCode());
                } else {
                    context.log("INFO", "[" + account.accountName() + "] 已领取合成进度奖励 taskId=" + taskId);
                }
                pauseBetweenCommands(context);
            }

            List<BatchActionSupport.GridPair> pairs = state.mergePairs();
            if (pairs.isEmpty()) {
                if (round == 1) {
                    context.log("INFO", "[" + account.accountName() + "] 当前没有可合成的物品");
                }
                break;
            }

            if (state.autoMergeEnabled()) {
                context.checkActive();
                boolean proceed = runSingleIdempotent(context, account, "mergebox_automergeitem",
                        Map.of("actType", 1), timeout, Set.of(400010, 400000), "怪异塔自动合成");
                pauseBetweenCommands(context);
                if (!proceed) {
                    break;
                }
            } else {
                boolean stopped = false;
                for (BatchActionSupport.GridPair pair : pairs) {
                    context.checkActive();
                    Map<String, Object> sourcePos = new LinkedHashMap<>();
                    sourcePos.put("gridX", pair.source().gridX());
                    sourcePos.put("gridY", pair.source().gridY());
                    Map<String, Object> targetPos = new LinkedHashMap<>();
                    targetPos.put("gridX", pair.target().gridX());
                    targetPos.put("gridY", pair.target().gridY());
                    Map<String, Object> mergeParams = new LinkedHashMap<>();
                    mergeParams.put("actType", 1);
                    mergeParams.put("sourcePos", sourcePos);
                    mergeParams.put("targetPos", targetPos);
                    boolean proceed = runSingleIdempotent(context, account, "mergebox_mergeitem",
                            mergeParams, timeout, Set.of(400010, 400000),
                            "怪异塔手动合成 itemId=" + pair.itemId());
                    pauseBetweenCommands(context);
                    if (!proceed) {
                        stopped = true;
                        break;
                    }
                }
                if (stopped) {
                    break;
                }
            }
            completedRounds++;
        }
        return completedRounds;
    }
    private void runBatchFish(StepContext context,
                              GameSessionManager.AccountSession account,
                              Map<String, Object> params,
                              Duration timeout) {
        int fishType = strictIntParam(params, "fishType", 1, 1, 2);
        int count = strictIntParam(params, "count", 100, 1, Integer.MAX_VALUE);
        boolean claimExchange = boolParam(params, "claimExchange", true);
        int rodId = fishType == 1 ? 1011 : 1012;

        context.checkActive();
        Map<String, Object> role = fetchRole(context, account, timeout, false);
        long stock = BatchActionSupport.itemQuantity(role, rodId);
        int available = (int) Math.min(count, stock);
        if (available <= 0) {
            context.log("WARN", "[" + account.accountName() + "] 鱼竿库存为 0 (itemId=" + rodId
                    + ")，跳过批量钓鱼");
            return;
        }

        int batches = available / 10;
        int remainder = available % 10;
        int sentCount = 0;
        boolean inventoryExhausted = false;
        for (int i = 1; i <= batches; i++) {
            context.checkActive();
            Map<String, Object> lotteryParams = new LinkedHashMap<>();
            lotteryParams.put("type", fishType);
            lotteryParams.put("lotteryNumber", 10);
            lotteryParams.put("newFree", true);
            boolean proceed = runSingleIdempotent(context, account, "artifact_lottery", lotteryParams,
                    timeout, Set.of(400010), "批量钓鱼 10 连 " + ((i - 1) * 10 + 10) + "/" + available);
            if (!proceed) {
                inventoryExhausted = true;
                break;
            }
            sentCount += 10;
            pauseBetweenCommands(context);

            if (i % 5 == 0) {
                context.checkActive();
                Map<String, Object> refreshedRole = fetchRole(context, account, timeout, false);
                long currentStock = BatchActionSupport.itemQuantity(refreshedRole, rodId);
                if (currentStock < 10) {
                    context.log("WARN", "[" + account.accountName() + "] 第 " + i * 10
                            + " 次后服务器鱼竿库存=" + currentStock + " (<10)，停止后续批量钓鱼");
                    inventoryExhausted = true;
                    break;
                }
            }
        }

        if (!inventoryExhausted && remainder > 0) {
            context.checkActive();
            Map<String, Object> remainderParams = new LinkedHashMap<>();
            remainderParams.put("type", fishType);
            remainderParams.put("lotteryNumber", remainder);
            remainderParams.put("newFree", true);
            boolean proceed = runSingleIdempotent(context, account, "artifact_lottery", remainderParams,
                    timeout, Set.of(400010), "批量钓鱼余数 " + remainder);
            if (proceed) {
                sentCount += remainder;
            }
            pauseBetweenCommands(context);
        }

        int exchanged = 0;
        if (claimExchange) {
            context.checkActive();
            Map<String, Object> exchangeRole = fetchRole(context, account, timeout, false);
            Map<String, Object> statistics = BatchActionSupport.map(exchangeRole.get("statistics"));
            long points = BatchActionSupport.integralLong(
                    BatchActionSupport.lookup(statistics, "artifact:point"), 0L, "服务器 artifact:point 无效");
            long exchangeCount = Math.max(points / 20L, 0L);
            for (long i = 0; i < exchangeCount; i++) {
                context.checkActive();
                BusinessOutcome outcome = sendBusinessCommand(context, account, "artifact_exchange",
                        Map.of(), timeout);
                if (outcome.businessCode() != null) {
                    context.log("WARN", "[" + account.accountName() + "] 累计钓鱼奖励领取停止 code="
                            + outcome.businessCode());
                    pauseBetweenCommands(context);
                    break;
                }
                exchanged++;
                context.log("INFO", "[" + account.accountName() + "] 已领取累计钓鱼奖励 " + exchanged + "/"
                        + exchangeCount);
                pauseBetweenCommands(context);
            }
        }
        context.log("INFO", "[" + account.accountName() + "] 批量钓鱼结束 目标=" + count
                + " 初始库存=" + stock + " 已使用=" + sentCount + " 累计奖励=" + exchanged);
    }

    private void runBatchRecruit(StepContext context,
                                 GameSessionManager.AccountSession account,
                                 Map<String, Object> params,
                                 Duration timeout) {
        int recruitType = strictIntParam(params, "recruitType", 1, 1, 3);
        int count = strictIntParam(params, "count", 100, 1, Integer.MAX_VALUE);
        int batches = count / 10;
        int remainder = count % 10;
        int sentCount = 0;
        boolean stopped = false;

        for (int i = 1; i <= batches; i++) {
            context.checkActive();
            Map<String, Object> recruitParams = new LinkedHashMap<>();
            recruitParams.put("recruitType", recruitType);
            recruitParams.put("recruitNumber", 10);
            boolean proceed = runSingleIdempotent(context, account, "hero_recruit", recruitParams,
                    timeout, Set.of(7900023, 400010),
                    "批量招募 10 连 " + ((i - 1) * 10 + 10) + "/" + count);
            if (!proceed) {
                stopped = true;
                break;
            }
            sentCount += 10;
            pauseBetweenCommands(context);
        }

        if (!stopped && remainder > 0) {
            context.checkActive();
            Map<String, Object> recruitParams = new LinkedHashMap<>();
            recruitParams.put("recruitType", recruitType);
            recruitParams.put("recruitNumber", remainder);
            boolean proceed = runSingleIdempotent(context, account, "hero_recruit", recruitParams,
                    timeout, Set.of(7900023, 400010), "批量招募余数 " + remainder);
            if (proceed) {
                sentCount += remainder;
            }
            pauseBetweenCommands(context);
        }

        context.checkActive();
        fetchRole(context, account, timeout, false);
        context.log("INFO", "[" + account.accountName() + "] 批量招募结束 type=" + recruitType
                + " 目标=" + count + " 已发送=" + sentCount + (stopped ? " (服务端上限/库存停止)" : ""));
    }
    private void runBlackMarketSync(StepContext context,
                                    GameSessionManager.AccountSession account,
                                    Map<String, Object> params,
                                    Duration timeout) {
        Object rawList = params.get("purchaseItemList");
        List<BlackMarketSupport.PurchaseItem> target = rawList == null
                ? BlackMarketSupport.defaultPurchaseList()
                : BlackMarketSupport.normalizeTarget(rawList);

        context.checkActive();
        Map<String, Object> currentBody = readBody(context, account, "store_getpurchase", Map.of(), timeout);
        List<BlackMarketSupport.PurchaseItem> current = BlackMarketSupport.normalizeServerList(
                currentBody.get("purchaseItemList"));
        if (BlackMarketSupport.sameList(current, target)) {
            context.log("INFO", "[" + account.accountName() + "] 黑市采购清单已是目标配置，跳过下发");
            return;
        }

        long currentCount = BatchActionSupport.integralLong(
                BatchActionSupport.lookup(currentBody, "purchaseCnt"), 0L, "服务器 purchaseCnt 无效");
        int purchaseCnt = (int) Math.min(Integer.MAX_VALUE, Math.max(1L, currentCount));
        Map<String, Object> setParams = new LinkedHashMap<>();
        setParams.put("purchaseCnt", purchaseCnt);
        setParams.put("purchaseItemList", BlackMarketSupport.toWireList(target));
        sendWithHandling(context, account, "store_setpurchase", setParams, timeout, Set.of(), false);
        context.log("INFO", "[" + account.accountName() + "] 已下发黑市采购清单 items=" + target.size()
                + " purchaseCnt=" + purchaseCnt);
        pauseBetweenCommands(context);

        context.checkActive();
        Map<String, Object> verifyBody = readBody(context, account, "store_getpurchase", Map.of(), timeout);
        List<BlackMarketSupport.PurchaseItem> verified = BlackMarketSupport.normalizeServerList(
                verifyBody.get("purchaseItemList"));
        if (!BlackMarketSupport.sameList(verified, target)) {
            throw new StepExecutionException("[" + account.accountName() + "] 黑市采购清单写回后校验失败");
        }
        context.log("INFO", "[" + account.accountName() + "] 黑市采购清单同步完成 items=" + target.size());
    }

    private void runRedeemCodes(StepContext context,
                                GameSessionManager.AccountSession account,
                                Map<String, Object> params,
                                Duration timeout) {
        List<String> codes = RedeemCodeSupport.normalize(params.get("codes"));
        if (codes.isEmpty()) {
            context.log("WARN", "[" + account.accountName() + "] 未配置有效兑换码，跳过");
            return;
        }
        String platformType = RedeemCodeSupport.normalizePlatformType(params.get("platformType"));

        context.checkActive();
        Map<String, Object> initialRole = fetchRole(context, account, timeout, false);
        int successCount = 0;
        int skippedCount = 0;
        int failedCount = 0;
        for (String code : codes) {
            context.checkActive();
            String masked = RedeemCodeSupport.mask(code);
            if (RedeemCodeSupport.isRedeemed(initialRole, code)) {
                skippedCount++;
                context.log("INFO", "[" + account.accountName() + "] 兑换码 " + masked + " 已兑换，跳过");
                continue;
            }
            Map<String, Object> claimParams = new LinkedHashMap<>();
            claimParams.put("key", code);
            claimParams.put("platformType", platformType);
            BusinessOutcome outcome = sendBusinessCommand(context, account, "system_claimcdkreward",
                    claimParams, timeout);
            if (outcome.businessCode() != null) {
                failedCount++;
                context.log("WARN", "[" + account.accountName() + "] 兑换码 " + masked
                        + " 被服务端拒绝 code=" + outcome.businessCode());
            } else {
                successCount++;
                long rewardCount = rewardCount(outcome.bodyMap());
                context.log("INFO", "[" + account.accountName() + "] 兑换码 " + masked
                        + " 兑换成功 rewardCount=" + rewardCount);
            }
            pauseBetweenCommands(context);
        }

        context.checkActive();
        fetchRole(context, account, timeout, false);
        context.log("INFO", "[" + account.accountName() + "] 兑换码处理完成 成功=" + successCount
                + " 跳过=" + skippedCount + " 拒绝=" + failedCount);
    }

    private static long rewardCount(Map<String, Object> body) {
        Object reward = body == null ? null : body.get("reward");
        return reward instanceof List<?> list ? list.size() : 0L;
    }
    private void runBossTower(StepContext context,
                              GameSessionManager.AccountSession account,
                              Map<String, Object> params,
                              Duration timeout) {
        String towerRange = BatchActionSupport.parseBossTowerRange(params.get("towerRange"));
        int bossCount = strictIntParam(params, "bossCount", 2, 1, 2);
        int boxCount = strictIntParam(params, "boxCount", 9, 0, 9);

        context.checkActive();
        CommandOutcome infoOutcome = sendWithHandling(context, account, "bosstower_getinfo", Map.of(),
                timeout, Set.of(200160, 2100010), false);
        if (infoOutcome.skipped()) {
            throw new ActionSkipped("咸王宝库未开启或活动未开放 (" + infoOutcome.skipReason() + ")");
        }
        Map<String, Object> info = infoOutcome.result() == null ? Map.of() : infoOutcome.result().bodyMap();
        if (info.isEmpty() || !info.containsKey("bossTower")) {
            throw new ActionSkipped("咸王宝库当前未开放或无进行中宝库");
        }
        int towerId = BatchActionSupport.bossTowerId(info);
        if (!BatchActionSupport.bossTowerRangeAllows(towerRange, towerId)) {
            context.log("WARN", "[" + account.accountName() + "] 宝库当前层 " + towerId
                    + " 不在 towerRange=" + towerRange + " 允许范围，跳过");
            return;
        }

        int bossesStarted = 0;
        for (int i = 1; i <= bossCount; i++) {
            context.checkActive();
            boolean proceed = runSingleIdempotent(context, account, "bosstower_startboss", Map.of(),
                    timeout, Set.of(3500020), "宝库挑战 BOSS " + i + "/" + bossCount + " towerId=" + towerId);
            if (!proceed) {
                break;
            }
            bossesStarted++;
            pauseBetweenCommands(context);
        }

        int boxesOpened = 0;
        if (towerId >= 1 && towerId <= 3) {
            for (int i = 1; i <= boxCount; i++) {
                context.checkActive();
                boolean proceed = runSingleIdempotent(context, account, "bosstower_startbox", Map.of(),
                        timeout, Set.of(3500020), "宝库开箱 " + i + "/" + boxCount + " towerId=" + towerId);
                if (!proceed) {
                    break;
                }
                boxesOpened++;
                pauseBetweenCommands(context);
            }
        }
        context.log("INFO", "[" + account.accountName() + "] 咸王宝库结束 towerId=" + towerId
                + " range=" + towerRange + " BOSS=" + bossesStarted + " 开箱=" + boxesOpened);
    }

    private void runLegacyClaim(StepContext context,
                                GameSessionManager.AccountSession account,
                                Duration timeout) {
        context.checkActive();
        Map<String, Object> roleBefore = fetchRole(context, account, timeout, false);
        CommandOutcome outcome = sendWithHandling(context, account, "legacy_claimhangup", Map.of(),
                timeout, Set.of(3500020), true);
        if (outcome.skipped()) {
            context.log("INFO", "[" + account.accountName() + "] 功法残卷无可领奖励，跳过 ("
                    + outcome.skipReason() + ")");
            return;
        }
        pauseBetweenCommands(context);
        Map<String, Object> body = outcome.result() == null ? Map.of() : outcome.result().bodyMap();
        Long rewardValue = firstRewardValue(body.get("reward"));
        Long quantity = quantityOrNull(BatchActionSupport.map(body.get("role")), 37007);
        if (quantity == null) {
            quantity = quantityOrNull(roleBefore, 37007);
        }
        if (rewardValue != null && quantity != null) {
            context.log("INFO", "[" + account.accountName() + "] 功法残卷领取成功 本次获得="
                    + rewardValue + " 当前持有=" + quantity);
        } else {
            context.log("INFO", "[" + account.accountName() + "] 功法残卷领取成功");
        }
    }

    private static Long firstRewardValue(Object rewardObj) {
        if (!(rewardObj instanceof List<?> rewards) || rewards.isEmpty()) {
            return null;
        }
        Map<String, Object> first = BatchActionSupport.map(rewards.get(0));
        return BatchActionSupport.integralLongOrNull(BatchActionSupport.lookup(first, "value"));
    }

    private static Long quantityOrNull(Map<String, Object> role, int itemId) {
        if (role == null || role.isEmpty()) {
            return null;
        }
        Map<String, Object> items = BatchActionSupport.map(role.get("items"));
        Object itemObj = BatchActionSupport.lookup(items, itemId);
        if (!(itemObj instanceof Map<?, ?> item)) {
            return null;
        }
        return BatchActionSupport.integralLongOrNull(item.get("quantity"));
    }
    private void runCampChallenge(StepContext context,
                                  GameSessionManager.AccountSession account,
                                  Map<String, Object> params,
                                  Duration timeout) {
        int formationId = params.get("formationId") != null
                ? strictIntParam(params, "formationId", 1, 1, MAX_FORMATION_ID)
                : strictIntParam(params, "arenaFormation", 1, 1, MAX_FORMATION_ID);
        int maxChallenges = strictIntParam(params, "maxChallenges", 3, 1, 3);
        boolean claimTasks = boolParam(params, "claimTasks", true);

        context.checkActive();
        Map<String, Object> presetBody = readBody(context, account, "presetteam_getinfo", Map.of(), timeout);
        Map<String, Object> role = fetchRole(context, account, timeout, false);
        Map<String, Object> battleTeam = BatchActionSupport.extractBattleTeam(presetBody, formationId);
        if (battleTeam.isEmpty()) {
            throw new StepExecutionException("[" + account.accountName()
                    + "] 无法从 presetteam_getinfo 提取阵容 " + formationId + " 的 battleTeam");
        }
        long lordWeaponId = BatchActionSupport.lordWeaponId(role);
        pauseBetweenCommands(context);

        context.checkActive();
        CommandOutcome clubOutcome = sendWithHandling(context, account, "club_getinfo", Map.of(),
                timeout, Set.of(2300070, 200160, 2100010), false);
        if (clubOutcome.skipped()) {
            throw new ActionSkipped("未加入俱乐部或营地未开放 (" + clubOutcome.skipReason() + ")");
        }
        Map<String, Object> clubBody = clubOutcome.result() == null ? Map.of() : clubOutcome.result().bodyMap();
        long serverTime = account.session().serverTime();
        if (serverTime <= 0) {
            fetchRole(context, account, timeout, false);
            serverTime = account.session().serverTime();
        }
        boolean dateAvailable = serverTime > 0;
        int attackCnt = 0;
        if (dateAvailable) {
            String dateKey = BatchActionSupport.serverDateKey(serverTime);
            attackCnt = BatchActionSupport.campAttackCount(clubBody, dateKey);
        } else {
            context.log("WARN", "[" + account.accountName()
                    + "] 服务器时间不可用，跳过营地挑战次数与目标判断");
        }

        int attacksDone = 0;
        if (dateAvailable) {
            if (attackCnt >= 10) {
                context.log("WARN", "[" + account.accountName() + "] 营地今日挑战次数已达上限 "
                        + attackCnt + "/10，跳过挑战");
            } else {
                int remainingAttacks = Math.min(maxChallenges, 10 - attackCnt);
                List<BatchActionSupport.CampTarget> targets = BatchActionSupport.collectCampTargets(clubBody);
                if (targets.isEmpty()) {
                    context.log("WARN", "[" + account.accountName() + "] 营地没有可挑战的未击败目标");
                }
                for (BatchActionSupport.CampTarget target : targets) {
                    if (attacksDone >= remainingAttacks) {
                        break;
                    }
                    context.checkActive();
                    Map<String, Object> targetParams = new LinkedHashMap<>();
                    targetParams.put("targetId", target.roleId());
                    BusinessOutcome targetTeam = sendBusinessCommand(context, account, "club_gettargetteam",
                            targetParams, timeout);
                    if (targetTeam.businessCode() != null) {
                        context.log("WARN", "[" + account.accountName() + "] 获取营地目标阵容失败 targetId="
                                + target.roleId() + " code=" + targetTeam.businessCode());
                        pauseBetweenCommands(context);
                        continue;
                    }
                    pauseBetweenCommands(context);

                    context.checkActive();
                    Map<String, Object> teamSetParams = new LinkedHashMap<>();
                    teamSetParams.put("lordWeaponId", lordWeaponId);
                    teamSetParams.put("petUId", "");
                    teamSetParams.put("battleTeam", battleTeam);
                    Map<String, Object> attackParams = new LinkedHashMap<>();
                    attackParams.put("nodeId", target.nodeId());
                    attackParams.put("targetId", target.roleId());
                    attackParams.put("challengeCnt", target.challengeCnt());
                    attackParams.put("failCnt", target.failCnt());
                    attackParams.put("useItem", false);
                    attackParams.put("teamSetParams", teamSetParams);
                    BusinessOutcome attack = sendBusinessCommand(context, account, "club_attack",
                            attackParams, timeout);
                    attacksDone++;
                    if (attack.businessCode() != null) {
                        context.log("WARN", "[" + account.accountName() + "] 营地挑战命令被拒绝 targetId="
                                + target.roleId() + " code=" + attack.businessCode());
                    } else {
                        boolean win = BatchActionSupport.battleWonByCurHp(attack.bodyMap());
                        context.log(win ? "INFO" : "WARN", "[" + account.accountName() + "] 营地挑战"
                                + (win ? "胜利" : "失败") + " targetId=" + target.roleId()
                                + " 已挑战=" + attacksDone + "/" + Math.min(maxChallenges, 10 - attackCnt));
                    }
                    pauseBetweenCommands(context);
                }
            }
        }

        int claimedTasks = 0;
        if (claimTasks) {
            claimedTasks = claimCampTasks(context, account, timeout);
        }
        context.log("INFO", "[" + account.accountName() + "] 营地挑战结束 阵容=" + formationId
                + " 挑战次数=" + attacksDone + " 今日已挑战=" + attackCnt + "/10 领奖=" + claimedTasks);
    }

    private int claimCampTasks(StepContext context, GameSessionManager.AccountSession account, Duration timeout) {
        int claimedTasks = 0;
        context.checkActive();
        CommandOutcome clubOutcome = sendWithHandling(context, account, "club_getinfo",
                Map.of(), timeout, Set.of(2300070, 200160, 2100010), false);
        if (clubOutcome.skipped()) {
            throw new ActionSkipped("未加入俱乐部或营地未开放 (" + clubOutcome.skipReason() + ")");
        }
        Map<String, Object> refreshedClub = clubOutcome.result() == null ? Map.of() : clubOutcome.result().bodyMap();
        BatchActionSupport.CampTaskClaimState claimState = BatchActionSupport.campTaskClaims(refreshedClub);
        if (!claimState.available()) {
            context.log("WARN", "[" + account.accountName()
                    + "] club_getinfo.siege 缺少 taskProgress/taskClaimedMap，跳过营地任务领奖");
        } else {
            for (int confId : claimState.claimableConfIds()) {
                context.checkActive();
                Map<String, Object> claimParams = new LinkedHashMap<>();
                claimParams.put("confId", confId);
                BusinessOutcome outcome = sendBusinessCommand(context, account, "club_taskclaim",
                        claimParams, timeout);
                if (outcome.businessCode() != null) {
                    context.log("WARN", "[" + account.accountName() + "] 营地任务领奖被拒绝 confId="
                            + confId + " code=" + outcome.businessCode());
                } else {
                    claimedTasks++;
                    context.log("INFO", "[" + account.accountName() + "] 营地任务领奖成功 confId=" + confId);
                }
                pauseBetweenCommands(context);
            }
        }
        return claimedTasks;
    }
    private void runDailyRoutine(StepContext context,
                                 GameSessionManager.AccountSession account,
                                 Map<String, Object> params,
                                 Duration timeout) {
        try {
            runDailyRoutineInternal(context, account, params, timeout);
        } catch (DailyRoutineState.InvalidServerStateException e) {
            throw new StepExecutionException("[" + account.accountName() + "] 服务器状态异常: " + e.getMessage());
        }
    }

    private void runDailyRoutineInternal(StepContext context,
                                         GameSessionManager.AccountSession account,
                                         Map<String, Object> params,
                                         Duration timeout) {
        DailyRoutineOptions options = DailyRoutineOptions.from(params);
        OfficialGameConfig config = loadOfficialConfig(context, account, timeout);
        Map<String, Object> role = fetchRole(context, account, timeout, true);
        DailyRoutineState.Snapshot state = DailyRoutineState.decode(role, config);
        logDailyStateSummary(context, account, config, state);

        runDailyTaskSupplements(context, account, state, options, params, timeout);
        runFixedDailyActions(context, account, options, timeout);
        if (options.arenaEnable()) {
            runArena(context, account, config, options, timeout);
        }
        if (options.bossTimes() > 0 || options.dailyBossTimes() > 0) {
            runBosses(context, account, options, timeout);
        }
        claimDailyRewards(context, account, config, options, timeout);
    }

    private OfficialGameConfig loadOfficialConfig(StepContext context,
                                                  GameSessionManager.AccountSession account,
                                                  Duration timeout) {
        CommandOutcome outcome = sendWithHandling(context, account, "system_getdatabundlever",
                Map.of("isAudit", false), timeout, Set.of(), false);
        Map<String, Object> body = outcome.result() == null ? Map.of() : outcome.result().bodyMap();
        Object versionValue = findField(body, "databundlever", 8);
        if (!(versionValue instanceof String version)
                || !com.xyzw.helper.integration.game.HttpOfficialConfigFetcher.VALID_VERSION
                .matcher(version).matches()) {
            throw new StepExecutionException("[" + account.accountName()
                    + "] 服务器未提供有效的官方任务配置版本，停止日常补差");
        }
        context.log("INFO", "[" + account.accountName() + "] 官方任务配置版本 version=" + version);
        try {
            OfficialGameConfig config = officialConfigCache.get(version);
            context.log("INFO", "[" + account.accountName() + "] 官方任务配置就绪 version=" + version
                    + " tasks=" + config.tasks().size());
            return config;
        } catch (OfficialConfigCache.OfficialConfigException e) {
            throw new StepExecutionException("[" + account.accountName() + "] " + e.getMessage()
                    + "，停止日常补差");
        }
    }

    private void logDailyStateSummary(StepContext context,
                                      GameSessionManager.AccountSession account,
                                      OfficialGameConfig config,
                                      DailyRoutineState.Snapshot state) {
        int pending = 0;
        int claimable = 0;
        int claimed = 0;
        for (DailyRoutineState.TaskProgress progress : state.byCondition().values()) {
            switch (progress.status()) {
                case PENDING -> pending++;
                case CLAIMABLE -> claimable++;
                case CLAIMED -> claimed++;
            }
        }
        context.log("INFO", "[" + account.accountName() + "] 服务端日常状态 dailyTime=" + state.dailyTime()
                + " tasks=" + config.tasks().size()
                + " pending=" + pending + " claimable=" + claimable + " claimed=" + claimed);
        for (OfficialGameConfig.TaskDefinition definition : config.tasks()) {
            if (!HANDLED_DAILY_CONDITIONS.contains(definition.completeCondition())) {
                context.log("WARN", "[" + account.accountName() + "] 官方配置包含未处理的日常条件 "
                        + definition.completeCondition() + "，跳过该条件且不猜测动作");
            }
        }
    }

    private void runDailyTaskSupplements(StepContext context,
                                         GameSessionManager.AccountSession account,
                                         DailyRoutineState.Snapshot state,
                                         DailyRoutineOptions options,
                                         Map<String, Object> params,
                                         Duration timeout) {
        if (options.share()) {
            int remaining = taskRemaining(context, account, state, 2, "分享游戏");
            for (int i = 0; i < remaining; i++) {
                boolean proceed = runSingleIdempotent(context, account, "system_mysharecallback",
                        Map.of("isSkipShareCard", true, "type", 3), timeout, Set.of(1000020),
                        "分享游戏 " + (i + 1) + "/" + remaining);
                if (!proceed) {
                    break;
                }
                pauseBetweenCommands(context);
            }
        }
        if (options.friendGold()) {
            int remaining = taskRemaining(context, account, state, 3, "赠送好友金币");
            for (int i = 0; i < remaining; i++) {
                boolean proceed = runSingleIdempotent(context, account, "friend_batch", Map.of(),
                        timeout, Set.of(1000020), "赠送好友金币 " + (i + 1) + "/" + remaining);
                if (!proceed) {
                    break;
                }
                pauseBetweenCommands(context);
            }
        }
        if (options.buyGold()) {
            int remaining = Math.min(taskRemaining(context, account, state, 6, "点金"), options.buyGoldTimes());
            for (int i = 0; i < remaining; i++) {
                boolean proceed = runSingleIdempotent(context, account, "system_buygold",
                        Map.of("buyNum", 1), timeout, Set.of(7900023, 1000020),
                        "点金 " + (i + 1) + "/" + remaining);
                if (!proceed) {
                    break;
                }
                pauseBetweenCommands(context);
            }
        }
        if (options.freeRecruit()) {
            int remaining = taskRemaining(context, account, state, 4, "免费招募");
            for (int i = 0; i < remaining; i++) {
                boolean proceed = runSingleIdempotent(context, account, "hero_recruit",
                        Map.of("recruitType", 3, "recruitNumber", 1), timeout, Set.of(7900023, 400010),
                        "免费招募 " + (i + 1) + "/" + remaining);
                if (!proceed) {
                    break;
                }
                pauseBetweenCommands(context);
            }
        }
        if (options.claimHangUp()) {
            int remaining = taskRemaining(context, account, state, 5, "领取挂机奖励");
            runHangUpClaimAndFill(context, account, params, timeout, remaining);
            pauseBetweenCommands(context);
        }
        if (options.claimBottle()) {
            int remaining = taskRemaining(context, account, state, 14, "盐罐");
            for (int i = 0; i < remaining; i++) {
                runBottleClaim(context, account, timeout);
                pauseBetweenCommands(context);
            }
        }
        if (options.openBox()) {
            int remaining = taskRemaining(context, account, state, 7, "开启宝箱");
            for (int i = 0; i < remaining; i++) {
                runOpenBox(context, account, params, timeout);
                pauseBetweenCommands(context);
            }
        }
        if (options.blackMarket()) {
            int remaining = taskRemaining(context, account, state, 12, "黑市采购");
            for (int i = 0; i < remaining; i++) {
                boolean proceed = runSingleIdempotent(context, account, "store_purchase", Map.of(),
                        timeout, Set.of(1300050, 3300050), "黑市采购 " + (i + 1) + "/" + remaining);
                if (!proceed) {
                    break;
                }
                pauseBetweenCommands(context);
            }
        }
    }

    private void runFixedDailyActions(StepContext context,
                                      GameSessionManager.AccountSession account,
                                      DailyRoutineOptions options,
                                      Duration timeout) {
        if (options.claimCollection()) {
            runSingleIdempotent(context, account, "collection_claimfreereward", Map.of(),
                    timeout, Set.of(12000116, 3500020), "珍宝阁免费领奖");
            pauseBetweenCommands(context);
        }
        if (options.clubSignIn()) {
            runSingleIdempotent(context, account, "legion_signin", Map.of(),
                    timeout, Set.of(2300190, 2300070), "俱乐部签到");
            pauseBetweenCommands(context);
        }
        if (options.claimMail()) {
            runSingleIdempotent(context, account, "mail_claimallattachment", Map.of(),
                    timeout, Set.of(3500020), "领取邮件附件");
        }
    }

    private int taskRemaining(StepContext context,
                              GameSessionManager.AccountSession account,
                              DailyRoutineState.Snapshot state,
                              int condition,
                              String label) {
        DailyRoutineState.TaskProgress progress = state.task(condition);
        if (progress == null) {
            context.log("WARN", "[" + account.accountName() + "] 官方配置未定义日常条件 " + condition
                    + "（" + label + "），跳过");
            return 0;
        }
        if (progress.status() != DailyRoutineState.Status.PENDING) {
            context.log("INFO", "[" + account.accountName() + "] " + label + " 服务端状态="
                    + progress.status().name().toLowerCase(Locale.ROOT) + "，跳过补差");
            return 0;
        }
        return progress.remaining();
    }

    private void runArena(StepContext context,
                          GameSessionManager.AccountSession account,
                          OfficialGameConfig config,
                          DailyRoutineOptions options,
                          Duration timeout) {
        context.checkActive();
        long serverTime = account.session().serverTime();
        if (serverTime <= 0) {
            fetchRole(context, account, timeout, false);
            serverTime = account.session().serverTime();
        }
        if (serverTime <= 0) {
            context.log("WARN", "[" + account.accountName() + "] 服务器时间不可用，跳过竞技场");
            return;
        }
        if (!DailyBossAndArenaSupport.isArenaOpen(serverTime)) {
            context.log("INFO", "[" + account.accountName() + "] 服务器时间不在竞技场开放窗口 [06:00,22:00)，跳过");
            return;
        }

        Map<String, Object> role = fetchRole(context, account, timeout, false);
        DailyRoutineState.Snapshot state = DailyRoutineState.decode(role, config);
        DailyRoutineState.TaskProgress arenaProgress = state.task(ARENA_TASK_CONDITION);
        if (arenaProgress == null) {
            context.log("WARN", "[" + account.accountName() + "] 官方配置未定义竞技场日常条件，跳过");
            return;
        }
        if (arenaProgress.status() != DailyRoutineState.Status.PENDING) {
            context.log("INFO", "[" + account.accountName() + "] 竞技场服务端状态="
                    + arenaProgress.status().name().toLowerCase(Locale.ROOT) + "，跳过");
            return;
        }
        int tickets = DailyRoutineState.arenaTicketCount(role);
        int battles = Math.min(Math.min(options.arenaMaxBattles(), arenaProgress.remaining()), tickets);
        if (battles <= 0) {
            context.log("WARN", "[" + account.accountName() + "] 竞技场实际可战斗次数为 0 (config="
                    + options.arenaMaxBattles() + ", remaining=" + arenaProgress.remaining()
                    + ", tickets=" + tickets + ")，跳过");
            return;
        }

        runArenaBattles(context, account, options.arenaFormation(), timeout, battles);
    }

    private void runArenaBattles(StepContext context, GameSessionManager.AccountSession account,
                                 int formation, Duration timeout, int battles) {
        runFormationScoped(context, account, formation, timeout, "竞技场", () -> {
            CommandOutcome started = sendWithHandling(context, account, "arena_startarea", Map.of(),
                    timeout, ARENA_SKIP_CODES, true);
            if (started.skipped()) {
                context.log("INFO", "[" + account.accountName() + "] 竞技场已跳过 (" + started.skipReason() + ")");
                return;
            }
            pauseBetweenCommands(context);
            for (int i = 1; i <= battles; i++) {
                context.checkActive();
                CommandOutcome targetOutcome = sendWithHandling(context, account, "arena_getareatarget",
                        Map.of("refresh", false), timeout, ARENA_SKIP_CODES, true);
                if (targetOutcome.skipped()) {
                    context.log("INFO", "[" + account.accountName() + "] 获取竞技场目标已跳过 ("
                            + targetOutcome.skipReason() + ")");
                    return;
                }
                Long targetId = DailyBossAndArenaSupport.pickArenaTargetId(
                        targetOutcome.result() == null ? null : targetOutcome.result().body());
                if (targetId == null) {
                    context.log("WARN", "[" + account.accountName() + "] 竞技场响应未包含有效目标，停止竞技场");
                    return;
                }
                context.checkActive();
                Map<String, Object> fightParams = new LinkedHashMap<>();
                fightParams.put("targetId", targetId);
                CommandOutcome fought = sendWithHandling(context, account, "fight_startareaarena",
                        fightParams, timeout, ARENA_SKIP_CODES, true);
                if (fought.skipped()) {
                    context.log("INFO", "[" + account.accountName() + "] 竞技场战斗已停止 ("
                            + fought.skipReason() + ")");
                    return;
                }
                context.log("INFO", "[" + account.accountName() + "] 竞技场战斗 " + i + "/" + battles
                        + " 完成 targetId=" + targetId);
                pauseBetweenCommands(context);
            }
        });
    }

    private void runBosses(StepContext context,
                           GameSessionManager.AccountSession account,
                           DailyRoutineOptions options,
                           Duration timeout) {
        context.checkActive();
        Map<String, Object> role = fetchRole(context, account, timeout, false);
        int legionRemaining = options.bossTimes() > 0
                ? DailyBossAndArenaSupport.legionBossRemaining(role, options.bossTimes())
                : 0;
        int dailyBossId = 0;
        if (options.dailyBossTimes() > 0) {
            dailyBossId = DailyBossAndArenaSupport.todayBossId(DailyRoutineState.dailyTime(role));
        }
        if (legionRemaining <= 0 && options.dailyBossTimes() <= 0) {
            context.log("INFO", "[" + account.accountName() + "] 军团/每日 BOSS 无需执行");
            return;
        }

        int finalDailyBossId = dailyBossId;
        runFormationScoped(context, account, options.bossFormation(), timeout, "BOSS", () -> {
            for (int i = 1; i <= legionRemaining; i++) {
                context.checkActive();
                boolean proceed = runSingleIdempotent(context, account, "fight_startlegionboss", Map.of(),
                        timeout, LEGION_BOSS_SKIP_CODES, "军团BOSS " + i + "/" + legionRemaining);
                if (!proceed) {
                    break;
                }
                pauseBetweenCommands(context);
            }
            for (int i = 1; i <= options.dailyBossTimes(); i++) {
                context.checkActive();
                boolean proceed = runSingleIdempotent(context, account, "fight_startboss",
                        Map.of("bossId", finalDailyBossId), timeout, DAILY_BOSS_SKIP_CODES,
                        "每日BOSS " + i + "/" + options.dailyBossTimes() + " bossId=" + finalDailyBossId);
                if (!proceed) {
                    break;
                }
                pauseBetweenCommands(context);
            }
        });
    }

    private void claimDailyRewards(StepContext context,
                                   GameSessionManager.AccountSession account,
                                   OfficialGameConfig config,
                                   DailyRoutineOptions options,
                                   Duration timeout) {
        if (options.claimDailyTaskPoints()) {
            Map<String, Object> role = fetchRole(context, account, timeout, false);
            DailyRoutineState.Snapshot state = DailyRoutineState.decode(role, config);
            for (DailyRoutineState.TaskProgress progress : state.byCondition().values()) {
                if (progress.status() != DailyRoutineState.Status.CLAIMABLE) {
                    continue;
                }
                int taskId = progress.definition().id();
                Map<String, Object> claimParams = new LinkedHashMap<>();
                claimParams.put("taskId", taskId);
                runSingleIdempotent(context, account, "task_claimdailypoint", claimParams,
                        timeout, Set.of(700020), "领取任务积分 taskId=" + taskId);
                pauseBetweenCommands(context);
            }
        }

        if (!options.claimDailyPointRewards() && !options.claimWeeklyPointRewards()) {
            return;
        }
        Map<String, Object> role = fetchRole(context, account, timeout, false);
        if (options.claimDailyPointRewards()) {
            List<Integer> rewardIds = DailyRoutineState.claimableRewardIds(role, config.dailyRewards(), false);
            for (int rewardId : rewardIds) {
                Map<String, Object> claimParams = new LinkedHashMap<>();
                claimParams.put("rewardId", rewardId);
                runSingleIdempotent(context, account, "task_claimdailyreward", claimParams,
                        timeout, REWARD_SKIP_CODES, "领取日常积分奖励 rewardId=" + rewardId);
                pauseBetweenCommands(context);
            }
        }
        if (options.claimWeeklyPointRewards()) {
            List<Integer> rewardIds = DailyRoutineState.claimableRewardIds(role, config.weeklyRewards(), true);
            for (int rewardId : rewardIds) {
                Map<String, Object> claimParams = new LinkedHashMap<>();
                claimParams.put("rewardId", rewardId);
                runSingleIdempotent(context, account, "task_claimweekreward", claimParams,
                        timeout, REWARD_SKIP_CODES, "领取周常积分奖励 rewardId=" + rewardId);
                pauseBetweenCommands(context);
            }
        }
    }

    private void runFormationScoped(StepContext context,
                                    GameSessionManager.AccountSession account,
                                    int targetTeamId,
                                    Duration timeout,
                                    String purpose,
                                    Runnable operation) {
        if (targetTeamId < 1 || targetTeamId > MAX_FORMATION_ID) {
            throw new StepExecutionException("[" + account.accountName() + "] " + purpose
                    + "阵容必须在 1.." + MAX_FORMATION_ID + " 之间");
        }
        Integer originalTeamId = readCurrentTeamId(context, account, targetTeamId, timeout);
        if (originalTeamId == null) {
            context.log("WARN", "[" + account.accountName() + "] 无法确认当前阵容，跳过" + purpose + "子流程");
            return;
        }
        if (originalTeamId == 0) {
            // 新手/小号服务端未设置 useTeamId 且仅解锁 1 套预设阵容、目标也为阵容 1 时，不执行 presetteam_saveteam 切换
            context.log("INFO", "[" + account.accountName() + "] 账号未启用预设切换，" + purpose + "直接使用当前默认阵容");
            operation.run();
            return;
        }
        if (originalTeamId == targetTeamId) {
            context.log("INFO", "[" + account.accountName() + "] " + purpose + "无需切换阵容 (teamId="
                    + originalTeamId + ")");
            operation.run();
            return;
        }

        FormationLease lease = new FormationLease(context, account, originalTeamId, targetTeamId,
                timeout, purpose);
        try {
            lease.switchToTarget();
            operation.run();
        } catch (RuntimeException primary) {
            throw primary;
        } finally {
            lease.restoreQuietly();
        }
        lease.throwIfRestoreFailed();
    }

    private Integer readCurrentTeamId(StepContext context,
                                      GameSessionManager.AccountSession account,
                                      int targetTeamId,
                                      Duration timeout) {
        CommandOutcome first = sendWithHandling(context, account, "presetteam_getinfo", Map.of(),
                timeout, Set.of(), false);
        Object firstBody = first.result() == null ? null : first.result().body();
        PresetTeamInfoNormalizer.Normalized firstNorm = PresetTeamInfoNormalizer.normalize(firstBody);
        if (firstNorm.useTeamId() != null) {
            return firstNorm.useTeamId();
        }
        context.log("WARN", "[" + account.accountName() + "] 阵容响应未给出当前阵容，重试一次 presetteam_getinfo");
        pauseBetweenCommands(context);
        CommandOutcome retry = sendWithHandling(context, account, "presetteam_getinfo", Map.of(),
                timeout, Set.of(), false);
        Object retryBody = retry.result() == null ? null : retry.result().body();
        PresetTeamInfoNormalizer.Normalized retryNorm = PresetTeamInfoNormalizer.normalize(retryBody);
        if (retryNorm.useTeamId() != null) {
            return retryNorm.useTeamId();
        }
        // 仅当目标就是默认 1 号阵容、且服务端明确只返回 1 套预设阵容（未解锁多套预设的小号）时，返回 0 表示不换阵直接执行；
        // 若用户要求其他阵容（如 2 号阵），无法确认当前阵容时必须安全跳过。
        if (targetTeamId == 1 && retryNorm.teams().size() == 1 && retryNorm.teams().containsKey("1")) {
            return 0;
        }
        context.log("WARN", "[" + account.accountName() + "] 重试后仍无法确认当前阵容，不使用旧缓存覆盖");
        return null;
    }

    private boolean runSingleIdempotent(StepContext context,
                                        GameSessionManager.AccountSession account,
                                        String cmd,
                                        Map<String, Object> params,
                                        Duration timeout,
                                        Set<Integer> allowCodes,
                                        String label) {
        CommandOutcome outcome = sendWithHandling(context, account, cmd, params, timeout, allowCodes, true);
        if (outcome.skipped()) {
            context.log("INFO", "[" + account.accountName() + "] " + label + " - 已跳过 (" + outcome.skipReason() + ")");
            return false;
        }
        context.log("INFO", "[" + account.accountName() + "] " + label + " - 成功");
        return true;
    }

    private CommandOutcome sendWithHandling(StepContext context,
                                            GameSessionManager.AccountSession account,
                                            String cmd,
                                            Map<String, Object> params,
                                            Duration timeout,
                                            Set<Integer> allowCodes,
                                            boolean allowDefaultIdempotent) {
        context.checkActive();
        return sendPrepared(account, cmd, params, timeout, allowCodes, allowDefaultIdempotent);
    }

    private CommandOutcome sendPrepared(GameSessionManager.AccountSession account,
                                        String cmd,
                                        Map<String, Object> params,
                                        Duration timeout,
                                        Set<Integer> allowCodes,
                                        boolean allowDefaultIdempotent) {
        GameSession session = account.session();
        try {
            GameCommandResult result = session.send(cmd, params, timeout);
            return new CommandOutcome(result, false, null);
        } catch (GameCommandUncertainException e) {
            throw new StepUnknownResultException("[" + account.accountName() + "] " + e.getMessage());
        } catch (GameCommandFailedException e) {
            Integer code = e.serverCode();
            if (code != null && GameErrorCodes.isSessionFatalCode(code)) {
                markExpired(account, cmd, code);
            }
            if (code != null && !GameErrorCodes.isSessionFatalCode(code)
                    && (allowCodes.contains(code)
                    || (allowDefaultIdempotent && GameErrorCodes.isIdempotentSkipCode(code)))) {
                return new CommandOutcome(null, true, "code=" + code);
            }
            throw new StepExecutionException("[" + account.accountName() + "] " + cmd + " 失败: " + e.getMessage());
        }
    }

    private Map<String, Object> readBody(StepContext context,
                                         GameSessionManager.AccountSession account,
                                         String cmd,
                                         Map<String, Object> params,
                                         Duration timeout) {
        CommandOutcome outcome = sendWithHandling(context, account, cmd, params, timeout, Set.of(), false);
        return outcome.result() == null ? Map.of() : outcome.result().bodyMap();
    }

    private BusinessOutcome sendBusinessCommand(StepContext context,
                                                GameSessionManager.AccountSession account,
                                                String cmd,
                                                Map<String, Object> params,
                                                Duration timeout) {
        context.checkActive();
        return sendPreparedBusiness(account, cmd, params, timeout);
    }

    private BusinessOutcome sendPreparedBusiness(GameSessionManager.AccountSession account,
                                                 String cmd,
                                                 Map<String, Object> params,
                                                 Duration timeout) {
        GameSession session = account.session();
        try {
            return new BusinessOutcome(session.send(cmd, params, timeout), null, null);
        } catch (GameCommandUncertainException e) {
            throw new StepUnknownResultException("[" + account.accountName() + "] " + e.getMessage());
        } catch (GameCommandFailedException e) {
            Integer code = e.serverCode();
            if (code != null && GameErrorCodes.isSessionFatalCode(code)) {
                markExpired(account, cmd, code);
            }
            if (code == null || GameErrorCodes.isSessionFatalCode(code)) {
                throw new StepExecutionException("[" + account.accountName() + "] " + cmd
                        + " 失败: " + e.getMessage());
            }
            return new BusinessOutcome(null, code, e.getMessage());
        }
    }

    private BusinessOutcome sendWithFastRetry(StepContext context,
                                              GameSessionManager.AccountSession account,
                                              String cmd,
                                              Map<String, Object> params,
                                              Duration timeout,
                                              String label) {
        for (int retry = 0; ; retry++) {
            context.checkActive();
            BusinessOutcome outcome = sendPreparedBusiness(account, cmd, params, timeout);
            if (outcome.businessCode() == null || outcome.businessCode() != 200400 || retry >= 3) {
                return outcome;
            }
            context.log("WARN", "[" + account.accountName() + "] " + label
                    + " 操作太快(200400)，退避重试 " + (retry + 1) + "/3");
            long delay = Math.max(250L, Math.min(1500L, sessionManager.commandDelayMs())) * (retry + 1);
            context.sleep(delay);
        }
    }

    private void markExpired(GameSessionManager.AccountSession account, String cmd, int code) {
        try {
            tokenExpiryService.markExpired(account.userId(), account.tokenId(),
                    TokenExpiryService.SOURCE_GAME_COMMAND, cmd, String.valueOf(code));
        } catch (RuntimeException e) {
            // 不改变原有游戏失败/UNKNOWN 语义，也不在日志中输出凭据或完整响应。
        }
    }

    private static void throwUnexpectedBusiness(GameSessionManager.AccountSession account,
                                                String cmd,
                                                BusinessOutcome outcome) {
        throw new StepExecutionException("[" + account.accountName() + "] " + cmd
                + " 被服务端拒绝 code=" + outcome.businessCode());
    }
    private GameSessionManager.AccountSession acquireAccount(StepContext context, UUID tokenId) {
        GameSessionManager.RunSessionScope scope = context.sessionScope();
        if (scope == null) {
            throw new StepExecutionException("当前运行未初始化游戏会话作用域");
        }
        try {
            GameSessionManager.AccountSession account = scope.acquire(tokenId, context::isActive);
            context.log("INFO", "[" + account.accountName() + "] 游戏会话就绪 (" + account.session().maskedEndpoint() + ")");
            return account;
        } catch (GameCommandUncertainException e) {
            throw new StepUnknownResultException(e.getMessage());
        } catch (GameCommandFailedException e) {
            throw new StepExecutionException(e.getMessage());
        }
    }

    private List<UUID> requireTargets(StepContext context) {
        List<UUID> targets = context.targetTokenIds();
        if (targets == null || targets.isEmpty()) {
            throw new StepExecutionException("任务未绑定目标游戏账号，无法执行真实游戏步骤");
        }
        return targets;
    }

    private void pauseBetweenCommands(StepContext context) {
        long delayMs = sessionManager.commandDelayMs();
        if (delayMs > 0) {
            context.sleep(delayMs);
        }
    }

    private static boolean boolParam(Map<String, Object> params, String key, boolean fallback) {
        Object value = params.get(key);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        throw new StepExecutionException("参数 " + key + " 必须为布尔值");
    }

    private static int clampedIntParam(Map<String, Object> params, String key, int fallback, int min, int max) {
        Object value = params.get(key);
        if (value == null) {
            return fallback;
        }
        long parsed = requireIntegralNumber(value, key);
        if (parsed < min) {
            return min;
        }
        if (parsed > max) {
            return max;
        }
        return (int) parsed;
    }

    static int strictIntParam(Map<String, Object> params, String key, int fallback, int min, int max) {
        Object value = params.get(key);
        if (value == null) {
            return fallback;
        }
        long parsed = requireIntegralNumber(value, key);
        if (parsed < min || parsed > max) {
            throw new StepExecutionException("参数 " + key + " 必须在 " + min + ".." + max + " 之间");
        }
        return (int) parsed;
    }

    private static long requireIntegralNumber(Object value, String key) {
        if (!(value instanceof Number number)) {
            throw new StepExecutionException("参数 " + key + " 必须为整数");
        }
        if (number instanceof Byte || number instanceof Short
                || number instanceof Integer || number instanceof Long) {
            return number.longValue();
        }
        double d = number.doubleValue();
        if (!Double.isFinite(d) || d != Math.rint(d)
                || d < Long.MIN_VALUE || d > Long.MAX_VALUE) {
            throw new StepExecutionException("参数 " + key + " 必须为有限整数");
        }
        return (long) d;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object obj) {
        if (obj instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return Map.of();
    }

    private static Object findField(Object payload, String normalizedKey, int maxDepth) {
        if (payload == null) {
            return null;
        }
        ArrayDeque<FieldNode> queue = new ArrayDeque<>();
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        queue.add(new FieldNode(payload, 0));
        while (!queue.isEmpty()) {
            FieldNode current = queue.removeFirst();
            if (current.node() == null || current.depth() > maxDepth
                    || !(current.node() instanceof Map<?, ?> || current.node() instanceof List<?>)) {
                continue;
            }
            if (!seen.add(current.node())) {
                continue;
            }
            if (current.node() instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    String key = entry.getKey() == null ? "" : String.valueOf(entry.getKey())
                            .replace("_", "").replace("-", "").replace(" ", "")
                            .toLowerCase(Locale.ROOT);
                    if (normalizedKey.equals(key)) {
                        return entry.getValue();
                    }
                }
                for (Object value : map.values()) {
                    if (value instanceof Map<?, ?> || value instanceof List<?>) {
                        queue.addLast(new FieldNode(value, current.depth() + 1));
                    }
                }
            } else if (current.node() instanceof List<?> list) {
                for (Object value : list) {
                    if (value instanceof Map<?, ?> || value instanceof List<?>) {
                        queue.addLast(new FieldNode(value, current.depth() + 1));
                    }
                }
            }
        }
        return null;
    }

    private final class FormationLease {
        private final StepContext context;
        private final GameSessionManager.AccountSession account;
        private final int originalTeamId;
        private final int targetTeamId;
        private final Duration timeout;
        private final String purpose;
        private boolean touched;
        private boolean restoreAttempted;
        private RestoreStatus restoreStatus = RestoreStatus.SUCCESS;

        private FormationLease(StepContext context,
                               GameSessionManager.AccountSession account,
                               int originalTeamId,
                               int targetTeamId,
                               Duration timeout,
                               String purpose) {
            this.context = context;
            this.account = account;
            this.originalTeamId = originalTeamId;
            this.targetTeamId = targetTeamId;
            this.timeout = timeout;
            this.purpose = purpose;
        }

        private void switchToTarget() {
            context.checkActive();
            touched = true;
            context.log("INFO", "[" + account.accountName() + "] 切换" + purpose + "阵容 "
                    + originalTeamId + " -> " + targetTeamId);
            sendPrepared(account, "presetteam_saveteam",
                    Map.of("teamId", targetTeamId), timeout, Set.of(), false);
            context.log("INFO", "[" + account.accountName() + "] " + purpose + "阵容已切换 teamId="
                    + targetTeamId);
        }

        /** 恢复阶段不检查取消标记，只发送一次，绝不因 UNKNOWN 重发。 */
        private void restoreQuietly() {
            if (!touched || restoreAttempted) {
                return;
            }
            restoreAttempted = true;
            try {
                account.session().send("presetteam_saveteam", Map.of("teamId", originalTeamId), timeout);
                restoreStatus = RestoreStatus.SUCCESS;
                context.log("INFO", "[" + account.accountName() + "] " + purpose + "阵容已恢复 formationRestore=success teamId="
                        + originalTeamId);
            } catch (GameCommandUncertainException e) {
                restoreStatus = RestoreStatus.UNKNOWN;
                context.log("WARN", "[" + account.accountName() + "] " + purpose
                        + "阵容恢复结果 UNKNOWN formationRestore=unknown，禁止重发 originalTeamId=" + originalTeamId);
            } catch (GameCommandFailedException e) {
                restoreStatus = RestoreStatus.FAILED;
                Integer code = e.serverCode();
                if (code != null && GameErrorCodes.isSessionFatalCode(code)) {
                    markExpired(account, "presetteam_saveteam", code);
                }
                context.log("WARN", "[" + account.accountName() + "] " + purpose
                        + "阵容恢复失败 formationRestore=failed code=" + (code == null ? "unknown" : code)
                        + " originalTeamId=" + originalTeamId);
            } catch (RuntimeException e) {
                restoreStatus = RestoreStatus.FAILED;
                context.log("WARN", "[" + account.accountName() + "] " + purpose
                        + "阵容恢复失败 formationRestore=failed code=unknown originalTeamId=" + originalTeamId);
            }
        }

        private void throwIfRestoreFailed() {
            if (restoreStatus == RestoreStatus.FAILED) {
                throw new StepExecutionException("[" + account.accountName() + "] " + purpose
                        + "已结束，但原阵容恢复失败，步骤不能标记成功");
            }
            if (restoreStatus == RestoreStatus.UNKNOWN) {
                throw new StepUnknownResultException("[" + account.accountName() + "] " + purpose
                        + "已结束，但原阵容恢复结果未知，禁止重发");
            }
        }
    }

    private enum RestoreStatus {
        SUCCESS,
        FAILED,
        UNKNOWN
    }

    private record DailyRoutineOptions(
            boolean share,
            boolean friendGold,
            boolean buyGold,
            int buyGoldTimes,
            boolean freeRecruit,
            boolean claimHangUp,
            boolean claimBottle,
            boolean openBox,
            boolean blackMarket,
            boolean claimCollection,
            boolean clubSignIn,
            boolean claimMail,
            boolean arenaEnable,
            int arenaFormation,
            int arenaMaxBattles,
            int bossTimes,
            int bossFormation,
            int dailyBossTimes,
            boolean claimDailyTaskPoints,
            boolean claimDailyPointRewards,
            boolean claimWeeklyPointRewards) {

        private static DailyRoutineOptions from(Map<String, Object> params) {
            return new DailyRoutineOptions(
                    boolParam(params, "share", true),
                    boolParam(params, "friendGold", true),
                    boolParam(params, "buyGold", true),
                    clampedIntParam(params, "buyGoldTimes", 1, 1, MAX_BUY_GOLD_TIMES),
                    boolParam(params, "freeRecruit", true),
                    boolParam(params, "claimHangUp", true),
                    boolParam(params, "claimBottle", true),
                    boolParam(params, "openBox", false),
                    boolParam(params, "blackMarket", true),
                    boolParam(params, "claimCollection", true),
                    boolParam(params, "clubSignIn", true),
                    boolParam(params, "claimMail", true),
                    boolParam(params, "arenaEnable", true),
                    strictIntParam(params, "arenaFormation", 1, 1, MAX_FORMATION_ID),
                    clampedIntParam(params, "arenaMaxBattles", MAX_ARENA_BATTLES, 0, MAX_ARENA_BATTLES),
                    strictIntParam(params, "bossTimes", 2, 0, MAX_LEGION_BOSS_TIMES),
                    strictIntParam(params, "bossFormation", 1, 1, MAX_FORMATION_ID),
                    strictIntParam(params, "dailyBossTimes", MAX_DAILY_BOSS_TIMES, 0, MAX_DAILY_BOSS_TIMES),
                    boolParam(params, "claimDailyTaskPoints", true),
                    boolParam(params, "claimDailyPointRewards", true),
                    boolParam(params, "claimWeeklyPointRewards", false));
        }
    }

    private record FieldNode(Object node, int depth) {
    }

    private record CommandOutcome(GameCommandResult result, boolean skipped, String skipReason) {
    }

    private record BusinessOutcome(GameCommandResult result, Integer businessCode, String message) {
        private Map<String, Object> bodyMap() {
            return result == null ? Map.of() : result.bodyMap();
        }
    }

    private record EvoRewardClaimResult(int claimed, boolean complete) {
    }
}
