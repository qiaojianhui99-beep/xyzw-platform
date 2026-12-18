package com.xyzw.helper.task;

import com.xyzw.helper.integration.game.GameCommandFailedException;
import com.xyzw.helper.integration.game.GameCommandResult;
import com.xyzw.helper.integration.game.GameCommandUncertainException;
import com.xyzw.helper.integration.game.GameErrorCodes;
import com.xyzw.helper.integration.game.GameSession;
import com.xyzw.helper.integration.game.GameSessionManager;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 真实游戏业务步骤执行器：
 * - 支持通用单命令（type = game / game_cmd）与高频预设业务动作（type = game_action）；
 * - 凭据仅在 GameSessionManager 内部经 TokenCipher 解密使用，日志只输出账号名、命令名与脱敏摘要；
 * - 遇到 GameCommandUncertainException 立即转抛 StepUnknownResultException（UNKNOWN 不重发）。
 */
@Component
public class GameActionExecutor {

    private static final int MAX_BOX_NUMBER = 1000;
    private static final int MAX_BUY_GOLD_TIMES = 5;

    private final GameSessionManager sessionManager;

    public GameActionExecutor(GameSessionManager sessionManager) {
        this.sessionManager = sessionManager;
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
            case "hang_up_claim" -> runHangUpClaimAndFill(context, account, params, timeout);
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
        CommandOutcome outcome = sendWithHandling(context, account, "role_getroleinfo", Map.of(),
                timeout, Set.of(), false);
        Map<String, Object> body = outcome.result() == null ? Map.of() : outcome.result().bodyMap();
        Map<String, Object> role = asMap(body.get("role"));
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
                                       Duration timeout) {
        boolean claimReward = boolParam(params, "claimReward", true);
        boolean fillHelpSlots = boolParam(params, "fillHelpSlots", true);
        if (claimReward) {
            runSingleIdempotent(context, account, "system_claimhangupreward", Map.of(),
                    timeout, Set.of(12400000, 3500020), "领取挂机奖励");
            pauseBetweenCommands(context);
        }
        if (!fillHelpSlots) {
            return;
        }
        Map<String, Object> role = runRoleSync(context, account, timeout);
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
        Map<String, Object> verifiedRole = runRoleSync(context, account, timeout);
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
        int itemId = intParam(params, "itemId", 2001, 2001, 2004);
        int number = intParam(params, "number", 10, 1, MAX_BOX_NUMBER);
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
        runRoleSync(context, account, timeout);
        pauseBetweenCommands(context);

        if (boolParam(params, "share", true)) {
            runSingleIdempotent(context, account, "system_mysharecallback",
                    Map.of("isSkipShareCard", true, "type", 3), timeout, Set.of(1000020), "分享游戏");
            pauseBetweenCommands(context);
        }
        if (boolParam(params, "friendGold", true)) {
            runSingleIdempotent(context, account, "friend_batch", Map.of(), timeout, Set.of(1000020), "赠送好友金币");
            pauseBetweenCommands(context);
        }
        if (boolParam(params, "buyGold", true)) {
            int times = intParam(params, "buyGoldTimes", 1, 1, MAX_BUY_GOLD_TIMES);
            for (int i = 0; i < times; i++) {
                runSingleIdempotent(context, account, "system_buygold", Map.of("buyNum", 1),
                        timeout, Set.of(7900023, 1000020), "点金 " + (i + 1) + "/" + times);
                pauseBetweenCommands(context);
            }
        }
        if (boolParam(params, "freeRecruit", true)) {
            runSingleIdempotent(context, account, "hero_recruit",
                    Map.of("recruitType", 3, "recruitNumber", 1), timeout, Set.of(7900023, 400010), "免费招募");
            pauseBetweenCommands(context);
        }
        if (boolParam(params, "claimHangUp", true)) {
            runHangUpClaimAndFill(context, account, params, timeout);
            pauseBetweenCommands(context);
        }
        if (boolParam(params, "claimBottle", true)) {
            runBottleClaim(context, account, timeout);
            pauseBetweenCommands(context);
        }
        if (boolParam(params, "openBox", false)) {
            runOpenBox(context, account, params, timeout);
            pauseBetweenCommands(context);
        }
        if (boolParam(params, "blackMarket", true)) {
            runSingleIdempotent(context, account, "store_purchase", Map.of(),
                    timeout, Set.of(1300050, 3300050), "黑市采购");
            pauseBetweenCommands(context);
        }
        if (boolParam(params, "claimCollection", true)) {
            runSingleIdempotent(context, account, "collection_claimfreereward", Map.of(),
                    timeout, Set.of(12000116, 3500020), "珍宝阁免费领奖");
            pauseBetweenCommands(context);
        }
        if (boolParam(params, "clubSignIn", true)) {
            runSingleIdempotent(context, account, "legion_signin", Map.of(),
                    timeout, Set.of(2300190, 2300070), "俱乐部签到");
            pauseBetweenCommands(context);
        }
        if (boolParam(params, "claimMail", true)) {
            runSingleIdempotent(context, account, "mail_claimallattachment", Map.of(),
                    timeout, Set.of(3500020), "领取邮件附件");
        }
    }

    private void runSingleIdempotent(StepContext context,
                                     GameSessionManager.AccountSession account,
                                     String cmd,
                                     Map<String, Object> params,
                                     Duration timeout,
                                     Set<Integer> allowCodes,
                                     String label) {
        CommandOutcome outcome = sendWithHandling(context, account, cmd, params, timeout, allowCodes, true);
        if (outcome.skipped()) {
            context.log("INFO", "[" + account.accountName() + "] " + label + " - 已跳过 (" + outcome.skipReason() + ")");
        } else {
            context.log("INFO", "[" + account.accountName() + "] " + label + " - 成功");
        }
    }

    private CommandOutcome sendWithHandling(StepContext context,
                                            GameSessionManager.AccountSession account,
                                            String cmd,
                                            Map<String, Object> params,
                                            Duration timeout,
                                            Set<Integer> allowCodes,
                                            boolean allowDefaultIdempotent) {
        context.checkActive();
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
        Object v = params.get(key);
        return v instanceof Boolean b ? b : fallback;
    }

    private static int intParam(Map<String, Object> params, String key, int fallback, int min, int max) {
        Object v = params.get(key);
        int resolved = v instanceof Number n ? n.intValue() : fallback;
        return Math.max(min, Math.min(max, resolved));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object obj) {
        if (obj instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return Map.of();
    }

    private record CommandOutcome(GameCommandResult result, boolean skipped, String skipReason) {
    }
}
