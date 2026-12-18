package com.xyzw.helper.integration.game;

import java.time.Duration;
import java.util.Map;

/** 单个游戏账号的实时 WebSocket 会话抽象。 */
public interface GameSession extends AutoCloseable {

    GameCommandResult send(String cmd, Map<String, Object> params, Duration timeout);

    default GameCommandResult send(String cmd, Map<String, Object> params) {
        return send(cmd, params, null);
    }

    long serverTime();

    long currentAck();

    boolean isOpen();

    String maskedEndpoint();

    @Override
    void close();
}
