package com.xyzw.helper.service;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.exception.ThrowUtils;
import com.xyzw.helper.gameprotocol.GameEnvelopeCodec;
import com.xyzw.helper.integration.wechat.WechatGameGateway;
import com.xyzw.helper.mapper.GameRoleMapper;
import com.xyzw.helper.model.dto.TokenImportEntry;
import com.xyzw.helper.model.dto.TokenSummaryView;
import com.xyzw.helper.model.dto.WechatQrConfirmRequest;
import com.xyzw.helper.model.dto.WechatQrRoleView;
import com.xyzw.helper.model.dto.WechatQrSessionView;
import com.xyzw.helper.model.entity.GameRoleEntity;
import com.xyzw.helper.security.TokenCipher;
import com.xyzw.helper.security.WechatQrRateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 微信扫码获取游戏 Token 业务（Phase 4 T1 · 方案 A）。
 * 安全红线：
 * 1. 所有接口严格校验 Redis 临时会话归属 userId（不匹配统一 404）；
 * 2. 扫码确认后 combUser 经 TokenCipher(AAD=userId:sessionId:wxqr_comb_user) 加密暂存 Redis，TTL 300s；
 * 3. 响应与日志永不返回 wxCode、combUser 或明文凭据；确认入库成功后立即销毁临时会话。
 */
@Service
public class WechatQrService {

    private static final Logger log = LoggerFactory.getLogger(WechatQrService.class);
    static final String PLATFORM_WECHAT = "wechat";
    static final String COMB_USER_FIELD = "wxqr_comb_user";
    static final Duration PENDING_TTL = Duration.ofSeconds(180);
    static final Duration SCANNED_MIN_TTL = Duration.ofSeconds(60);
    static final Duration CONFIRMED_TTL = Duration.ofSeconds(300);
    private static final String REDIS_KEY_PREFIX = "wxqr:session:";
    private static final SecureRandom RANDOM = new SecureRandom();
    /** 按 sessionId 串行化 pollSession，避免并发长轮询在 405 消费 wxUuid 后把已 CONFIRMED 会话误删。 */
    private final ConcurrentHashMap<UUID, Object> sessionPollLocks = new ConcurrentHashMap<>();

    private final WechatGameGateway gateway;
    private final WechatQrRateLimiter rateLimiter;
    private final TokenCipher tokenCipher;
    private final TokenVaultService tokenVaultService;
    private final GameRoleMapper gameRoleMapper;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public WechatQrService(WechatGameGateway gateway,
                           WechatQrRateLimiter rateLimiter,
                           TokenCipher tokenCipher,
                           TokenVaultService tokenVaultService,
                           GameRoleMapper gameRoleMapper,
                           StringRedisTemplate redis,
                           ObjectMapper objectMapper,
                           TransactionTemplate transactionTemplate) {
        this.gateway = gateway;
        this.rateLimiter = rateLimiter;
        this.tokenCipher = tokenCipher;
        this.tokenVaultService = tokenVaultService;
        this.gameRoleMapper = gameRoleMapper;
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
    }

    /** 创建微信扫码会话：限流 → 拉取微信二维码（后端转为 data URL）→ 写 Redis（TTL 120s）。 */
    public WechatQrSessionView createSession(UUID userId) {
        var decision = rateLimiter.acquire(userId);
        if (!decision.allowed()) {
            throw new BusinessException(ErrorCode.WECHAT_QR_RATE_LIMITED,
                    ErrorCode.WECHAT_QR_RATE_LIMITED.getMessage(), decision.retryAfterSeconds());
        }
        WechatGameGateway.QrFetchResult qr = gateway.fetchQrCode();
        UUID sessionId = UUID.randomUUID();
        long expiresAt = System.currentTimeMillis() + PENDING_TTL.toMillis();
        StoredSession stored = new StoredSession(
                sessionId.toString(),
                userId.toString(),
                qr.wxUuid(),
                "PENDING",
                null,
                List.of(),
                null,
                expiresAt);
        saveSession(sessionId, stored, PENDING_TTL);
        return new WechatQrSessionView(sessionId, "PENDING", qr.qrImageDataUrl(),
                PENDING_TTL.toSeconds(), null, List.of());
    }

