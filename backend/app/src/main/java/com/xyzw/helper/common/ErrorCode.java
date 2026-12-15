package com.xyzw.helper.common;

/**
 * 统一错误码：code 与 HTTP 状态语义一致（见 docs/03-AUTH-DESIGN.md §4）。
 */
public enum ErrorCode {

    OK(HttpStatusHolder.OK, "成功"),

    // 401
    AUTH_ACCESS_EXPIRED(HttpStatusHolder.UNAUTHORIZED, "访问令牌已过期"),
    AUTH_REFRESH_INVALID(HttpStatusHolder.UNAUTHORIZED, "刷新凭证无效"),
    AUTH_SESSION_REVOKED(HttpStatusHolder.UNAUTHORIZED, "会话已失效，请重新登录"),
    AUTH_UNAUTHENTICATED(HttpStatusHolder.UNAUTHORIZED, "未登录"),
    BAD_CREDENTIALS(HttpStatusHolder.UNAUTHORIZED, "账号或密码错误"),

    // 403
    AUTH_FORBIDDEN(HttpStatusHolder.FORBIDDEN, "权限不足"),
    AUTH_CSRF_INVALID(HttpStatusHolder.FORBIDDEN, "CSRF 校验失败"),
    ACCOUNT_DISABLED(HttpStatusHolder.FORBIDDEN, "账号已禁用"),

    // 423 / 429
    LOGIN_LOCKED(HttpStatusHolder.LOCKED, "登录尝试过于频繁"),
    RATE_LIMITED(HttpStatusHolder.TOO_MANY_REQUESTS, "请求过于频繁"),

    // 请求协议错误
    BAD_REQUEST(HttpStatusHolder.BAD_REQUEST, "请求参数格式不正确"),
    METHOD_NOT_ALLOWED(405, "请求方法不支持"),
    NOT_ACCEPTABLE(406, "不支持请求的响应格式"),
    UNSUPPORTED_MEDIA_TYPE(415, "不支持请求的内容类型"),

    // 400
    OLD_PASSWORD_INCORRECT(HttpStatusHolder.BAD_REQUEST, "原密码不正确"),
    PASSWORD_UNCHANGED(HttpStatusHolder.BAD_REQUEST, "新密码不能与原密码相同"),

    // 404 / 409
    NOT_FOUND(HttpStatusHolder.NOT_FOUND, "资源不存在"),
    USER_NOT_FOUND(HttpStatusHolder.NOT_FOUND, "用户不存在"),
    USERNAME_TAKEN(HttpStatusHolder.CONFLICT, "用户名已被占用"),

    // 422 / 500
    VALIDATION_FAILED(HttpStatusHolder.UNPROCESSABLE_ENTITY, "参数校验失败"),
    INTERNAL_ERROR(HttpStatusHolder.INTERNAL_SERVER_ERROR, "服务器内部错误");

    private final int httpStatus;
    private final String message;

    ErrorCode(int httpStatus, String message) {
        this.httpStatus = httpStatus;
        this.message = message;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getMessage() {
        return message;
    }

    /** 避免枚举常量中直接依赖 Spring 类名过长的折中写法。 */
    static final class HttpStatusHolder {
        static final int OK = 200;
        static final int UNAUTHORIZED = 401;
        static final int FORBIDDEN = 403;
        static final int BAD_REQUEST = 400;
        static final int NOT_FOUND = 404;
        static final int CONFLICT = 409;
        static final int LOCKED = 423;
        static final int TOO_MANY_REQUESTS = 429;
        static final int UNPROCESSABLE_ENTITY = 422;
        static final int INTERNAL_SERVER_ERROR = 500;

        private HttpStatusHolder() {
        }
    }
}
