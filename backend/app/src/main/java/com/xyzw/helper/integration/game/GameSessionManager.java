package com.xyzw.helper.integration.game;

import com.xyzw.helper.mapper.GameTokenMapper;
import com.xyzw.helper.metrics.XyzwMetrics;
import com.xyzw.helper.model.entity.GameTokenEntity;
import com.xyzw.helper.security.TokenCipher;
import com.xyzw.helper.service.TokenExpiryService;
import com.xyzw.helper.task.RunCanceledException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Worker 侧游戏会话管理器：
 * - 经 TokenCipher 受控解密归属用户的 ACTIVE 游戏凭据（不绕过保险箱、不输出任何明文）；
 * - 全局 Semaphore 限制同时活跃的外部游戏 WSS 连接数（对齐旧版 connectionQueue.maxActive）；
 * - 按 Run 作用域复用同一账号的已建立连接，Run 结束在 finally 中统一释放连接与槽位。
 */
@Component
public class GameSessionManager {

    private static final Logger log = LoggerFactory.getLogger(GameSessionManager.class);
    private static final String CREDENTIAL_FIELD = "credential";

    private final GameTokenMapper tokenMapper;
    private final TokenCipher tokenCipher;
    private final GameSessionFactory sessionFactory;
    private final GameSessionProperties properties;
    private final ObjectMapper objectMapper;
    private final TokenExpiryService tokenExpiryService;
    private final XyzwMetrics metrics;
    private final Semaphore sessionSlots;
    private final int maxSessions;

    public GameSessionManager(GameTokenMapper tokenMapper,
                              TokenCipher tokenCipher,
                              GameSessionFactory sessionFactory,
                              GameSessionProperties properties,
                              ObjectMapper objectMapper,
                              TokenExpiryService tokenExpiryService,
                              XyzwMetrics metrics) {
        this.tokenMapper = tokenMapper;
        this.tokenCipher = tokenCipher;
        this.sessionFactory = sessionFactory;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.tokenExpiryService = tokenExpiryService;
        this.metrics = metrics;
        this.maxSessions = Math.max(1, properties.getMaxConcurrentSessions());
        this.sessionSlots = new Semaphore(maxSessions, true);
    }

    /** 当前进程内已占用（含正在建立）的游戏会话槽位数，供 Prometheus Gauge 读取。 */
    public int activeSessionCount() {
        return Math.max(0, maxSessions - sessionSlots.availablePermits());
    }

    public RunSessionScope openScope(UUID userId) {
        return new RunSessionScope(userId);
    }

    public long commandDelayMs() {
        return properties.getCommandDelay() == null ? 500L : Math.max(0L, properties.getCommandDelay().toMillis());
    }

    public final class RunSessionScope implements AutoCloseable {

        private final UUID userId;
        private final Map<UUID, ManagedSession> sessions = new LinkedHashMap<>();

        private RunSessionScope(UUID userId) {
            this.userId = userId;
        }

        /** 获取或建立指定 Token 的活跃游戏会话；返回会话与账号显示名（用于安全日志）。 */
        public AccountSession acquire(UUID tokenId, BooleanSupplier activeCheck) {
            ManagedSession existing = sessions.get(tokenId);
            if (existing != null) {
                if (existing.session().isOpen()) {
                    return new AccountSession(userId, tokenId, existing.accountName(), existing.session());
                }
                closeManaged(tokenId, existing);
            }

            GameTokenEntity token = tokenMapper.findActiveOwnedById(tokenId, userId);
            if (token == null) {
                throw new GameCommandFailedException("目标游戏凭据不存在、非本人归属或已吊销: " + tokenId);
            }

            String rawCredential;
            try {
                byte[] plain = tokenCipher.decrypt(userId, tokenId, CREDENTIAL_FIELD, token.getCredential());
                rawCredential = new String(plain, StandardCharsets.UTF_8);
            } catch (TokenCipher.TokenDecryptionException e) {
                throw new GameCommandFailedException("目标游戏凭据解密失败: " + token.getAccountName());
            }

            GameCredentialParser.GameConnectionSpec spec = GameCredentialParser.parse(
                    rawCredential,
                    properties.getWsBaseUrl(),
                    properties.getAllowedWsHosts(),
                    objectMapper);

            acquireSlot(activeCheck);
            GameSession session;
            try {
                session = new MeteredGameSession(sessionFactory.open(spec), metrics);
            } catch (RuntimeException e) {
                sessionSlots.release();
                throw e;
            }

            try {
                tokenMapper.touchLastUsed(tokenId, userId);
            } catch (RuntimeException e) {
                log.debug("Failed to update token last_used_at tokenId={}", tokenId);
            }

            session.onFatalClose(() -> {
                try {
                    tokenExpiryService.markExpired(userId, tokenId,
                            TokenExpiryService.SOURCE_GAME_WS_CLOSE, null, null);
                } catch (RuntimeException e) {
                    log.warn("游戏会话致命关闭后的 Token 过期写回失败");
                }
            });
            ManagedSession managed = new ManagedSession(token.getAccountName(), session);
            sessions.put(tokenId, managed);
            return new AccountSession(userId, tokenId, managed.accountName(), session);
        }

        @Override
        public void close() {
            for (Map.Entry<UUID, ManagedSession> entry : Map.copyOf(sessions).entrySet()) {
                closeManaged(entry.getKey(), entry.getValue());
            }
            sessions.clear();
        }

        private void closeManaged(UUID tokenId, ManagedSession managed) {
            sessions.remove(tokenId);
            try {
                managed.session().close();
            } catch (RuntimeException e) {
                log.debug("Error closing game session tokenId={}", tokenId);
            } finally {
                sessionSlots.release();
            }
        }

        private void acquireSlot(BooleanSupplier activeCheck) {
            while (true) {
                if (activeCheck != null && !activeCheck.getAsBoolean()) {
                    throw new RunCanceledException("等待游戏连接槽位期间任务已取消");
                }
                try {
                    if (sessionSlots.tryAcquire(100, TimeUnit.MILLISECONDS)) {
                        return;
                    }
                    // 步骤按账号串行执行。槽位耗尽时释放本次执行已闲置的连接，
                    // 避免持有全部槽位又等待下一个账号，尤其是目标数大于并发上限时。
                    if (!sessions.isEmpty()) {
                        var idle = sessions.entrySet().iterator().next();
                        closeManaged(idle.getKey(), idle.getValue());
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RunCanceledException("等待游戏连接槽位被中断");
                }
            }
        }
    }

    private record ManagedSession(String accountName, GameSession session) {
    }

    public record AccountSession(UUID userId, UUID tokenId, String accountName, GameSession session) {
    }
}
