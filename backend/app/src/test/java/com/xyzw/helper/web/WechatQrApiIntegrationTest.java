package com.xyzw.helper.web;

import com.xyzw.helper.integration.wechat.WechatGameGateway;
import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.model.entity.UserEntity;
import com.xyzw.helper.security.JwtTokenProvider;
import com.xyzw.helper.security.TokenCipher;
import com.xyzw.helper.security.WechatQrRateLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 4 T1（方案 A）微信扫码获取游戏 Token 端到端集成测试：PG17 + Redis8.2 + Mock 上游网关。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class WechatQrApiIntegrationTest {

    private static final String AUTH = "Authorization";
    private static final String SID = "w".repeat(43);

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
    @Autowired TokenCipher tokenCipher;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;

    @MockitoBean WechatGameGateway gateway;

    private final JsonMapper mapper = JsonMapper.builder().build();

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE users CASCADE");
        try (var connection = redis.getConnectionFactory().getConnection()) {
            connection.serverCommands().flushDb();
        }
        reset(gateway);
    }

    @Test
    void fullWechatQrFlowEncryptsCombUserInRedisImportsRolesAndDestroysSession() throws Exception {
        UserEntity alice = createUser("alice");
        String wxCode = "wx-secret-code-999";
        String combSecret = "comb-user-secret-token-777";
        String roleSecret = "game-role-auth-secret-888";

        when(gateway.fetchQrCode()).thenReturn(
                new WechatGameGateway.QrFetchResult("wx-uuid-1", "data:image/png;base64,iVBORw0KGgo="));
        when(gateway.pollQrStatus("wx-uuid-1", null))
                .thenReturn(new WechatGameGateway.QrPollResult(WechatGameGateway.PollStatus.PENDING, null, null))
                .thenReturn(new WechatGameGateway.QrPollResult(WechatGameGateway.PollStatus.SCANNED, null, null));
        when(gateway.pollQrStatus("wx-uuid-1", 404))
                .thenReturn(new WechatGameGateway.QrPollResult(WechatGameGateway.PollStatus.CONFIRMED, wxCode, "微信昵称"));
        when(gateway.loginHortor(wxCode)).thenReturn(Map.of("uid", "u-1", "combSecret", combSecret));
        when(gateway.fetchServerRoles(any())).thenReturn(List.of(
                new WechatGameGateway.WechatGameRole("role-101", 1000127L, 100L, 1, "100服", "咸鱼大侠", 88888L),
                new WechatGameGateway.WechatGameRole("role-202", 2000227L, 200L, 2, "200服", "小号二号", 12000L)));
        when(gateway.exchangeRoleAuth(any())).thenReturn(Map.of("token", roleSecret, "roleId", "role-101"));

        // 1. 创建扫码会话
        MvcResult created = mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions")
                        .header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.qrImageDataUrl").value("data:image/png;base64,iVBORw0KGgo="))
                .andReturn();
        UUID sessionId = UUID.fromString(mapper.readTree(created.getResponse().getContentAsString())
                .get("data").get("sessionId").asString());

        // 未确认时 confirm 返回 409
        mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId + "/confirm")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"selections":[{"roleId":"role-101","serverId":1000127,"accountName":"大侠"}]}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WECHAT_QR_SESSION_NOT_CONFIRMED"));

        // 2. 轮询 PENDING → SCANNED → CONFIRMED
        mvc.perform(get("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"));
        mvc.perform(get("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SCANNED"));
        mvc.perform(get("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.nickname").value("微信昵称"))
                .andExpect(jsonPath("$.data.roles.length()").value(2))
                .andExpect(jsonPath("$.data.roles[0].roleId").value("role-101"))
                .andExpect(content().string(not(containsString(wxCode))))
                .andExpect(content().string(not(containsString(combSecret))));

        // Redis 中 combUser 必须密文存储，绝不出现明文
        String redisValue = redis.opsForValue().get("wxqr:session:" + sessionId);
        assertNotNull(redisValue);
        assertFalse(redisValue.contains(combSecret), "Redis 临时会话中不得明文存储 combUser");
        assertFalse(redisValue.contains(wxCode), "Redis 临时会话中不得存储 wxCode");

        // 再次轮询 CONFIRMED 不重复调用上游
        mvc.perform(get("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
        verify(gateway, times(1)).loginHortor(wxCode);

        // 非法勾选（不在扫码角色列表 / 重复勾选）返回 422
        mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId + "/confirm")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"selections":[{"roleId":"forged-role","serverId":999,"accountName":"伪造"}]}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId + "/confirm")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"selections":[
                                  {"roleId":"role-101","serverId":1000127,"accountName":"a"},
                                  {"roleId":"role-101","serverId":1000127,"accountName":"b"}
                                ]}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // 3. 确认导入选中角色
        MvcResult confirmed = mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId + "/confirm")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"selections":[{"roleId":"role-101","serverId":1000127,"accountName":"咸鱼大侠-1-101"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].platform").value("wechat"))
                .andExpect(jsonPath("$.data[0].accountName").value("咸鱼大侠-1-101"))
                .andExpect(jsonPath("$.data[0].status").value("ACTIVE"))
                .andExpect(content().string(not(containsString(roleSecret))))
                .andReturn();
        UUID tokenId = UUID.fromString(mapper.readTree(confirmed.getResponse().getContentAsString())
                .get("data").get(0).get("id").asString());

        // 校验 DB 密文可解密还原出 roleSecret + sessId/connId，game_roles 同步写入，审计无明文
        byte[] storedCipher = jdbc.queryForObject(
                "SELECT credential FROM game_tokens WHERE id = ?", byte[].class, tokenId);
        String decrypted = new String(tokenCipher.decrypt(alice.getId(), tokenId, "credential", storedCipher),
                StandardCharsets.UTF_8);
        JsonNode credNode = mapper.readTree(decrypted);
        assertEquals(roleSecret, credNode.get("token").asString());
        assertNotNull(credNode.get("sessId"));
        assertNotNull(credNode.get("connId"));
        assertEquals(0, credNode.get("isRestore").asInt());

        Map<String, Object> roleRow = jdbc.queryForMap(
                "SELECT role_key, nickname, server FROM game_roles WHERE token_id = ?", tokenId);
        assertEquals("role-101", roleRow.get("role_key"));
        assertEquals("咸鱼大侠", roleRow.get("nickname"));
        assertEquals("100服", roleRow.get("server"));

        String auditDetail = jdbc.queryForObject(
                "SELECT detail::text FROM audit_logs WHERE action = 'TOKEN_IMPORT'", String.class);
        assertNotNull(auditDetail);
        assertTrue(auditDetail.contains("wechat_qr"));
        assertFalse(auditDetail.contains(roleSecret));
        assertFalse(auditDetail.contains(combSecret));

        // 确认后 Redis 会话立即销毁
        assertNull(redis.opsForValue().get("wxqr:session:" + sessionId));
        mvc.perform(get("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId).header(AUTH, bearer(alice)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WECHAT_QR_SESSION_NOT_FOUND"));
    }

    @Test
    void expiredTokenScanRenewsCredentialInPlaceAndPreservesBindings() throws Exception {
        UserEntity alice = createUser("alice_renew");
        UUID tokenId = UUID.randomUUID();
        byte[] oldCipher = tokenCipher.encrypt(alice.getId(), tokenId, "credential",
                "old-credential-secret".getBytes(StandardCharsets.UTF_8));
        jdbc.update("""
                INSERT INTO game_tokens (id, user_id, platform, account_name, credential,
                    credential_fingerprint, masked_hint, status)
                VALUES (?, ?, 'wechat', '旧账号', ?, ?, 'old****ret', 'EXPIRED')
                """, tokenId, alice.getId(), oldCipher, "a".repeat(64));
        jdbc.update("INSERT INTO game_roles (id, token_id, role_key, nickname, server) "
                + "VALUES (?, ?, 'role-renew', '旧角色', '100服')", UUID.randomUUID(), tokenId);
        UUID groupId = UUID.randomUUID();
        jdbc.update("INSERT INTO token_groups (id, user_id, name) VALUES (?, ?, '续期分组')",
                groupId, alice.getId());
        jdbc.update("INSERT INTO token_group_members (group_id, token_id, user_id) VALUES (?, ?, ?)",
                groupId, tokenId, alice.getId());
        UUID templateId = UUID.randomUUID();
        jdbc.update("INSERT INTO task_templates (id, user_id, name, kind, config) "
                + "VALUES (?, ?, '续期计划模板', 'mock', '{}'::jsonb)", templateId, alice.getId());
        UUID taskId = UUID.randomUUID();
        jdbc.update("INSERT INTO scheduled_tasks (id, user_id, template_id, cron) "
                + "VALUES (?, ?, ?, '0 0 12 * * *')", taskId, alice.getId(), templateId);
        jdbc.update("INSERT INTO scheduled_task_targets (task_id, token_id, user_id) VALUES (?, ?, ?)",
                taskId, tokenId, alice.getId());

        String newSecret = "new-role-auth-secret-456";
        when(gateway.fetchQrCode()).thenReturn(
                new WechatGameGateway.QrFetchResult("wx-uuid-renew", "data:image/png;base64,AAA="));
        when(gateway.pollQrStatus("wx-uuid-renew", null))
                .thenReturn(new WechatGameGateway.QrPollResult(
                        WechatGameGateway.PollStatus.CONFIRMED, "wx-renew-code", "续期微信"));
        when(gateway.loginHortor("wx-renew-code")).thenReturn(Map.of("uid", "u-renew"));
        when(gateway.fetchServerRoles(any())).thenReturn(List.of(
                new WechatGameGateway.WechatGameRole("role-renew", 1000127L, 100L, 1, "100服", "旧角色", 999L)));
        when(gateway.exchangeRoleAuth(any())).thenReturn(Map.of("token", newSecret, "roleId", "role-renew"));

        MvcResult created = mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions")
                        .header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andReturn();
        UUID sessionId = UUID.fromString(mapper.readTree(created.getResponse().getContentAsString())
                .get("data").get("sessionId").asString());
        mvc.perform(get("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId)
                        .header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));

        mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId + "/confirm")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"targetTokenId":"%s","selections":[{"roleId":"role-renew","serverId":1000127,"accountName":"任意输入名"}]}
                                """.formatted(tokenId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(tokenId.toString()))
                .andExpect(jsonPath("$.data[0].accountName").value("旧账号"))
                .andExpect(jsonPath("$.data[0].status").value("ACTIVE"))
                .andExpect(content().string(not(containsString(newSecret))));

        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM game_tokens", Integer.class));
        assertEquals("ACTIVE", jdbc.queryForObject(
                "SELECT status FROM game_tokens WHERE id = ?", String.class, tokenId));
        byte[] renewedCipher = jdbc.queryForObject(
                "SELECT credential FROM game_tokens WHERE id = ?", byte[].class, tokenId);
        String renewed = new String(tokenCipher.decrypt(alice.getId(), tokenId, "credential", renewedCipher),
                StandardCharsets.UTF_8);
        assertTrue(renewed.contains(newSecret));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM token_group_members WHERE token_id = ?", Integer.class, tokenId));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM scheduled_task_targets WHERE token_id = ?", Integer.class, tokenId));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM game_roles WHERE token_id = ? AND role_key = 'role-renew' AND server = '100服'",
                Integer.class, tokenId));
        // 通过 REST 接口验证分组、定时计划均保留原 tokenId，且续期后可直接用于批量任务提交
        mvc.perform(get("/api/v1/game-tokens/groups").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].tokenIds[0]").value(tokenId.toString()));
        mvc.perform(get("/api/v1/scheduled-tasks").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].targetTokenIds[0]").value(tokenId.toString()));
        mvc.perform(post("/api/v1/task-runs/batch")
                        .header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requestId":"%s","targetTokenIds":["%s"],"actions":[{"action":"role_sync","params":{}}]}
                                """.formatted(UUID.randomUUID(), tokenId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"));
        String detail = jdbc.queryForObject(
                "SELECT detail::text FROM audit_logs WHERE action = 'TOKEN_CREDENTIAL_ROTATED' AND target_id = ?",
                String.class, tokenId.toString());
        assertTrue(detail.contains("wechat_qr") && detail.contains("role-renew") && detail.contains("100服"));
        assertFalse(detail.contains(newSecret));
        assertNull(redis.opsForValue().get("wxqr:session:" + sessionId));
    }

    @Test
    void activeOrRevokedTargetTokenCannotBeRenewedAndWrongRoleIsRejected() throws Exception {
        UserEntity alice = createUser("alice_renew_reject");
        UUID tokenId = UUID.randomUUID();
        byte[] cipher = tokenCipher.encrypt(alice.getId(), tokenId, "credential",
                "active-secret".getBytes(StandardCharsets.UTF_8));
        jdbc.update("""
                INSERT INTO game_tokens (id, user_id, platform, account_name, credential,
                    credential_fingerprint, masked_hint, status)
                VALUES (?, ?, 'wechat', '活跃账号', ?, ?, 'act****ret', 'ACTIVE')
                """, tokenId, alice.getId(), cipher, "b".repeat(64));
        jdbc.update("INSERT INTO game_roles (id, token_id, role_key, nickname, server) "
                + "VALUES (?, ?, 'role-reject', '角色', '100服')", UUID.randomUUID(), tokenId);
        when(gateway.fetchQrCode()).thenReturn(
                new WechatGameGateway.QrFetchResult("wx-uuid-reject", "data:image/png;base64,AAA="));
        when(gateway.pollQrStatus("wx-uuid-reject", null))
                .thenReturn(new WechatGameGateway.QrPollResult(
                        WechatGameGateway.PollStatus.CONFIRMED, "wx-reject-code", "拒绝测试"));
        when(gateway.loginHortor("wx-reject-code")).thenReturn(Map.of("uid", "u-reject"));
        when(gateway.fetchServerRoles(any())).thenReturn(List.of(
                new WechatGameGateway.WechatGameRole("role-reject", 1000127L, 100L, 1, "100服", "角色", 1L)));
        when(gateway.exchangeRoleAuth(any())).thenReturn(Map.of("token", "should-not-rotate"));

        MvcResult created = mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions")
                        .header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andReturn();
        UUID sessionId = UUID.fromString(mapper.readTree(created.getResponse().getContentAsString())
                .get("data").get("sessionId").asString());
        mvc.perform(get("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId)
                        .header(AUTH, bearer(alice)))
                .andExpect(status().isOk());

        mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId + "/confirm")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"targetTokenId":"%s","selections":[{"roleId":"role-reject","serverId":1000127,"accountName":"任意"}]}
                                """.formatted(tokenId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TOKEN_RENEWAL_NOT_ALLOWED"));
        assertEquals("ACTIVE", jdbc.queryForObject(
                "SELECT status FROM game_tokens WHERE id = ?", String.class, tokenId));
    }

    @Test
    void sessionIsIsolatedPerUserAndSupportsExpireAndCancel() throws Exception {
        UserEntity alice = createUser("alice");
        UserEntity bob = createUser("bob");

        when(gateway.fetchQrCode()).thenReturn(
                new WechatGameGateway.QrFetchResult("wx-uuid-2", "data:image/png;base64,AAA="));
        when(gateway.pollQrStatus("wx-uuid-2", null))
                .thenReturn(new WechatGameGateway.QrPollResult(WechatGameGateway.PollStatus.EXPIRED, null, null));

        MvcResult created = mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andReturn();
        UUID sessionId = UUID.fromString(mapper.readTree(created.getResponse().getContentAsString())
                .get("data").get("sessionId").asString());

        // 跨用户访问/确认/取消全部 404
        mvc.perform(get("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId).header(AUTH, bearer(bob)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WECHAT_QR_SESSION_NOT_FOUND"));
        mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId + "/confirm")
                        .header(AUTH, bearer(bob)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"selections":[{"roleId":"r","serverId":1,"accountName":"a"}]}
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WECHAT_QR_SESSION_NOT_FOUND"));
        mvc.perform(delete("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId).header(AUTH, bearer(bob)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WECHAT_QR_SESSION_NOT_FOUND"));

        // Alice 轮询过期 → 返回 EXPIRED 并清理 Redis
        mvc.perform(get("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("EXPIRED"));
        assertNull(redis.opsForValue().get("wxqr:session:" + sessionId));

        // 主动取消会话
        MvcResult created2 = mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andReturn();
        UUID sessionId2 = UUID.fromString(mapper.readTree(created2.getResponse().getContentAsString())
                .get("data").get("sessionId").asString());
        mvc.perform(delete("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId2).header(AUTH, bearer(alice)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId2).header(AUTH, bearer(alice)))
                .andExpect(status().isNotFound());
    }

    @Test
    void createSessionIsRateLimitedPerUser() throws Exception {
        UserEntity alice = createUser("alice");
        when(gateway.fetchQrCode()).thenReturn(
                new WechatGameGateway.QrFetchResult("wx-uuid-rate", "data:image/png;base64,AAA="));

        for (int i = 0; i < WechatQrRateLimiter.MAX_SESSIONS_PER_HOUR; i++) {
            mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions").header(AUTH, bearer(alice)))
                    .andExpect(status().isOk());
        }
        mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions").header(AUTH, bearer(alice)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("WECHAT_QR_RATE_LIMITED"));
    }

    @Test
    void concurrentPollDoesNotDeleteConfirmedSessionBeforeConfirm() throws Exception {
        UserEntity alice = createUser("alice_concurrent");
        String wxCode = "wx-code-concurrent";
        when(gateway.fetchQrCode()).thenReturn(
                new WechatGameGateway.QrFetchResult("wx-uuid-concurrent", "data:image/png;base64,AAA="));

        java.util.concurrent.CountDownLatch enteredFirstPoll = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch releaseFirstPoll = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger pollCalls = new java.util.concurrent.atomic.AtomicInteger();
        when(gateway.pollQrStatus("wx-uuid-concurrent", null)).thenAnswer(inv -> {
            if (pollCalls.incrementAndGet() == 1) {
                enteredFirstPoll.countDown();
                releaseFirstPoll.await(3, java.util.concurrent.TimeUnit.SECONDS);
                return new WechatGameGateway.QrPollResult(
                        WechatGameGateway.PollStatus.CONFIRMED, wxCode, "并发测试号");
            }
            // 若发生并发穿透，微信会对已消费 uuid 返回过期；串行化后不应走到此处
            return new WechatGameGateway.QrPollResult(WechatGameGateway.PollStatus.EXPIRED, null, null);
        });
        when(gateway.loginHortor(wxCode)).thenReturn(Map.of("uid", "u-c1"));
        when(gateway.fetchServerRoles(any())).thenReturn(List.of(
                new WechatGameGateway.WechatGameRole("role-c1", 1000127L, 100L, 1, "100服", "并发角色", 12345L)));
        when(gateway.exchangeRoleAuth(any())).thenReturn(Map.of("token", "role-secret-c1", "roleId", "role-c1"));

        MvcResult created = mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andReturn();
        UUID sessionId = UUID.fromString(mapper.readTree(created.getResponse().getContentAsString())
                .get("data").get("sessionId").asString());

        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> mvc.perform(
                            get("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId).header(AUTH, bearer(alice)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                    .andReturn());
            assertTrue(enteredFirstPoll.await(3, java.util.concurrent.TimeUnit.SECONDS));

            var second = pool.submit(() -> mvc.perform(
                            get("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId).header(AUTH, bearer(alice)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                    .andReturn());
            Thread.sleep(100);
            releaseFirstPoll.countDown();

            first.get(5, java.util.concurrent.TimeUnit.SECONDS);
            second.get(5, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        // 上游微信只应被查询一次，且会话仍保留 CONFIRMED 可正常 confirm 入库
        assertEquals(1, pollCalls.get());
        mvc.perform(post("/api/v1/game-tokens/wechat-qr/sessions/" + sessionId + "/confirm")
                        .header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"selections":[{"roleId":"role-c1","serverId":1000127,"accountName":"并发角色-1-role-c1"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].accountName").value("并发角色-1-role-c1"));
    }

    private UserEntity createUser(String username) {
        UserEntity user = new UserEntity();
        user.setId(UUID.randomUUID());
        user.setUsername(username);
        user.setPasswordHash("test-only-password-hash");
        user.setDisplayName(username);
        user.setAuthVersion(0L);
        user.setStatus("ACTIVE");
        users.insertSelective(user);
        return user;
    }

    private String bearer(UserEntity user) {
        return "Bearer " + jwtTokenProvider.issue(user.getId(), SID, 0L, List.of("ROLE_USER"));
    }
}
