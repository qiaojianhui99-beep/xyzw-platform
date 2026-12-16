package com.xyzw.helper.security;

import com.xyzw.helper.common.RequestIds;
import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.model.entity.UserEntity;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** JwtAuthenticationFilter 全分支：Bearer 提取 → 验签 → DB 回源校验 → SecurityContext 写入与清理。 */
class JwtAuthenticationFilterTest {

    private static final String SID = "s".repeat(43);

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final SecurityResponses responses = new SecurityResponses(mapper);
    private final JwtTokenProvider tokenProvider = mock(JwtTokenProvider.class);
    private final UserMapper users = mock(UserMapper.class);
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(tokenProvider, users, responses);

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void missingBearerPassesThroughWithoutAuthentication() throws Exception {
        var request = request(null);
        var response = new MockHttpServletResponse();
        var called = new AtomicBoolean();
        filter.doFilter(request, response, recordingChain(called, new AtomicReference<>()));
        assertTrue(called.get());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verifyNoInteractions(tokenProvider, users);
    }

    @Test
    void nonBearerAuthorizationPassesThroughAnonymously() throws Exception {
        var request = request("Basic abc");
        var called = new AtomicBoolean();
        filter.doFilter(request, new MockHttpServletResponse(), recordingChain(called, new AtomicReference<>()));
        assertTrue(called.get());
        verifyNoInteractions(tokenProvider, users);
    }

    @Test
    void validTokenBindsPrincipalAndClearsContextAfterChain() throws Exception {
        UUID userId = UUID.randomUUID();
        var claims = new JwtTokenProvider.AccessTokenClaims(userId, SID, 3L,
                List.of("ROLE_ADMIN", "ROLE_USER"));
        when(tokenProvider.verify("good-token")).thenReturn(claims);
        when(users.findById(userId)).thenReturn(activeUser(userId, 3L));

        var request = request("Bearer good-token");
        var response = new MockHttpServletResponse();
        var captured = new AtomicReference<Authentication>();
        var called = new AtomicBoolean();
        filter.doFilter(request, response, recordingChain(called, captured));

        assertTrue(called.get());
        Authentication authentication = captured.get();
        assertNotNull(authentication);
        assertEquals(new AuthPrincipal(userId, SID, List.of("ROLE_ADMIN", "ROLE_USER")),
                authentication.getPrincipal());
        assertEquals(List.of("ROLE_ADMIN", "ROLE_USER"), authentication.getAuthorities().stream()
                .map(a -> a.getAuthority()).toList());
        assertNull(SecurityContextHolder.getContext().getAuthentication(), "context must be cleared in finally");
        assertEquals(200, response.getStatus());
    }

    @Test
    void expiredTokenReturns401WithAccessExpiredCode() throws Exception {
        when(tokenProvider.verify("expired")).thenThrow(new JwtTokenProvider.TokenExpiredException());
        var request = request("Bearer expired");
        var response = new MockHttpServletResponse();
        var called = new AtomicBoolean();
        filter.doFilter(request, response, recordingChain(called, new AtomicReference<>()));

        assertFalse(called.get());
        assertEquals(401, response.getStatus());
        assertEquals("AUTH_ACCESS_EXPIRED", code(response));
        verifyNoInteractions(users);
    }

    @Test
    void invalidTokenReturns401Unauthenticated() throws Exception {
        when(tokenProvider.verify("bad")).thenThrow(new JwtTokenProvider.TokenInvalidException());
        var response = new MockHttpServletResponse();
        var called = new AtomicBoolean();
        filter.doFilter(request("Bearer bad"), response, recordingChain(called, new AtomicReference<>()));

        assertFalse(called.get());
        assertEquals(401, response.getStatus());
        assertEquals("AUTH_UNAUTHENTICATED", code(response));
        verifyNoInteractions(users);
    }

    @Test
    void malformedTokenArgumentIsHandledAsUnauthenticated() throws Exception {
        when(tokenProvider.verify("weird")).thenThrow(new IllegalArgumentException("bad format"));
        var response = new MockHttpServletResponse();
        var called = new AtomicBoolean();
        filter.doFilter(request("Bearer weird"), response, recordingChain(called, new AtomicReference<>()));

        assertFalse(called.get());
        assertEquals(401, response.getStatus());
        assertEquals("AUTH_UNAUTHENTICATED", code(response));
        assertFalse(response.getContentAsString().contains("bad format"));
    }

    @Test
    void missingDisabledOrStaleUserReturnsSessionRevoked() throws Exception {
        UUID userId = UUID.randomUUID();
        when(tokenProvider.verify("t")).thenReturn(
                new JwtTokenProvider.AccessTokenClaims(userId, SID, 5L, List.of("ROLE_USER")));

        // 用户不存在
        when(users.findById(userId)).thenReturn(null);
        assertEquals("AUTH_SESSION_REVOKED", expectRevoked());

        // DISABLED
        UserEntity disabled = activeUser(userId, 5L);
        disabled.setStatus("DISABLED");
        when(users.findById(userId)).thenReturn(disabled);
        assertEquals("AUTH_SESSION_REVOKED", expectRevoked());

        // auth_version 不一致（改密/踢人后旧 Access 立即失效）
        when(users.findById(userId)).thenReturn(activeUser(userId, 6L));
        assertEquals("AUTH_SESSION_REVOKED", expectRevoked());

        // auth_version 为 NULL 也不能放行
        UserEntity nullVersion = activeUser(userId, 5L);
        nullVersion.setAuthVersion(null);
        when(users.findById(userId)).thenReturn(nullVersion);
        assertEquals("AUTH_SESSION_REVOKED", expectRevoked());
    }

    private String expectRevoked() throws Exception {
        var response = new MockHttpServletResponse();
        var called = new AtomicBoolean();
        filter.doFilter(request("Bearer t"), response, recordingChain(called, new AtomicReference<>()));
        assertFalse(called.get());
        assertEquals(401, response.getStatus());
        return code(response);
    }

    private String code(MockHttpServletResponse response) throws Exception {
        return mapper.readTree(response.getContentAsString()).get("code").asString();
    }

    private static MockHttpServletRequest request(String authorization) {
        var request = new MockHttpServletRequest("GET", "/api/v1/users/me");
        request.setAttribute(RequestIds.ATTRIBUTE, "req_filter_test");
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        return request;
    }

    private static UserEntity activeUser(UUID id, long authVersion) {
        UserEntity user = new UserEntity();
        user.setId(id);
        user.setUsername("alice");
        user.setStatus("ACTIVE");
        user.setAuthVersion(authVersion);
        return user;
    }

    private static FilterChain recordingChain(AtomicBoolean called, AtomicReference<Authentication> captured) {
        return (request, response) -> {
            called.set(true);
            captured.set(SecurityContextHolder.getContext().getAuthentication());
        };
    }
}
