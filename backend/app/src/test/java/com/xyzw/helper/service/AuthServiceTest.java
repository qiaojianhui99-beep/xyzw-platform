package com.xyzw.helper.service;

import com.xyzw.helper.config.XyzwSecurityProperties;
import com.xyzw.helper.mapper.RoleMapper;
import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.mapper.UserRoleMapper;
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
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
                sessionStore, rateLimiter, jwtTokenProvider, properties, passwordEncoder, false, auditRecorder);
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
        verify(sessionStore, times(1)).revokeAll(userId);
        verify(sessionStore).create(eq(userId), eq(1L), tokenCaptor.capture());
        assertEquals(principal.sid(), tokenCaptor.getValue().sid());
        verify(jwtTokenProvider).issue(userId, principal.sid(), 1L, List.of("ROLE_USER"));
        verify(response).addHeader(eq("Set-Cookie"), contains("xyzw_refresh=" + principal.sid() + "."));
        assertEquals("new-access-token", payload.accessToken());
        assertEquals(900L, payload.expiresIn());
        assertEquals("alice", payload.user().username());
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
