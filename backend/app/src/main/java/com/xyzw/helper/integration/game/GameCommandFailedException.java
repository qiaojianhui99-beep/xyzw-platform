package com.xyzw.helper.integration.game;

/**
 * 明确失败异常：命令未发出、参数非法、连接建立失败或服务端明确返回非 0 业务错误码。
 */
public class GameCommandFailedException extends GameCommandException {

    private final Integer serverCode;

    public GameCommandFailedException(String message) {
        super(message);
        this.serverCode = null;
    }

    public GameCommandFailedException(String message, Throwable cause) {
        super(message, cause);
        this.serverCode = null;
    }

    public GameCommandFailedException(int serverCode, String message) {
        super(message);
        this.serverCode = serverCode;
    }

    public Integer serverCode() {
        return serverCode;
    }
}
