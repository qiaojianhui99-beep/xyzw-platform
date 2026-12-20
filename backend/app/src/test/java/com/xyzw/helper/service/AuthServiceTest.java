package com.xyzw.helper.service;

import com.xyzw.helper.config.XyzwSecurityProperties;
import com.xyzw.helper.mapper.RoleMapper;
import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.mapper.UserRoleMapper;
import com.xyzw.helper.metrics.XyzwMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.xyzw.helper.model.dto.AuthPayload;
import com.xyzw.helper.model.dto.PasswordChangeRequest;
import com.xyzw.helper.model.entity.UserEntity;
import com.xyzw.helper.persistence.UserRepository;
import com.xyzw.helper.security.AuthPrincipal;
import com.xyzw.helper.security.JwtTokenProvider;
import com.xyzw.helper.security.RedisAuthRateLimiter;
import com.xyzw.helper.security.RedisRefreshSessionStore;
import com.xyzw.helper.security.RefreshToken;
import com.xyzw.helper.support.AuditRecorder;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AuthServiceTest {
    private final UUID userId = UUID.randomUUID();
    private final UserMapper userMapper = mock(UserMapper.class);
    private final UserRoleMapper userRoleMapper = mock(UserRoleMapper.class);
    private final RoleMapper roleMapper = mock(RoleMapper.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final RedisRefreshSessionStore sessionStore = mock(RedisRefreshSessionStore.class);
    private final RedisAuthRateLimiter rateLimiter = mock(RedisAuthRateLimiter.class);
    private final JwtTokenProvider jwtTokenProvider = mock(JwtTokenProvider.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final AuditRecorder auditRecorder = mock(AuditRecorder.class);
    private final HttpServletResponse response = mock(HttpServletResponse.class);
    private final XyzwSecurityProperties properties = new XyzwSecurityProperties(
            "test-only-jwt-secret-0123456789abcdef", Duration.ofMinutes(15), false, false);
    private AuthService authService;
    private AuthPrincipal principal;
    private UserEntity user;

    @BeforeEach
    void setUp() {
        authService = new AuthService(userMapper, userRoleMapper, roleMapper, userRepository,
                sessionStore, rateLimiter, jwtTokenProvider, properties, passwordEncoder, false, auditRecorder,
                new XyzwMetrics(new SimpleMeterRegistry()));
        principal = new AuthPrincipal(userId, RefreshToken.generate().sid(), List.of("ROLE_USER"));
        user = new UserEntity();
        user.setId(userId);
        user.setUsername("alice");
        user.setDisplayName("Alice");
        user.setPasswordHash("old-hash");
        user.setAuthVersion(0L);
        user.setStatus("ACTIVE");

        when(userMapper.findById(userId)).thenReturn(user);
        when(passwordEncoder.matches("OldPass123", "old-hash")).thenReturn(true);
        when(passwordEncoder.encode("NewPass123")).thenReturn("new-hash");
        when(userMapper.updatePasswordBumpVersion(userId, "new-hash")).thenReturn(1);
        when(sessionStore.create(eq(userId), eq(1L), any(RefreshToken.class))).thenReturn(60_000L);
        when(userRoleMapper.findRoleNames(userId)).thenReturn(List.of("ROLE_USER"));
        when(jwtTokenProvider.issue(eq(userId), anyString(), eq(1L), eq(List.of("ROLE_USER"))))
                .thenReturn("new-access-token");
        when(jwtTokenProvider.accessTokenTtlSeconds()).thenReturn(900L);
    }

    @Test
    void changePasswordRebuildsSessionWithVerifiedAccessTokenSid() {
        AuthPayload payload = authService.changePassword(principal,
                new PasswordChangeRequest("OldPass123", "NewPass123"), response);

        ArgumentCaptor<RefreshToken> tokenCaptor = ArgumentCaptor.forClass(RefreshToken.class);
        InOrder order = inOrder(userMapper, auditRecorder, sessionStore, response);
        order.verify(userMapper).updatePasswordBumpVersion(userId, "new-hash");
        order.verify(auditRecorder).record(userId, "PASSWORD_CHANGE", "user", userId.toString(), Map.of());
        order.verify(sessionStore, times(1)).revokeAll(userId);
        order.verify(sessionStore).create(eq(userId), eq(1L), tokenCaptor.capture());
        order.verify(response).addHeader(eq("Set-Cookie"), contains("xyzw_refresh=" + principal.sid() + "."));
        assertEquals(principal.sid(), tokenCaptor.getValue().sid());
        verify(jwtTokenProvider).issue(userId, principal.sid(), 1L, List.of("ROLE_USER"));
        assertEquals("new-access-token", payload.accessToken());
        assertEquals(900L, payload.expiresIn());
        assertEquals("alice", payload.user().username());
    }

    @Test
    void changePasswordDefersRedisCleanupUntilTransactionCommit() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            authService.changePassword(principal,
                    new PasswordChangeRequest("OldPass123", "NewPass123"), response);

            // 提交前 DB 与审计已完成，Redis 清理与 Cookie 下发尚未执行
            verify(userMapper).updatePasswordBumpVersion(userId, "new-hash");
            verify(auditRecorder).record(userId, "PASSWORD_CHANGE", "user", userId.toString(), Map.of());
            verify(sessionStore, never()).revokeAll(any());
            verify(sessionStore, never()).create(any(), anyLong(), any());
            verify(response, never()).addHeader(eq("Set-Cookie"), anyString());

            // 模拟事务提交触发 afterCommit
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            verify(sessionStore, times(1)).revokeAll(userId);
            verify(sessionStore, times(1)).create(eq(userId), eq(1L), any(RefreshToken.class));
            verify(response).addHeader(eq("Set-Cookie"), contains("xyzw_refresh=" + principal.sid() + "."));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void changePasswordIsTransactionalAndSkipsRedisOnRollback() throws Exception {
        assertTrue(AuthService.class.getMethod("changePassword",
                AuthPrincipal.class, PasswordChangeRequest.class, HttpServletResponse.class)
                .isAnnotationPresent(Transactional.class));

        TransactionSynchronizationManager.initSynchronization();
        try {
            authService.changePassword(principal,
                    new PasswordChangeRequest("OldPass123", "NewPass123"), response);

            // 模拟事务回滚（只触发 afterCompletion(STATUS_ROLLED_BACK)，不触发 afterCommit）
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            verify(sessionStore, never()).revokeAll(any());
            verify(sessionStore, never()).create(any(), anyLong(), any());
            verify(response, never()).addHeader(eq("Set-Cookie"), anyString());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void changePasswordDoesNotTouchRedisOrIssueTokenWhenAuditFails() {
        doThrow(new IllegalStateException("audit insert failed"))
                .when(auditRecorder).record(userId, "PASSWORD_CHANGE", "user", userId.toString(), Map.of());

        assertThrows(IllegalStateException.class, () -> authService.changePassword(principal,
                new PasswordChangeRequest("OldPass123", "NewPass123"), response));

        verify(userMapper).updatePasswordBumpVersion(userId, "new-hash");
        verify(sessionStore, never()).revokeAll(any());
        verify(sessionStore, never()).create(any(), anyLong(), any());
        verify(jwtTokenProvider, never()).issue(any(), anyString(), anyLong(), any());
        verify(response, never()).addHeader(eq("Set-Cookie"), anyString());
    }

    @Test
    void changePasswordRetriesSessionCleanupThreeTimesBeforeSucceeding() {
        when(sessionStore.revokeAll(userId))
                .thenThrow(new IllegalStateException("redis down"))
                .thenThrow(new IllegalStateException("redis down"))
                .thenReturn(1L);

        authService.changePassword(principal,
                new PasswordChangeRequest("OldPass123", "NewPass123"), response);

        verify(sessionStore, times(3)).revokeAll(userId);
        verify(sessionStore).create(eq(userId), eq(1L), any(RefreshToken.class));
    }
}
