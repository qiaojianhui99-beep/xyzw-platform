package com.xyzw.helper.integration.game;

/** 游戏会话命令执行异常基类。 */
public abstract class GameCommandException extends RuntimeException {

    protected GameCommandException(String message) {
        super(message);
    }

    protected GameCommandException(String message, Throwable cause) {
        super(message, cause);
    }
}
