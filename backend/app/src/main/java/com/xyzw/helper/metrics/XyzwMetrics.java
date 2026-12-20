package com.xyzw.helper.metrics;

import com.xyzw.helper.gameprotocol.CommandRegistry;
import com.xyzw.helper.integration.game.GameErrorCodes;
import com.xyzw.helper.task.StepPlanner;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;

/**
 * Phase 8 P8-3.1：6 个核心 Prometheus 指标的集中登记与低基数归一化。
 *
 * 禁止把 tokenId、userId、accountName、Webhook URL、原始异常文本或任意用户输入作为 Tag；
 * 所有标签取值都限制在有限集合内，未知值统一归入 other。
 */
@Component
public class XyzwMetrics {

    public static final String QUEUE_PENDING_GAUGE = "xyzw_task_queue_pending";
    public static final String GAME_SESSIONS_ACTIVE_GAUGE = "xyzw_game_sessions_active";
    public static final String GAME_COMMAND_DURATION_TIMER = "xyzw_game_command_duration_seconds";
    public static final String GAME_COMMAND_ERRORS_COUNTER = "xyzw_game_command_errors_total";
    public static final String STEP_UNKNOWN_COUNTER = "xyzw_task_step_unknown_total";
    public static final String REFRESH_REPLAY_COUNTER = "xyzw_refresh_replay_total";

    public static final Set<String> OUTCOMES = Set.of("success", "business_error", "uncertain", "transport_error");
    public static final Set<String> REPLAY_RESULTS = Set.of("detected", "rejected");

    private static final Set<String> KNOWN_COMMANDS = Set.copyOf(CommandRegistry.defaults().commandNames());
    private static final Set<String> KNOWN_ACTIONS = StepPlanner.PRESET_GAME_ACTIONS;

    private final MeterRegistry registry;
    private final ConcurrentMap<String, Timer> commandTimers = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Counter> commandErrorCounters = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Counter> stepUnknownCounters = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Counter> replayCounters = new ConcurrentHashMap<>();

    public XyzwMetrics(MeterRegistry registry) {
        if (registry == null) {
            throw new IllegalArgumentException("MeterRegistry 不能为空");
        }
        this.registry = registry;
        registerBaselineSeries();
    }

    /** 预注册零值基线序列，保证进度抓取时 6 个核心指标名称始终存在（不引入高基数标签）。 */
    private void registerBaselineSeries() {
        Timer.builder(GAME_COMMAND_DURATION_TIMER)
                .description("游戏命令耗时")
                .tag("command", "other")
                .tag("outcome", "transport_error")
                .register(registry);
        Counter.builder(GAME_COMMAND_ERRORS_COUNTER)
                .description("游戏命令失败次数")
                .tag("command", "other")
                .tag("error_code", "other")
                .register(registry);
        Counter.builder(STEP_UNKNOWN_COUNTER)
                .description("任务步骤 UNKNOWN 累计数")
                .tag("action", "other")
                .register(registry);
        Counter.builder(REFRESH_REPLAY_COUNTER)
                .description("Refresh Token 重放与拒绝计数")
                .tag("result", "rejected")
                .register(registry);
    }

    public void recordCommand(String command, String outcome, long durationNanos) {
        String normalizedCommand = normalizeCommand(command);
        String normalizedOutcome = OUTCOMES.contains(outcome) ? outcome : "transport_error";
        String key = normalizedCommand + "|" + normalizedOutcome;
        commandTimers.computeIfAbsent(key, ignored -> Timer.builder(GAME_COMMAND_DURATION_TIMER)
                        .description("游戏命令耗时")
                        .tag("command", normalizedCommand)
                        .tag("outcome", normalizedOutcome)
                        .register(registry))
                .record(Math.max(0L, durationNanos), TimeUnit.NANOSECONDS);
    }

    public void recordCommandError(String command, Integer errorCode) {
        String normalizedCommand = normalizeCommand(command);
        String normalizedCode = normalizeErrorCode(errorCode);
        String key = normalizedCommand + "|" + normalizedCode;
        commandErrorCounters.computeIfAbsent(key, ignored -> Counter.builder(GAME_COMMAND_ERRORS_COUNTER)
                        .description("游戏命令失败次数")
                        .tag("command", normalizedCommand)
                        .tag("error_code", normalizedCode)
                        .register(registry))
                .increment();
    }

    public void recordStepUnknown(String action, int count) {
        if (count <= 0) {
            return;
        }
        String normalizedAction = normalizeAction(action);
        stepUnknownCounters.computeIfAbsent(normalizedAction, ignored -> Counter.builder(STEP_UNKNOWN_COUNTER)
                        .description("任务步骤 UNKNOWN 累计数")
                        .tag("action", normalizedAction)
                        .register(registry))
                .increment(count);
    }

    public void recordRefreshReplay(String result) {
        String normalizedResult = REPLAY_RESULTS.contains(result) ? result : "rejected";
        replayCounters.computeIfAbsent(normalizedResult, ignored -> Counter.builder(REFRESH_REPLAY_COUNTER)
                        .description("Refresh Token 重放与拒绝计数")
                        .tag("result", normalizedResult)
                        .register(registry))
                .increment();
    }

    public static String normalizeCommand(String command) {
        if (command == null) {
            return "other";
        }
        String candidate = command.trim().toLowerCase(Locale.ROOT);
        return KNOWN_COMMANDS.contains(candidate) ? candidate : "other";
    }

    public static String normalizeAction(String action) {
        if (action == null) {
            return "other";
        }
        return KNOWN_ACTIONS.contains(action) ? action : "other";
    }

    public static String normalizeErrorCode(Integer errorCode) {
        if (errorCode == null) {
            return "other";
        }
        return GameErrorCodes.isKnownCode(errorCode) ? Integer.toString(errorCode) : "other";
    }
}
