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

    /** 注册致命关闭回调；实现方必须在 onClose 命中致命原因时立即通知。 */
    default void onFatalClose(Runnable listener) {
        // Optional for lightweight test doubles.
    }

    /** 是否已观察到致命关闭；用于晚注册 listener 时立即补发。 */
    default boolean isFatalCloseDetected() {
        return false;
    }

    String maskedEndpoint();

    @Override
    void close();
}
