package com.xyzw.helper.web;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.model.dto.LoginRequest;
import com.xyzw.helper.model.entity.UserEntity;
import com.xyzw.helper.security.JwtTokenProvider;
import com.xyzw.helper.security.RefreshToken;
import com.xyzw.helper.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** T4 审计：强制动作接入、detail 脱敏、管理端查询的 ADMIN 权限/过滤/分页。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class AuditLogIntegrationTest {

    private static final String AUTH = "Authorization";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8.2-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired MockMvc mvc;
    @Autowired UserMapper users;
    @Autowired JwtTokenProvider jwtTokenProvider;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired AuthService authService;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE users CASCADE");
        try (var connection = redis.getConnectionFactory().getConnection()) {
            connection.serverCommands().flushDb();
        }
    }

    @Test
    void loginFailureLockIsAuditedWithoutPassword() {
        for (int i = 0; i < 5; i++) {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> authService.login(new LoginRequest("LockMe", "wrong-password-123"),
                            "10.0.0.1", new MockHttpServletResponse()));
            assertEquals(ErrorCode.BAD_CREDENTIALS, ex.getErrorCode());
        }
        BusinessException locked = assertThrows(BusinessException.class,
                () -> authService.login(new LoginRequest("LockMe", "wrong-password-123"),
                        "10.0.0.1", new MockHttpServletResponse()));
        assertEquals(ErrorCode.LOGIN_LOCKED, locked.getErrorCode());

        Map<String, Object> row = jdbc.queryForMap("""
                SELECT user_id, action, target_type, target_id, detail::text AS detail
                FROM audit_logs WHERE action = 'LOGIN_FAILURE_LOCKED'
                """);
        assertNull(row.get("user_id"));
        assertEquals("account", row.get("target_type"));
        assertEquals("lockme", row.get("target_id"));
        String detail = (String) row.get("detail");
        assertNotNull(detail);
        assertTrue(detail.contains("retryAfterSeconds"));
        assertFalse(detail.contains("wrong-password-123"));
    }

    @Test
    void passwordChangeIsAuditedAndDetailHasNoSecrets() throws Exception {
        UserEntity alice = createUser("alice", "OldPass123");

        mvc.perform(post("/api/v1/users/me/password").header(AUTH, bearer(alice, List.of("ROLE_USER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"oldPassword":"OldPass123","newPassword":"NewPass123"}
                                """))
                .andExpect(status().isOk());

        Map<String, Object> row = jdbc.queryForMap("""
                SELECT user_id, action, target_type, target_id, detail::text AS detail
                FROM audit_logs WHERE action = 'PASSWORD_CHANGE'
                """);
        assertEquals(alice.getId(), row.get("user_id"));
        assertEquals("user", row.get("target_type"));
        assertEquals(alice.getId().toString(), row.get("target_id"));
        assertNull(row.get("detail"));

        String allAudit = jdbc.queryForObject(
                "SELECT coalesce(string_agg(coalesce(detail::text, '') || ' ' || coalesce(target_id, ''), ' '), '') "
                        + "FROM audit_logs", String.class);
        assertFalse(allAudit.contains("OldPass123"));
        assertFalse(allAudit.contains("NewPass123"));
        assertFalse(allAudit.matches("(?s).*eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+.*"),
                "审计不得包含 JWT");
    }

    @Test
    void kickUserIsAuditedWithActorAndRequiresAdminRole() throws Exception {
        UserEntity admin = createUser("admin2", "AdminPass123");
        UserEntity alice = createUser("alice", "OldPass123");
        UserEntity target = createUser("target", "TargetPass123");

        mvc.perform(delete("/api/v1/admin/users/" + target.getId() + "/sessions")
                        .header(AUTH, bearer(alice, List.of("ROLE_USER"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        mvc.perform(delete("/api/v1/admin/users/" + target.getId() + "/sessions")
                        .header(AUTH, bearer(admin, List.of("ROLE_ADMIN", "ROLE_USER"))))
                .andExpect(status().isOk());

        Map<String, Object> row = jdbc.queryForMap("""
                SELECT user_id, action, target_type, target_id, detail::text AS detail
                FROM audit_logs WHERE action = 'KICK_USER'
                """);
        assertEquals(admin.getId(), row.get("user_id"));
        assertEquals("user", row.get("target_type"));
        assertEquals(target.getId().toString(), row.get("target_id"));
        assertTrue(((String) row.get("detail")).contains(target.getId().toString()));
    }

    @Test
    void adminAuditQuerySupportsFiltersPaginationAndRejectsInvalidInput() throws Exception {
        UserEntity admin = createUser("admin2", "AdminPass123");
        UserEntity alice = createUser("alice", "OldPass123");
        String adminBearer = bearer(admin, List.of("ROLE_ADMIN", "ROLE_USER"));
        String userBearer = bearer(alice, List.of("ROLE_USER"));

        jdbc.update("""
                INSERT INTO audit_logs (user_id, action, target_type, detail)
                VALUES (?, 'TOKEN_IMPORT', 'game_token', '{"count":2}'::jsonb)
                """, alice.getId());
        jdbc.update("""
                INSERT INTO audit_logs (user_id, action, target_type, detail)
                VALUES (NULL, 'LOGIN_FAILURE_LOCKED', 'account', '{"retryAfterSeconds":60}'::jsonb)
                """);

        mvc.perform(get("/api/v1/admin/audit-logs").header(AUTH, userBearer))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        mvc.perform(get("/api/v1/admin/audit-logs").header(AUTH, adminBearer)
                        .param("action", "TOKEN_IMPORT").param("page", "1").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(1))
                .andExpect(jsonPath("$.data.records[0].action").value("TOKEN_IMPORT"))
                .andExpect(jsonPath("$.data.records[0].userId").value(alice.getId().toString()))
                .andExpect(jsonPath("$.data.records[0].detail.count").value(2))
                .andExpect(jsonPath("$.data.records[0].createdAt").exists());

        mvc.perform(get("/api/v1/admin/audit-logs").header(AUTH, adminBearer)
                        .param("userId", alice.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));

        OffsetDateTime from = OffsetDateTime.now().minusHours(1);
        OffsetDateTime to = OffsetDateTime.now().plusHours(1);
        mvc.perform(get("/api/v1/admin/audit-logs").header(AUTH, adminBearer)
                        .param("from", from.toString()).param("to", to.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2));
        mvc.perform(get("/api/v1/admin/audit-logs").header(AUTH, adminBearer)
                        .param("from", to.toString()).param("to", from.toString()))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/v1/admin/audit-logs").header(AUTH, adminBearer).param("size", "1000"))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/api/v1/admin/audit-logs").header(AUTH, adminBearer).param("page", "0"))
                .andExpect(status().isUnprocessableEntity());
    }

    private UserEntity createUser(String username, String rawPassword) {
        UserEntity user = new UserEntity();
        user.setId(UUID.randomUUID());
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        user.setDisplayName(username);
        user.setAuthVersion(0L);
        user.setStatus("ACTIVE");
        users.insertSelective(user);
        return user;
    }

    private String bearer(UserEntity user, List<String> roles) {
        return "Bearer " + jwtTokenProvider.issue(user.getId(), RefreshToken.generate().sid(), 0L, roles);
    }
}