    /**
     * 查询扫码状态：
     * - 已处于 CONFIRMED：直接返回角色列表（不再重复调用微信与 Hortor）；
     * - PENDING / SCANNED：向微信查询状态；若确认（405）则立即在后端完成 Hortor 登录与角色列表拉取，
     *   加密暂存 combUser 到 Redis（TTL 300s），并返回脱敏角色列表。
     */
    public WechatQrSessionView pollSession(UUID userId, UUID sessionId) {
        // 先快速校验归属与已确认态，避免不必要的锁竞争
        StoredSession initial = requireOwnedSession(userId, sessionId);
        if ("CONFIRMED".equals(initial.status())) {
            return toView(sessionId, initial);
        }
        if ("EXPIRED".equals(initial.status())) {
            return new WechatQrSessionView(sessionId, "EXPIRED", null, 0, null, List.of());
        }

        Object lock = sessionPollLocks.computeIfAbsent(sessionId, ignored -> new Object());
        synchronized (lock) {
            StoredSession session = requireOwnedSession(userId, sessionId);
            if ("CONFIRMED".equals(session.status())) {
                return toView(sessionId, session);
            }
            if ("EXPIRED".equals(session.status())) {
                return new WechatQrSessionView(sessionId, "EXPIRED", null, 0, null, List.of());
            }

            Integer lastErrCode = "SCANNED".equals(session.status()) ? 404 : null;
            long pollStartNs = System.nanoTime();
            WechatGameGateway.QrPollResult poll = gateway.pollQrStatus(session.wxUuid(), lastErrCode);
            long pollMs = (System.nanoTime() - pollStartNs) / 1_000_000L;
            // 写回/删除前再次确认最新状态，防止多实例并发把已 CONFIRMED 会话误删或降级
            StoredSession latest = readOwnedSessionOrNull(userId, sessionId);
            if (latest != null && "CONFIRMED".equals(latest.status())) {
                return toView(sessionId, latest);
            }

            if (poll.status() == WechatGameGateway.PollStatus.EXPIRED) {
                deleteSession(sessionId);
                sessionPollLocks.remove(sessionId, lock);
                return new WechatQrSessionView(sessionId, "EXPIRED", null, 0, null, List.of());
            }
            if (poll.status() == WechatGameGateway.PollStatus.SCANNED) {
                long remainMs = Math.max(SCANNED_MIN_TTL.toMillis(),
                        session.expiresAtEpochMs() - System.currentTimeMillis());
                long nextExpiresAt = System.currentTimeMillis() + remainMs;
                StoredSession updated = new StoredSession(
                        session.sessionId(), session.userId(), session.wxUuid(),
                        "SCANNED", null, List.of(), null, nextExpiresAt);
                saveSession(sessionId, updated, Duration.ofMillis(remainMs));
                return toView(sessionId, updated);
            }
            if (poll.status() == WechatGameGateway.PollStatus.CONFIRMED) {
                long hortorStartNs = System.nanoTime();
                Map<String, Object> combUser = gateway.loginHortor(poll.code());
                long hortorMs = (System.nanoTime() - hortorStartNs) / 1_000_000L;

                long rolesStartNs = System.nanoTime();
                byte[] loginBin = GameEnvelopeCodec.encodeLx(buildLoginPayload(combUser, null));
                List<WechatQrRoleView> roles = gateway.fetchServerRoles(loginBin).stream()
                        .map(WechatQrService::toRoleView)
                        .toList();
                long rolesMs = (System.nanoTime() - rolesStartNs) / 1_000_000L;

                String encryptedCombUser = encryptCombUser(userId, sessionId, combUser);
                long expiresAt = System.currentTimeMillis() + CONFIRMED_TTL.toMillis();
                StoredSession confirmed = new StoredSession(
                        session.sessionId(), session.userId(), session.wxUuid(),
                        "CONFIRMED", poll.nickname(), roles, encryptedCombUser, expiresAt);
                saveSession(sessionId, confirmed, CONFIRMED_TTL);
                log.info("WeChat QR confirmed: session={} pollMs={} hortorMs={} rolesMs={} roleCount={}",
                        sessionId.toString().substring(0, 8), pollMs, hortorMs, rolesMs, roles.size());
                return toView(sessionId, confirmed);
            }
            return toView(sessionId, session);
        }
    }

