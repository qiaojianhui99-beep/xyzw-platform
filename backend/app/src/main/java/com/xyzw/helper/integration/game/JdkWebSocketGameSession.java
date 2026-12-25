package com.xyzw.helper.integration.game;

import com.xyzw.helper.gameprotocol.Channel;
import com.xyzw.helper.gameprotocol.CommandRegistry;
import com.xyzw.helper.gameprotocol.GameEnvelopeCodec;
import com.xyzw.helper.gameprotocol.GameMessage;
import com.xyzw.helper.gameprotocol.ProtocolDecodeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 基于 JDK 21 标准 HttpClient WebSocket 的实时游戏会话实现。
 * 核心语义与旧版 XyzwWebSocketClient 对齐：
 * - 单调不回退的 ack（服务端最新 seq）与严格连续递增的 wireSeq（从 1 开始）；
 * - 心跳（_sys/ack，seq=0）独立定时发送，写入路径与业务命令共用 sendLock 避免 Send pending；
 * - 二进制多帧分片自动重组，按 GameEnvelopeCodec.parseMessage 解码；
 * - 报文发出后超时或连接断开抛 {@link GameCommandUncertainException}，由 Worker 标 UNKNOWN 不重发。
 */
public final class JdkWebSocketGameSession implements GameSession {

    private static final Logger log = LoggerFactory.getLogger(JdkWebSocketGameSession.class);

    private static final Map<String, String> LEGACY_RESPONSE_TO_CMD = Map.ofEntries(
            Map.entry("role_getroleinforesp", "role_getroleinfo"),
            Map.entry("system_getdatabundleverresp", "system_getdatabundlever"),
            Map.entry("system_claimhanguprewardresp", "system_claimhangupreward"),
            Map.entry("system_hangupupgraderesp", "system_hangupupgrade"),
            Map.entry("system_signinrewardresp", "system_signinreward"),
            Map.entry("system_buygoldresp", "system_buygold"),
            Map.entry("system_mysharecallbackresp", "system_mysharecallback"),
            Map.entry("friend_batchresp", "friend_batch"),
            Map.entry("hero_recruitresp", "hero_recruit"),
            Map.entry("item_openboxresp", "item_openbox"),
            Map.entry("bottlehelper_stopresp", "bottlehelper_stop"),
            Map.entry("bottlehelper_startresp", "bottlehelper_start"),
            Map.entry("bottlehelper_claimresp", "bottlehelper_claim"),
            Map.entry("legion_signinresp", "legion_signin"),
            Map.entry("collection_claimfreerewardresp", "collection_claimfreereward"),
            Map.entry("store_buyresp", "store_purchase"),
            Map.entry("store_getpurchaseresp", "store_getpurchase"),
            Map.entry("store_setpurchaseresp", "store_setpurchase"),
            Map.entry("mail_claimallattachmentresp", "mail_claimallattachment"),
            Map.entry("task_claimdailypointresp", "task_claimdailypoint"),
            Map.entry("task_claimdailyrewardresp", "task_claimdailyreward"),
            Map.entry("task_claimweekrewardresp", "task_claimweekreward"),
            Map.entry("fight_startlevelresp", "fight_startlevel"),
            Map.entry("fight_startbossresp", "fight_startboss"),
            Map.entry("fight_startareaarenaresp", "fight_startareaarena"),
            Map.entry("fight_startlegionbossresp", "fight_startlegionboss"),
            Map.entry("arena_startarearesp", "arena_startarea"),
            Map.entry("arena_getareatargetresp", "arena_getareatarget"),
            Map.entry("presetteam_getinforesp", "presetteam_getinfo"),
            Map.entry("presetteam_saveteamresp", "presetteam_saveteam"),
            Map.entry("system_claimcdkrewardresp", "system_claimcdkreward"),
            Map.entry("fight_starttowerresp", "fight_starttower"),
            Map.entry("tower_getinforesp", "tower_getinfo"),
            Map.entry("tower_claimrewardresp", "tower_claimreward"),
            Map.entry("evotower_getinforesp", "evotower_getinfo"),
            Map.entry("evotower_fightresp", "evotower_fight"),
            Map.entry("evotower_readyfightresp", "evotower_readyfight"),
            Map.entry("evotower_claimrewardresp", "evotower_claimreward"),
            Map.entry("evotower_claimtaskresp", "evotower_claimtask"),
            Map.entry("mergebox_getinforesp", "mergebox_getinfo"),
            Map.entry("mergebox_claimfreeenergyresp", "mergebox_claimfreeenergy"),
            Map.entry("mergebox_automergeitemresp", "mergebox_automergeitem"),
            Map.entry("mergebox_mergeitemresp", "mergebox_mergeitem"),
            Map.entry("mergebox_claimmergeprogressresp", "mergebox_claimmergeprogress"),
            Map.entry("artifact_lotteryresp", "artifact_lottery"),
            Map.entry("artifact_exchangeresp", "artifact_exchange"),
            Map.entry("bosstower_getinforesp", "bosstower_getinfo"),
            Map.entry("bosstower_startbossresp", "bosstower_startboss"),
            Map.entry("bosstower_startboxresp", "bosstower_startbox"),
            Map.entry("club_getinforesp", "club_getinfo"),
            Map.entry("club_gettargetteamresp", "club_gettargetteam"),
            Map.entry("club_attackresp", "club_attack"),
            Map.entry("club_taskclaimresp", "club_taskclaim"),
            Map.entry("legacy_claimhangupresp", "legacy_claimhangup")
    );

