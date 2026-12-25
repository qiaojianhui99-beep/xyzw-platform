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
    FORBIDDEN_OWNER(HttpStatusHolder.FORBIDDEN, "无权访问该资源"),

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
    TOKEN_NOT_FOUND(HttpStatusHolder.NOT_FOUND, "Token 不存在"),
    TOKEN_DUPLICATE(HttpStatusHolder.CONFLICT, "Token 已存在，请勿重复导入"),
    TOKEN_RENEWAL_NOT_ALLOWED(HttpStatusHolder.CONFLICT, "仅已过期 Token 支持微信扫码续期"),
    TOKEN_REVEAL_RATE_LIMITED(HttpStatusHolder.TOO_MANY_REQUESTS, "明文查看过于频繁"),
    TOKEN_GROUP_NOT_FOUND(HttpStatusHolder.NOT_FOUND, "Token 分组不存在"),
    TOKEN_GROUP_NAME_TAKEN(HttpStatusHolder.CONFLICT, "分组名称已存在"),
    GAME_ROLE_NOT_FOUND(HttpStatusHolder.NOT_FOUND, "游戏角色不存在"),
    GAME_ROLE_DUPLICATE(HttpStatusHolder.CONFLICT, "该 Token 下角色标识已存在"),
    TASK_TEMPLATE_NOT_FOUND(HttpStatusHolder.NOT_FOUND, "任务模板不存在"),
    TASK_TEMPLATE_IN_USE(HttpStatusHolder.CONFLICT, "任务模板仍被计划任务引用"),
    SCHEDULED_TASK_NOT_FOUND(HttpStatusHolder.NOT_FOUND, "计划任务不存在"),
    TASK_STATE_TRANSITION_INVALID(HttpStatusHolder.CONFLICT, "计划任务状态流转不合法"),
    TASK_RUN_NOT_FOUND(HttpStatusHolder.NOT_FOUND, "任务运行不存在"),
    BATCH_RUN_DUPLICATE(HttpStatusHolder.CONFLICT, "本次批量请求已提交，请查看执行记录"),
    TASK_RUN_DUPLICATE(HttpStatusHolder.CONFLICT, "该计划时间已生成运行记录"),
    RUN_STATE_TRANSITION_INVALID(HttpStatusHolder.CONFLICT, "任务运行状态流转不合法"),
    SSE_NOT_IMPLEMENTED(HttpStatusHolder.NOT_IMPLEMENTED, "实时日志推送尚未实装"),
    STORAGE_NOT_FOUND(HttpStatusHolder.NOT_FOUND, "存储键不存在"),
    STORAGE_VERSION_CONFLICT(HttpStatusHolder.CONFLICT, "存储版本冲突，请基于最新版重试"),
    STORAGE_SENSITIVE_KEY(HttpStatusHolder.UNPROCESSABLE_ENTITY, "该键属于敏感键，禁止云同步"),

    // 微信扫码获取 Token（Phase 4 T1）
    WECHAT_QR_RATE_LIMITED(HttpStatusHolder.TOO_MANY_REQUESTS, "获取微信登录二维码过于频繁"),
    WECHAT_QR_SESSION_NOT_FOUND(HttpStatusHolder.NOT_FOUND, "扫码会话不存在或已过期"),
    WECHAT_QR_SESSION_NOT_CONFIRMED(HttpStatusHolder.CONFLICT, "微信扫码尚未确认，无法导入角色"),
    WECHAT_QR_UPSTREAM_FAILED(HttpStatusHolder.BAD_GATEWAY, "微信或游戏登录上游接口异常"),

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
        static final int NOT_IMPLEMENTED = 501;
        static final int BAD_GATEWAY = 502;

        private HttpStatusHolder() {
        }
    }
}