    /**
     * 确认导入选中角色：校验归属与 CONFIRMED 状态 → 逐角色向游戏登录服换取凭据 →
     * 同一数据库事务内加密写 game_tokens + game_roles + audit_logs → 销毁 Redis 临时会话。
     */
    public List<TokenSummaryView> confirmSession(UUID userId, UUID sessionId, WechatQrConfirmRequest request) {
        StoredSession session = requireOwnedSession(userId, sessionId);
        ThrowUtils.throwIf(!"CONFIRMED".equals(session.status()) || session.encryptedCombUser() == null,
                ErrorCode.WECHAT_QR_SESSION_NOT_CONFIRMED);

        Map<String, WechatQrRoleView> roleLookup = new LinkedHashMap<>();
        for (WechatQrRoleView role : session.roles()) {
            roleLookup.put(roleCompositeKey(role.roleId(), role.serverId()), role);
        }

        Set<String> seenSelections = new HashSet<>();
        List<SelectedRolePlan> plans = new ArrayList<>(request.selections().size());
        for (WechatQrConfirmRequest.Selection sel : request.selections()) {
            String key = roleCompositeKey(sel.roleId().trim(), sel.serverId());
            ThrowUtils.throwIf(!seenSelections.add(key), ErrorCode.VALIDATION_FAILED, "请勿重复勾选同一角色");
            WechatQrRoleView matched = roleLookup.get(key);
            ThrowUtils.throwIf(matched == null, ErrorCode.VALIDATION_FAILED, "所选角色不在本次扫码结果中");
            String accountName = sel.accountName().trim();
            ThrowUtils.throwIf(accountName.isEmpty(), ErrorCode.VALIDATION_FAILED, "账号名称不能为空");
            plans.add(new SelectedRolePlan(matched, accountName));
        }

        if (request.targetTokenId() != null) {
            ThrowUtils.throwIf(plans.size() != 1, ErrorCode.VALIDATION_FAILED,
                    "扫码续期必须且只能选择一个角色");
            SelectedRolePlan renewal = plans.get(0);
            tokenVaultService.validateRenewalTarget(userId, request.targetTokenId(),
                    renewal.role().roleId(), renewal.role().serverName());
        }

        // 外部 HTTP 换取凭据在数据库事务之外执行，避免长占数据库连接池
        Map<String, Object> combUser = decryptCombUser(userId, sessionId, session.encryptedCombUser());
        List<TokenImportEntry> entries = new ArrayList<>(plans.size());
        for (SelectedRolePlan plan : plans) {
            byte[] roleBin = GameEnvelopeCodec.encodeLx(buildLoginPayload(combUser, plan.role().serverId()));
            Map<String, Object> authData = gateway.exchangeRoleAuth(roleBin);
            String credentialJson = buildCredentialJson(authData);
            ThrowUtils.throwIf(credentialJson.length() > 2048,
                    ErrorCode.WECHAT_QR_UPSTREAM_FAILED, "游戏凭据长度超出限制");
            entries.add(new TokenImportEntry(PLATFORM_WECHAT, plan.accountName(), credentialJson));
        }

        List<TokenSummaryView> imported = transactionTemplate.execute(txStatus -> {
            if (request.targetTokenId() != null) {
                SelectedRolePlan renewal = plans.get(0);
                return List.of(tokenVaultService.rotateExpiredCredential(
                        userId, request.targetTokenId(), entries.get(0).credential(),
                        renewal.role().roleId(), renewal.role().serverName()));
            }
            List<TokenSummaryView> views = tokenVaultService.confirmImportEntries(userId, entries, "wechat_qr");
            for (int i = 0; i < views.size(); i++) {
                WechatQrRoleView roleInfo = plans.get(i).role();
                GameRoleEntity roleEntity = new GameRoleEntity();
                roleEntity.setId(UUID.randomUUID());
                roleEntity.setTokenId(views.get(i).id());
                roleEntity.setRoleKey(roleInfo.roleId());
                roleEntity.setNickname(roleInfo.name());
                roleEntity.setServer(roleInfo.serverName());
                gameRoleMapper.insertSelective(roleEntity);
            }
            return views;
        });

        // 数据库提交成功后再销毁临时会话
        deleteSession(sessionId);
        return imported == null ? List.of() : imported;
    }

    /** 主动取消扫码会话：归属校验后删除 Redis 键；不存在或非本人返回 404。 */
    public void cancelSession(UUID userId, UUID sessionId) {
        requireOwnedSession(userId, sessionId);
        deleteSession(sessionId);
    }