    private final String maskedEndpoint;
    private final Duration defaultCommandTimeout;
    private final CommandRegistry registry;
    private final WebSocket webSocket;
    private final ScheduledExecutorService heartbeatExecutor;

    private final Object sendLock = new Object();
    private final AtomicBoolean open = new AtomicBoolean(true);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean fatalCloseDetected = new AtomicBoolean(false);
    private final CopyOnWriteArrayList<Runnable> fatalCloseListeners = new CopyOnWriteArrayList<>();
    private final AtomicLong ack = new AtomicLong(0L);
    private final AtomicLong wireSeq = new AtomicLong(0L);
    private final AtomicLong serverTime = new AtomicLong(0L);
    private final ConcurrentHashMap<Long, PendingRequest> pendingBySeq = new ConcurrentHashMap<>();
    private volatile String fatalSessionReason;

    private record PendingRequest(long seq, String cmd, CompletableFuture<GameCommandResult> future) {
    }

    private JdkWebSocketGameSession(HttpClient httpClient,
                                    GameCredentialParser.GameConnectionSpec spec,
                                    GameSessionProperties properties,
                                    CommandRegistry registry) {
        this.maskedEndpoint = spec.maskedEndpoint();
        this.defaultCommandTimeout = properties.getCommandTimeout() == null
                ? Duration.ofSeconds(8)
                : properties.getCommandTimeout();
        this.registry = registry;

        Duration connectTimeout = properties.getConnectTimeout() == null
                ? Duration.ofSeconds(10)
                : properties.getConnectTimeout();
        try {
            this.webSocket = httpClient.newWebSocketBuilder()
                    .connectTimeout(connectTimeout)
                    .buildAsync(spec.wsUri(), new FrameListener())
                    .get(connectTimeout.toMillis() + 1000L, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            open.set(false);
            throw new GameCommandFailedException("建立游戏连接被中断 (" + maskedEndpoint + ")");
        } catch (TimeoutException e) {
            open.set(false);
            throw new GameCommandFailedException("建立游戏连接超时 (" + maskedEndpoint + ")");
        } catch (ExecutionException e) {
            open.set(false);
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new GameCommandFailedException("建立游戏连接失败 (" + maskedEndpoint + "): "
                    + cause.getClass().getSimpleName());
        }

        this.heartbeatExecutor = startHeartbeat(properties);
    }

    static JdkWebSocketGameSession connect(HttpClient httpClient,
                                           GameCredentialParser.GameConnectionSpec spec,
                                           GameSessionProperties properties) {
        return new JdkWebSocketGameSession(httpClient, spec, properties, CommandRegistry.defaults());
    }

    @Override
    public GameCommandResult send(String cmd, Map<String, Object> params, Duration timeout) {
        if (cmd == null || cmd.isBlank()) {
            throw new GameCommandFailedException("游戏命令名不能为空");
        }
        if (!isOpen()) {
            String fatal = fatalSessionReason;
            if (fatal != null) {
                throw new GameCommandFailedException("游戏会话已失效（请重新扫码登录）: " + fatal);
            }
            throw new GameCommandFailedException("游戏连接已关闭，无法发送命令: " + cmd);
        }
        Duration effectiveTimeout = timeout != null ? timeout : defaultCommandTimeout;
        long timeoutMs = Math.max(200L, effectiveTimeout.toMillis());

        CompletableFuture<GameCommandResult> future = new CompletableFuture<>();
        long assignedSeq;
        boolean written = false;

        synchronized (sendLock) {
            if (!isOpen()) {
                String fatal = fatalSessionReason;
                if (fatal != null) {
                    throw new GameCommandFailedException("游戏会话已失效（请重新扫码登录）: " + fatal);
                }
                throw new GameCommandFailedException("游戏连接已关闭，无法发送命令: " + cmd);
            }
            assignedSeq = wireSeq.get() + 1;
            GameMessage outbound;
            byte[] encoded;
            try {
                outbound = registry.build(cmd, ack.get(), assignedSeq, params, Instant.now());
                encoded = GameEnvelopeCodec.encode(outbound.raw(), Channel.X);
            } catch (IllegalArgumentException e) {
                throw new GameCommandFailedException("构造游戏命令失败 (" + cmd + "): " + e.getMessage());
            }

            PendingRequest pending = new PendingRequest(assignedSeq, cmd.toLowerCase(), future);
            pendingBySeq.put(assignedSeq, pending);
            try {
                webSocket.sendBinary(ByteBuffer.wrap(encoded), true)
                        .get(Math.min(timeoutMs, 5000L), TimeUnit.MILLISECONDS);
                wireSeq.set(assignedSeq);
                written = true;
            } catch (InterruptedException e) {
                pendingBySeq.remove(assignedSeq);
                Thread.currentThread().interrupt();
                throw new GameCommandFailedException("发送游戏命令被中断: " + cmd);
            } catch (TimeoutException | ExecutionException | RuntimeException e) {
                pendingBySeq.remove(assignedSeq);
                throw new GameCommandFailedException("写入游戏连接失败 (" + cmd + "): "
                        + e.getClass().getSimpleName());
            }
        }

        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pendingBySeq.remove(assignedSeq);
            throw new GameCommandUncertainException("命令等待响应超时（结果未知）: " + cmd + " (" + timeoutMs + "ms)");
        } catch (InterruptedException e) {
            pendingBySeq.remove(assignedSeq);
            Thread.currentThread().interrupt();
            if (written) {
                throw new GameCommandUncertainException("命令等待响应被中断（结果未知）: " + cmd);
            }
            throw new GameCommandFailedException("命令执行被中断: " + cmd);
        } catch (ExecutionException e) {
            pendingBySeq.remove(assignedSeq);
            Throwable cause = e.getCause();
            if (cause instanceof GameCommandException gce) {
                throw gce;
            }
            throw new GameCommandUncertainException("命令响应处理异常（结果未知）: " + cmd);
        }
    }

