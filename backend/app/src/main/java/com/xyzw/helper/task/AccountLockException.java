package com.xyzw.helper.task;

/** 同账号分布式锁失败（获取超时、Redis 不可用等），发生在任何游戏命令之前。 */
public class AccountLockException extends RuntimeException {

    private final String errorCode;

    public AccountLockException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public AccountLockException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String errorCode() {
        return errorCode;
    }
}