    private StoredSession requireOwnedSession(UUID userId, UUID sessionId) {
        StoredSession stored = readOwnedSessionOrNull(userId, sessionId);
        ThrowUtils.throwIf(stored == null, ErrorCode.WECHAT_QR_SESSION_NOT_FOUND);
        return stored;
    }

    private StoredSession readOwnedSessionOrNull(UUID userId, UUID sessionId) {
        String raw = redis.opsForValue().get(redisKey(sessionId));
        if (raw == null || raw.isBlank()) {
            return null;
        }
        StoredSession stored;
        try {
            stored = objectMapper.readValue(raw, StoredSession.class);
        } catch (RuntimeException e) {
            deleteSession(sessionId);
            return null;
        }
        if (stored == null || !userId.toString().equals(stored.userId())) {
            return null;
        }
        return stored;
    }

    private void saveSession(UUID sessionId, StoredSession stored, Duration ttl) {
        try {
            String json = objectMapper.writeValueAsString(stored);
            redis.opsForValue().set(redisKey(sessionId), json, ttl);
        } catch (RuntimeException e) {
            throw new IllegalStateException("扫码会话写入失败", e);
        }
    }

    private void deleteSession(UUID sessionId) {
        redis.delete(redisKey(sessionId));
        sessionPollLocks.remove(sessionId);
    }

    private String encryptCombUser(UUID userId, UUID sessionId, Map<String, Object> combUser) {
        try {
            byte[] plain = objectMapper.writeValueAsString(combUser).getBytes(StandardCharsets.UTF_8);
            byte[] cipher = tokenCipher.encrypt(userId, sessionId, COMB_USER_FIELD, plain);
            return Base64.getEncoder().encodeToString(cipher);
        } catch (RuntimeException e) {
            throw new IllegalStateException("扫码凭据加密失败", e);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> decryptCombUser(UUID userId, UUID sessionId, String encryptedBase64) {
        try {
            byte[] cipher = Base64.getDecoder().decode(encryptedBase64);
            byte[] plain = tokenCipher.decrypt(userId, sessionId, COMB_USER_FIELD, cipher);
            return objectMapper.readValue(new String(plain, StandardCharsets.UTF_8), LinkedHashMap.class);
        } catch (RuntimeException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "扫码会话凭据解密失败");
        }
    }

    private String buildCredentialJson(Map<String, Object> authData) {
        Map<String, Object> merged = new LinkedHashMap<>();
        if (authData != null) {
            merged.putAll(authData);
        }
        long now = System.currentTimeMillis();
        merged.put("sessId", now * 100L + RANDOM.nextInt(100));
        merged.put("connId", now + RANDOM.nextInt(10));
        merged.put("isRestore", 0);
        try {
            return objectMapper.writeValueAsString(merged);
        } catch (RuntimeException e) {
            throw new IllegalStateException("角色凭据序列化失败", e);
        }
    }

    private static Map<String, Object> buildLoginPayload(Map<String, Object> combUser, Long serverId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("platform", "hortor");
        payload.put("platformExt", "mix");
        payload.put("info", combUser);
        payload.put("serverId", serverId);
        payload.put("scene", 0);
        payload.put("referrerInfo", "");
        return payload;
    }

    private static WechatQrSessionView toView(UUID sessionId, StoredSession stored) {
        long remainSeconds = Math.max(0L, (stored.expiresAtEpochMs() - System.currentTimeMillis() + 999L) / 1000L);
        return new WechatQrSessionView(
                sessionId,
                stored.status(),
                null,
                remainSeconds,
                stored.nickname(),
                stored.roles() == null ? List.of() : stored.roles());
    }

    private static WechatQrRoleView toRoleView(WechatGameGateway.WechatGameRole role) {
        return new WechatQrRoleView(role.roleId(), role.serverId(), role.serverNum(),
                role.roleIndex(), role.serverName(), role.name(), role.power());
    }

    private static String roleCompositeKey(String roleId, long serverId) {
        return roleId + "@" + serverId;
    }

    private static String redisKey(UUID sessionId) {
        return REDIS_KEY_PREFIX + sessionId;
    }

    private record SelectedRolePlan(WechatQrRoleView role, String accountName) {
    }

    private record StoredSession(
            String sessionId,
            String userId,
            String wxUuid,
            String status,
            String nickname,
            List<WechatQrRoleView> roles,
            String encryptedCombUser,
            long expiresAtEpochMs) {
    }
}