    @Override
    public long serverTime() {
        return serverTime.get();
    }

    @Override
    public long currentAck() {
        return ack.get();
    }

    @Override
    public boolean isOpen() {
        return open.get() && !closed.get();
    }

    @Override
    public void onFatalClose(Runnable listener) {
        if (listener == null) {
            return;
        }
        fatalCloseListeners.add(listener);
        if (fatalCloseDetected.get() && fatalCloseListeners.remove(listener)) {
            runFatalCloseListener(listener);
        }
    }

    @Override
    public boolean isFatalCloseDetected() {
        return fatalCloseDetected.get();
    }

    private void notifyFatalClose() {
        if (!fatalCloseDetected.compareAndSet(false, true)) {
            return;
        }
        for (Runnable listener : fatalCloseListeners) {
            if (fatalCloseListeners.remove(listener)) {
                runFatalCloseListener(listener);
            }
        }
    }

    private void runFatalCloseListener(Runnable listener) {
        try {
            listener.run();
        } catch (RuntimeException e) {
            log.warn("致命游戏会话关闭回调执行失败");
        }
    }

    @Override
    public String maskedEndpoint() {
        return maskedEndpoint;
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        open.set(false);
        if (heartbeatExecutor != null) {
            heartbeatExecutor.shutdownNow();
        }
        failAllPending(new GameCommandUncertainException("游戏连接已主动关闭"));
        try {
            webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(1, TimeUnit.SECONDS);
        } catch (Exception ignored) {
            try {
                webSocket.abort();
            } catch (Exception ignoredAgain) {
                // ignore abort failure
            }
        }
    }

