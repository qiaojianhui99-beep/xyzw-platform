package com.xyzw.helper.service;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.config.XyzwSecurityProperties;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.exception.ThrowUtils;
import com.xyzw.helper.mapper.RoleMapper;
import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.mapper.UserRoleMapper;
import com.xyzw.helper.metrics.XyzwMetrics;
import com.xyzw.helper.model.dto.AuthPayload;
import com.xyzw.helper.model.dto.LoginRequest;
import com.xyzw.helper.model.dto.PasswordChangeRequest;
import com.xyzw.helper.model.dto.RegisterRequest;
import com.xyzw.helper.model.dto.RegisterResult;
import com.xyzw.helper.model.dto.UserView;
import com.xyzw.helper.model.entity.UserEntity;
import com.xyzw.helper.model.entity.UserRoleEntity;
import com.xyzw.helper.persistence.UserRepository;
import com.xyzw.helper.security.JwtTokenProvider;
import com.xyzw.helper.security.RedisAuthRateLimiter;
import com.xyzw.helper.security.RedisRefreshSessionStore;
import com.xyzw.helper.security.RefreshToken;
import com.xyzw.helper.support.AuditRecorder;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.util.WebUtils;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 认证业务（T3/T5）：注册、登录、刷新轮换、退出。
 * 安全基线：密码只存 BCrypt；Refresh 只存 SHA-256(secret)；错误响应不泄露账号存在性。
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    public static final String REFRESH_COOKIE_NAME = "xyzw_refresh";
    private static final String REFRESH_COOKIE_PATH = "/api/v1/auth";

    /** 用户不存在时等时校验的固定 dummy 哈希，保持与真实校验相同的时序特征。 */
    private static final String DUMMY_HASH =
            new BCryptPasswordEncoder(10).encode("xyzw-dummy-" + UUID.randomUUID());

    private final UserMapper userMapper;
    private final UserRoleMapper userRoleMapper;
    private final RoleMapper roleMapper;
    private final UserRepository userRepository;
    private final RedisRefreshSessionStore sessionStore;
    private final RedisAuthRateLimiter rateLimiter;
    private final JwtTokenProvider jwtTokenProvider;
    private final XyzwSecurityProperties securityProperties;
    private final PasswordEncoder passwordEncoder;
    private final boolean bootstrapAdminFirstUser;
    private final AuditRecorder auditRecorder;
    private final XyzwMetrics metrics;

    public AuthService(UserMapper userMapper, UserRoleMapper userRoleMapper, RoleMapper roleMapper,
                       UserRepository userRepository, RedisRefreshSessionStore sessionStore,
                       RedisAuthRateLimiter rateLimiter, JwtTokenProvider jwtTokenProvider,
                       XyzwSecurityProperties securityProperties, PasswordEncoder passwordEncoder,
                       @Value("${xyzw.auth.bootstrap-admin-first-user:false}") boolean bootstrapAdminFirstUser,
                       AuditRecorder auditRecorder, XyzwMetrics metrics) {
        this.userMapper = userMapper;
        this.userRoleMapper = userRoleMapper;
        this.roleMapper = roleMapper;
        this.userRepository = userRepository;
        this.sessionStore = sessionStore;
        this.rateLimiter = rateLimiter;
        this.jwtTokenProvider = jwtTokenProvider;
        this.securityProperties = securityProperties;
        this.passwordEncoder = passwordEncoder;
        this.bootstrapAdminFirstUser = bootstrapAdminFirstUser;
        this.auditRecorder = auditRecorder;
        this.metrics = metrics;
    }

    /** 注册（§3.1）：限流 → 用户名唯一 → BCrypt 入库 → 首用户授 ROLE_ADMIN（开关 + advisory lock）。 */
    @Transactional
    public RegisterResult register(RegisterRequest request, String ip) {
        ThrowUtils.throwIf(!request.passwordBytesWithinLimit(), ErrorCode.VALIDATION_FAILED, "密码过长");
        var decision = rateLimiter.acquireRegistration(ip);
        if (!decision.allowed()) {
            throw new BusinessException(ErrorCode.RATE_LIMITED,
                    ErrorCode.RATE_LIMITED.getMessage(), decision.retryAfterSeconds());
        }
        String username = request.normalizedUsername();
        boolean grantAdmin = false;
        if (bootstrapAdminFirstUser) {
            userMapper.lockFirstUserRegistration();
            grantAdmin = userMapper.countAll() == 0;
        }
        ThrowUtils.throwIf(userMapper.findByUsername(username) != null, ErrorCode.USERNAME_TAKEN);

        UserEntity user = new UserEntity();
        user.setId(UUID.randomUUID());
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setDisplayName(request.displayName());
        user.setAuthVersion(0L);
        user.setStatus("ACTIVE");
        userRepository.insert(user);

        var role = roleMapper.findByName(grantAdmin ? "ROLE_ADMIN" : "ROLE_USER");
        UserRoleEntity link = new UserRoleEntity();
        link.setUserId(user.getId());
        link.setRoleId(role.getId());
        userRoleMapper.insert(link);
        return new RegisterResult(user.getId().toString(), username, List.of(role.getName()));
    }

    /** 登录（§3.2）：限流锁定 → 等时校验 → DISABLED 判定 → 建会话 + 签发双 Token。 */
    public AuthPayload login(LoginRequest request, String ip, HttpServletResponse response) {
        String username = request.normalizedUsername();
        var decision = rateLimiter.checkLogin(username, ip);
        if (!decision.allowed()) {
            String target = username.length() > 64 ? username.substring(0, 64) : username;
            auditRecorder.record(null, "LOGIN_FAILURE_LOCKED", "account", target,
                    Map.of("retryAfterSeconds", decision.retryAfterSeconds()));
            throw new BusinessException(ErrorCode.LOGIN_LOCKED,
                    ErrorCode.LOGIN_LOCKED.getMessage(), decision.retryAfterSeconds());
        }
        UserEntity user = userMapper.findByUsername(username);
        boolean matches = user == null
                ? passwordEncoder.matches(request.password(), DUMMY_HASH)
                : passwordEncoder.matches(request.password(), user.getPasswordHash());
        if (!matches) {
            rateLimiter.recordLoginFailure(username, ip);
            throw new BusinessException(ErrorCode.BAD_CREDENTIALS);
        }
        ThrowUtils.throwIf(!"ACTIVE".equals(user.getStatus()), ErrorCode.ACCOUNT_DISABLED);
        rateLimiter.clearLoginFailures(username, ip);
        return establishSession(user, response);
    }

    /** 刷新（§3.3）：Cookie 轮换 + av 校验；失败按 INVALID/REVOKED 分级并清 Cookie。 */
    public AuthPayload refresh(HttpServletRequest request, HttpServletResponse response) {
        RefreshToken token = RefreshToken.parse(currentRefreshToken(request)).orElse(null);
        if (token == null) {
            metrics.recordRefreshReplay("rejected");
            clearRefreshCookie(response);
            throw new BusinessException(ErrorCode.AUTH_REFRESH_INVALID);
        }
        var session = sessionStore.find(token.sid()).orElse(null);
        if (session == null) {
            metrics.recordRefreshReplay("rejected");
            clearRefreshCookie(response);
            throw new BusinessException(ErrorCode.AUTH_REFRESH_INVALID);
        }
        UserEntity user = userMapper.findById(session.userId());
        if (user == null || !"ACTIVE".equals(user.getStatus())) {
            metrics.recordRefreshReplay("rejected");
            sessionStore.revokeAuthenticated(session.userId(), token.sid());
            clearRefreshCookie(response);
            throw new BusinessException(ErrorCode.AUTH_SESSION_REVOKED);
        }
        RefreshToken next = token.rotateSecret();
        var rotation = sessionStore.rotate(user.getId(), user.getAuthVersion(), true, token, next);
        clearRefreshCookie(response);
        switch (rotation.status()) {
            case OK -> { }
            case INVALID -> {
                metrics.recordRefreshReplay("rejected");
                throw new BusinessException(ErrorCode.AUTH_REFRESH_INVALID);
            }
            case REVOKED -> {
                metrics.recordRefreshReplay("rejected");
                throw new BusinessException(ErrorCode.AUTH_SESSION_REVOKED);
            }
            case REPLAY -> {
                metrics.recordRefreshReplay("detected");
                throw new BusinessException(ErrorCode.AUTH_REFRESH_INVALID);
            }
        }
        setRefreshCookie(response, next, rotation.ttlMillis());
        List<String> roles = userRoleMapper.findRoleNames(user.getId());
        String accessToken = jwtTokenProvider.issue(user.getId(), token.sid(), user.getAuthVersion(), roles);
        return new AuthPayload(accessToken, jwtTokenProvider.accessTokenTtlSeconds(), toView(user, roles));
    }

    /** 退出（§3.4）：Bearer sid 优先，Cookie 路径必须 tokenHash 匹配才允许删除；幂等 OK。 */
    public void logout(HttpServletRequest request, HttpServletResponse response,
                       com.xyzw.helper.security.AuthPrincipal principal) {
        if (principal != null) {
            sessionStore.revokeAuthenticated(principal.userId(), principal.sid());
        } else {
            RefreshToken.parse(currentRefreshToken(request)).ifPresent(token ->
                    sessionStore.find(token.sid()).ifPresent(session ->
                            sessionStore.revokeWithToken(session.userId(), token)));
        }
        clearRefreshCookie(response);
    }

    /** 当前用户（§3.7）：Token claims 已由过滤器回源校验，此处仅补偿性读库构建视图。 */
    public UserView me(com.xyzw.helper.security.AuthPrincipal principal) {
        UserEntity user = userMapper.findById(principal.userId());
        ThrowUtils.throwIf(user == null, ErrorCode.USER_NOT_FOUND);
        return toView(user, principal.roles());
    }

    /**
     * 改密（§3.5）：DB 更新与审计在同一事务内原子提交；提交后撤销全端会话并为当前会话重建（sid 沿用）重签。
     * Redis 撤销失败时由过滤器 av 回源校验兜底；事务回滚则不触碰 Redis、不下发新 Cookie。
     */
    @Transactional
    public AuthPayload changePassword(com.xyzw.helper.security.AuthPrincipal principal,
                                      PasswordChangeRequest request,
                                      HttpServletResponse httpResponse) {
        UserEntity user = userMapper.findById(principal.userId());
        ThrowUtils.throwIf(user == null, ErrorCode.USER_NOT_FOUND);
        ThrowUtils.throwIf(!passwordEncoder.matches(request.oldPassword(), user.getPasswordHash()),
                ErrorCode.OLD_PASSWORD_INCORRECT);
        ThrowUtils.throwIf(request.newPassword().equals(request.oldPassword()),
                ErrorCode.PASSWORD_UNCHANGED);
        ThrowUtils.throwIf(!request.newPasswordBytesWithinLimit(), ErrorCode.VALIDATION_FAILED, "密码过长");

        String newHash = passwordEncoder.encode(request.newPassword());
        ThrowUtils.throwIf(userMapper.updatePasswordBumpVersion(user.getId(), newHash) != 1,
                ErrorCode.INTERNAL_ERROR, "改密未生效");
        long newAuthVersion = user.getAuthVersion() + 1;
        auditRecorder.record(principal.userId(), "PASSWORD_CHANGE", "user",
                principal.userId().toString(), Map.of());
        List<String> roles = userRoleMapper.findRoleNames(user.getId());
        String accessToken = jwtTokenProvider.issue(user.getId(), principal.sid(), newAuthVersion, roles);
        AuthPayload payload = new AuthPayload(accessToken, jwtTokenProvider.accessTokenTtlSeconds(),
                toView(user, roles));

        Runnable sessionRebuild = () -> {
            // 全端撤销：逐个 DEL + 清 Set；当前会话沿用已验证 Access Token 的 sid 与新 secret 重建。
            revokeAllWithRetry(user.getId());
            RefreshToken next = RefreshToken.renewSecret(principal.sid());
            long ttlMillis = sessionStore.create(user.getId(), newAuthVersion, next);
            setRefreshCookie(httpResponse, next, ttlMillis);
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sessionRebuild.run();
                }
            });
        } else {
            sessionRebuild.run();
        }
        return payload;
    }

    /** 管理员踢人（§3.6）：目标 av+1 + 全部会话撤销；允许踢自己，不重签。 */
    @Transactional
    public void kickUser(UUID actorUserId, UUID targetUserId) {
        UserEntity target = userMapper.findById(targetUserId);
        ThrowUtils.throwIf(target == null, ErrorCode.USER_NOT_FOUND);
        ThrowUtils.throwIf(userMapper.bumpAuthVersion(targetUserId) != 1,
                ErrorCode.INTERNAL_ERROR, "踢人未生效");
        auditRecorder.record(actorUserId, "KICK_USER", "user", targetUserId.toString(),
                Map.of("targetUserId", targetUserId.toString()));
    }

    /** 踢人的会话清理在 DB 提交后执行（先 av 生效再撤会话）。 */
    public void kickUserCleanup(UUID targetUserId) {
        revokeAllWithRetry(targetUserId);
    }

    /** Redis 清理失败最多重试 3 次；最终失败由数据库 av 校验兜底，但保留告警便于排查。 */
    private void revokeAllWithRetry(UUID userId) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                sessionStore.revokeAll(userId);
                return;
            } catch (RuntimeException e) {
                last = e;
                log.warn("revokeAll failed for user {} attempt {}/3", userId, attempt);
            }
        }
        throw last;
    }

    /** 建立会话并签发双 Token：sid/secret 256 位随机，Redis 存哈希。 */
    private AuthPayload establishSession(UserEntity user, HttpServletResponse response) {
        RefreshToken token = RefreshToken.generate();
        long ttlMillis = sessionStore.create(user.getId(), user.getAuthVersion(), token);
        setRefreshCookie(response, token, ttlMillis);
        List<String> roles = userRoleMapper.findRoleNames(user.getId());
        String accessToken = jwtTokenProvider.issue(user.getId(), token.sid(), user.getAuthVersion(), roles);
        return new AuthPayload(accessToken, jwtTokenProvider.accessTokenTtlSeconds(), toView(user, roles));
    }

    private UserView toView(UserEntity user, List<String> roles) {
        return new UserView(user.getId().toString(), user.getUsername(), user.getDisplayName(), roles);
    }

    private String currentRefreshToken(HttpServletRequest request) {
        jakarta.servlet.http.Cookie cookie = WebUtils.getCookie(request, REFRESH_COOKIE_NAME);
        return cookie == null ? null : cookie.getValue();
    }

    private void setRefreshCookie(HttpServletResponse response, RefreshToken token, long ttlMillis) {
        long maxAge = Math.max(1, ttlMillis / 1000);
        response.addHeader("Set-Cookie", REFRESH_COOKIE_NAME + "=" + token.value()
                + "; Path=" + REFRESH_COOKIE_PATH + "; HttpOnly; SameSite=Lax; Max-Age=" + maxAge
                + (securityProperties.cookieSecure() ? "; Secure" : ""));
    }

    private void clearRefreshCookie(HttpServletResponse response) {
        response.addHeader("Set-Cookie", REFRESH_COOKIE_NAME + "=; Path=" + REFRESH_COOKIE_PATH
                + "; HttpOnly; SameSite=Lax; Max-Age=0"
                + (securityProperties.cookieSecure() ? "; Secure" : ""));
    }
}
