package com.xyzw.helper.task;

import com.xyzw.helper.integration.game.GameCommandFailedException;
import com.xyzw.helper.integration.game.GameCommandResult;
import com.xyzw.helper.integration.game.GameCommandUncertainException;
import com.xyzw.helper.integration.game.GameErrorCodes;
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
 * - 日常闭环只以服务器快照为进度真相源，官方 config.json 只作为不可变配置缓存；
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

    public GameActionExecutor(GameSessionManager sessionManager, OfficialConfigCache officialConfigCache) {
        this.sessionManager = sessionManager;
        this.officialConfigCache = officialConfigCache;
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

        int completedAccounts = 0;
        for (UUID tokenId : targets) {
            context.checkActive();
            GameSessionManager.AccountSession account = acquireAccount(context, tokenId);
            runPresetForAccount(context, account, normalized, params, timeout);
            completedAccounts++;
        }
        return "game_action=" + normalized + " accounts=" + completedAccounts + "/" + targets.size();
    }

    private void runPresetForAccount(StepContext context,
                                     GameSessionManager.AccountSession account,
                                     String action,
                                     Map<String, Object> params,
                                     Duration timeout) {
        switch (action) {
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
            default -> throw new StepExecutionException("不支持的游戏预设动作: " + action);
        }
    }

    private Map<String, Object> runRoleSync(StepContext context,
                                            GameSessionManager.AccountSession account,
                                            Duration timeout) {
        return fetchRole(context, account, timeout, true);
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

        runFormationScoped(context, account, options.arenaFormation(), timeout, "竞技场", () -> {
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
        Integer originalTeamId = readCurrentTeamId(context, account, timeout);
        if (originalTeamId == null) {
            context.log("WARN", "[" + account.accountName() + "] 无法确认当前阵容，跳过" + purpose + "子流程");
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
                                      Duration timeout) {
        CommandOutcome first = sendWithHandling(context, account, "presetteam_getinfo", Map.of(),
                timeout, Set.of(), false);
        Integer teamId = PresetTeamInfoNormalizer.findUseTeamId(
                first.result() == null ? null : first.result().body());
        if (teamId != null) {
            return teamId;
        }
        context.log("WARN", "[" + account.accountName() + "] 阵容响应未给出当前阵容，重试一次 presetteam_getinfo");
        pauseBetweenCommands(context);
        CommandOutcome retry = sendWithHandling(context, account, "presetteam_getinfo", Map.of(),
                timeout, Set.of(), false);
        teamId = PresetTeamInfoNormalizer.findUseTeamId(
                retry.result() == null ? null : retry.result().body());
        if (teamId == null) {
            context.log("WARN", "[" + account.accountName() + "] 重试后仍无法确认当前阵容，不使用旧缓存覆盖");
        }
        return teamId;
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
            if (code != null && !GameErrorCodes.isSessionFatalCode(code)
                    && (allowCodes.contains(code)
                    || (allowDefaultIdempotent && GameErrorCodes.isIdempotentSkipCode(code)))) {
                return new CommandOutcome(null, true, "code=" + code);
            }
            throw new StepExecutionException("[" + account.accountName() + "] " + cmd + " 失败: " + e.getMessage());
        }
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

    private static int strictIntParam(Map<String, Object> params, String key, int fallback, int min, int max) {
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
}