    private ScheduledExecutorService startHeartbeat(GameSessionProperties properties) {
        Duration interval = properties.getHeartbeatInterval();
        if (interval == null || interval.isZero() || interval.isNegative()) {
            return null;
        }
        Duration initial = properties.getHeartbeatInitialDelay() == null
                ? Duration.ofSeconds(3)
                : properties.getHeartbeatInitialDelay();
        ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "xyzw-game-hb");
            t.setDaemon(true);
            return t;
        });
        exec.scheduleAtFixedRate(this::sendHeartbeatSafely,
                Math.max(100L, initial.toMillis()),
                Math.max(200L, interval.toMillis()),
                TimeUnit.MILLISECONDS);
        return exec;
    }

    private void sendHeartbeatSafely() {
        if (!isOpen()) {
            return;
        }
        synchronized (sendLock) {
            if (!isOpen()) {
                return;
            }
            try {
                GameMessage hb = registry.build("heart_beat", ack.get(), 0L, Map.of(), Instant.now());
                byte[] encoded = GameEnvelopeCodec.encode(hb.raw(), Channel.X);
                webSocket.sendBinary(ByteBuffer.wrap(encoded), true).get(2, TimeUnit.SECONDS);
            } catch (Exception e) {
                log.debug("Game session heartbeat failed endpoint={} err={}", maskedEndpoint, e.getClass().getSimpleName());
            }
        }
    }

    private void handleBinaryFrame(byte[] frameBytes) {
        GameMessage message;
        try {
            message = GameEnvelopeCodec.parseMessage(frameBytes);
        } catch (ProtocolDecodeException e) {
            log.debug("Failed to decode game binary frame endpoint={}: {}", maskedEndpoint, e.getMessage());
            return;
        }

        long incomingSeq = message.seq();
        if (incomingSeq > 0) {
            ack.accumulateAndGet(incomingSeq, Math::max);
        }
        long incomingTime = message.time();
        if (incomingTime > 0) {
            serverTime.set(incomingTime);
        }

        if ("_sys/fatal".equalsIgnoreCase(message.cmd())) {
            String hint = extractHint(message);
            String desc = hint != null ? hint : GameErrorCodes.describe(message.code(), null);
            fatalSessionReason = desc;
            open.set(false);
            if (GameErrorCodes.isFatalCloseReason(desc) || GameErrorCodes.isSessionFatalCode(message.code())) {
                notifyFatalClose();
            }
            failAllPending(new GameCommandFailedException(message.code(),
                    "游戏会话已失效（请重新扫码登录）: " + desc));
            return;
        }

        PendingRequest matched = matchPendingRequest(message);
        if (matched == null) {
            return;
        }

        int code = message.code();
        if (code == 0) {
            Object decodedBody = null;
            try {
                decodedBody = message.bodyData();
            } catch (ProtocolDecodeException e) {
                matched.future().completeExceptionally(
                        new GameCommandFailedException("响应体 BON 解码失败 (" + matched.cmd() + ")"));
                return;
            }
            matched.future().complete(new GameCommandResult(
                    message.cmd() != null ? message.cmd() : matched.cmd(),
                    incomingSeq,
                    0,
                    incomingTime,
                    decodedBody,
                    message.raw()
            ));
        } else {
            String hint = extractHint(message);
            String desc = GameErrorCodes.describe(code, hint);
            matched.future().completeExceptionally(
                    new GameCommandFailedException(code, "服务器错误: " + code + " - " + desc));
        }
    }

    private PendingRequest matchPendingRequest(GameMessage message) {
        Object respObj = message.resp();
        Long respSeq = parseNumericResp(respObj);
        if (respSeq != null) {
            // 有编号响应只能按编号精确匹配，避免串台到另一笔请求
            return pendingBySeq.remove(respSeq);
        }
        String respCmd = message.cmd();
        if (respCmd == null && respObj instanceof String s) {
            respCmd = s.toLowerCase();
        }
        if (respCmd == null || respCmd.isBlank()) {
            return null;
        }
        String mappedCmd = LEGACY_RESPONSE_TO_CMD.getOrDefault(respCmd, respCmd);
        for (Map.Entry<Long, PendingRequest> entry : pendingBySeq.entrySet()) {
            PendingRequest req = entry.getValue();
            if (req.cmd().equals(mappedCmd) || req.cmd().equals(respCmd)) {
                if (pendingBySeq.remove(entry.getKey(), req)) {
                    return req;
                }
            }
        }
        return null;
    }

    private static Long parseNumericResp(Object resp) {
        if (resp instanceof Number n) {
            return n.longValue();
        }
        if (resp instanceof String s && s.matches("\\d+")) {
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String extractHint(GameMessage message) {
        Object hint = message.raw().get("hint");
        if (hint instanceof String s && !s.isBlank()) {
            return s;
        }
        Object err = message.error();
        if (err instanceof String s && !s.isBlank()) {
            return s;
        }
        return null;
    }

    private void failAllPending(GameCommandException exception) {
        for (Map.Entry<Long, PendingRequest> entry : pendingBySeq.entrySet()) {
            if (pendingBySeq.remove(entry.getKey(), entry.getValue())) {
                entry.getValue().future().completeExceptionally(exception);
            }
        }
    }

    private final class FrameListener implements WebSocket.Listener {

        private final ByteArrayOutputStream binaryBuffer = new ByteArrayOutputStream();

        @Override
        public void onOpen(WebSocket ws) {
            ws.request(1);
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
            byte[] chunk = new byte[data.remaining()];
            data.get(chunk);
            binaryBuffer.write(chunk, 0, chunk.length);
            if (last) {
                byte[] full = binaryBuffer.toByteArray();
                binaryBuffer.reset();
                handleBinaryFrame(full);
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
            open.set(false);
            String fatalReason = fatalSessionReason;
            if (fatalReason != null) {
                failAllPending(new GameCommandFailedException("游戏会话已失效（请重新扫码登录）: " + fatalReason));
                return null;
            }
            boolean fatal = GameErrorCodes.isFatalCloseReason(reason);
            if (fatal) {
                notifyFatalClose();
            }
            String msg = fatal
                    ? "游戏会话被服务端关闭（凭据可能失效或异地登录）: code=" + statusCode
                    : "游戏连接已断开: code=" + statusCode;
            failAllPending(new GameCommandUncertainException(msg));
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            open.set(false);
            failAllPending(new GameCommandUncertainException(
                    "游戏连接异常断开: " + (error == null ? "unknown" : error.getClass().getSimpleName())));
        }
    }
}
