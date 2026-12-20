package com.xyzw.helper.service;

import com.xyzw.helper.mapper.GameTokenMapper;
import com.xyzw.helper.notification.NotificationEventService;
import com.xyzw.helper.support.AuditRecorder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** 游戏凭据失效写回：只有 ACTIVE → EXPIRED 实际更新 1 行时才写一次 TOKEN_EXPIRED 审计。 */
@Service
public class TokenExpiryService {

    public static final String SOURCE_GAME_COMMAND = "game_command";
    public static final String SOURCE_GAME_WS_CLOSE = "game_ws_close";

    private final GameTokenMapper tokenMapper;
    private final AuditRecorder auditRecorder;
    private final NotificationEventService notificationEventService;

    public TokenExpiryService(GameTokenMapper tokenMapper, AuditRecorder auditRecorder,
                              NotificationEventService notificationEventService) {
        this.tokenMapper = tokenMapper;
        this.auditRecorder = auditRecorder;
        this.notificationEventService = notificationEventService;
    }

    @Transactional
    public boolean markExpired(UUID userId, UUID tokenId, String source, String command, String errorCode) {
        if (!SOURCE_GAME_COMMAND.equals(source) && !SOURCE_GAME_WS_CLOSE.equals(source)) {
            throw new IllegalArgumentException("不支持的 Token 过期来源");
        }
        if (tokenMapper.markExpired(tokenId, userId) != 1) {
            return false;
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("source", source);
        if (command != null && !command.isBlank()) {
            detail.put("command", command);
        }
        if (errorCode != null && !errorCode.isBlank()) {
            detail.put("errorCode", errorCode);
        }
        auditRecorder.record(userId, "TOKEN_EXPIRED", "game_token", tokenId.toString(), detail);
        notificationEventService.enqueueTokenExpired(userId, tokenId, errorCode);
        return true;
    }
}
