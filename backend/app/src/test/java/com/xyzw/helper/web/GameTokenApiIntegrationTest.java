package com.xyzw.helper.web;

import com.xyzw.helper.mapper.GameTokenMapper;
import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.model.entity.GameTokenEntity;
import com.xyzw.helper.model.entity.UserEntity;
import com.xyzw.helper.security.JwtTokenProvider;
import com.xyzw.helper.security.TokenCipher;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** T3 保险箱 API 集成测试：真实 PostgreSQL 17 + Redis 8.2 + 完整 Security 过滤链（Bearer JWT）。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class GameTokenApiIntegrationTest {

    private static final String AUTH = "Authorization";
    private static final String SID = "s".repeat(43);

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
    @Autowired GameTokenMapper tokenMapper;
    @Autowired JwtTokenProvider jwtTokenProvider;
    @Autowired TokenCipher tokenCipher;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;

    private final JsonMapper mapper = JsonMapper.builder().build();

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE users CASCADE");
        try (var connection = redis.getConnectionFactory().getConnection()) {
            connection.serverCommands().flushDb();
        }
    }

    @Test
    void previewDoesNotPersistAndConfirmEncryptsMasksAndDeduplicates() throws Exception {
        UserEntity alice = createUser("alice");
        String credential = "abc-secret-xyz";
        String body = importBody("wechat", "alice-acct", credential);

        mvc.perform(post("/api/v1/game-tokens/import/preview")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].duplicate").value(false))
                .andExpect(jsonPath("$.data.items[0].maskedHint").value("abc****xyz"))
                .andExpect(content().string(not(containsString(credential))));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM game_tokens", Integer.class),
                "preview 不得写库");

        MvcResult confirmed = mvc.perform(post("/api/v1/game-tokens/import/confirm")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].maskedHint").value("abc****xyz"))
                .andExpect(jsonPath("$.data[0].status").value("ACTIVE"))
                .andExpect(content().string(not(containsString(credential))))
                .andReturn();
        UUID tokenId = UUID.fromString(mapper.readTree(confirmed.getResponse().getContentAsString())
                .get("data").get(0).get("id").asString());

        byte[] stored = jdbc.queryForObject(
                "SELECT credential FROM game_tokens WHERE id = ?", byte[].class, tokenId);
        assertFalse(Arrays.equals(credential.getBytes(StandardCharsets.UTF_8), stored), "库中必须是密文");
        assertArrayEquals(credential.getBytes(StandardCharsets.UTF_8),
                tokenCipher.decrypt(alice.getId(), tokenId, "credential", stored));

        String detail = jdbc.queryForObject(
                "SELECT detail::text FROM audit_logs WHERE action = 'TOKEN_IMPORT'", String.class);
        assertNotNull(detail);
        assertFalse(detail.contains(credential), "审计 detail 不得含凭据明文");

        mvc.perform(post("/api/v1/game-tokens/import/preview")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].duplicate").value(true));
        mvc.perform(post("/api/v1/game-tokens/import/confirm")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TOKEN_DUPLICATE"));
    }

    @Test
    void listReturnsOnlyMaskedProjectionWithoutSensitiveFields() throws Exception {
        UserEntity alice = createUser("alice");
        String credential = "list-secret-abc";
        importToken(alice, credential);

        String listJson = mvc.perform(get("/api/v1/game-tokens").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].platform").value("wechat"))
                .andExpect(jsonPath("$.data[0].maskedHint").value("lis****abc"))
                .andReturn().getResponse().getContentAsString();

        assertFalse(listJson.contains("credential"));
        assertFalse(listJson.contains("fingerprint"));
        assertFalse(listJson.contains(credential));
        // 持久层掩码投影也不加载密文
        GameTokenEntity projected = tokenMapper.findSummariesByUser(alice.getId()).get(0);
        assertNull(projected.getCredential());
    }

    @Test
    void idorAccessToOtherUsersTokenIsUnified404AndListIsIsolated() throws Exception {
        UserEntity alice = createUser("alice");
        UserEntity bob = createUser("bob");
        UUID tokenId = importToken(alice, "idor-secret-xyz");

        mvc.perform(get("/api/v1/game-tokens").header(AUTH, bearer(bob)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(post("/api/v1/game-tokens/" + tokenId + "/reveal").header(AUTH, bearer(bob)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TOKEN_NOT_FOUND"));
        mvc.perform(put("/api/v1/game-tokens/" + tokenId).header(AUTH, bearer(bob))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"platform":"qq","accountName":"hijack"}
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TOKEN_NOT_FOUND"));
        mvc.perform(delete("/api/v1/game-tokens/" + tokenId).header(AUTH, bearer(bob)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TOKEN_NOT_FOUND"));

        assertEquals("ACTIVE", jdbc.queryForObject(
                "SELECT status FROM game_tokens WHERE id = ?", String.class, tokenId));
        mvc.perform(post("/api/v1/game-tokens/" + tokenId + "/reveal").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.credential").value("idor-secret-xyz"));
    }

    @Test
    void revealIsNoStoreAndRateLimitedAfterTenPerHour() throws Exception {
        UserEntity alice = createUser("alice");
        UUID tokenId = importToken(alice, "reveal-secret-abc");

        for (int i = 0; i < 10; i++) {
            mvc.perform(post("/api/v1/game-tokens/" + tokenId + "/reveal").header(AUTH, bearer(alice)))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", containsString("no-store")))
                    .andExpect(header().string("Pragma", "no-cache"))
                    .andExpect(jsonPath("$.data.credential").value("reveal-secret-abc"));
        }
        mvc.perform(post("/api/v1/game-tokens/" + tokenId + "/reveal").header(AUTH, bearer(alice)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("TOKEN_REVEAL_RATE_LIMITED"));

        assertEquals(10, jdbc.queryForObject(
                "SELECT count(*) FROM audit_logs WHERE action = 'TOKEN_REVEAL'", Integer.class));
        String detail = jdbc.queryForObject(
                "SELECT detail::text FROM audit_logs WHERE action = 'TOKEN_REVEAL' LIMIT 1", String.class);
        assertFalse(detail.contains("reveal-secret-abc"), "审计不得含明文");
        // last_used_at 由 reveal 更新
        assertNotNull(jdbc.queryForObject(
                "SELECT last_used_at FROM game_tokens WHERE id = ?", Object.class, tokenId));
    }

    @Test
    void deleteIsSoftDeleteAndAudited() throws Exception {
        UserEntity alice = createUser("alice");
        UUID tokenId = importToken(alice, "delete-secret-abc");

        mvc.perform(delete("/api/v1/game-tokens/" + tokenId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk());
        assertEquals("REVOKED", jdbc.queryForObject(
                "SELECT status FROM game_tokens WHERE id = ?", String.class, tokenId));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM audit_logs WHERE action = 'TOKEN_DELETE'", Integer.class));

        mvc.perform(get("/api/v1/game-tokens").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(post("/api/v1/game-tokens/" + tokenId + "/reveal").header(AUTH, bearer(alice)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TOKEN_NOT_FOUND"));
        mvc.perform(delete("/api/v1/game-tokens/" + tokenId).header(AUTH, bearer(alice)))
                .andExpect(status().isNotFound());
    }

    @Test
    void revokedTokenCanBeReimportedWithNewIdAndAuditKeepsNoPlaintext() throws Exception {
        UserEntity alice = createUser("alice");
        String credential = "reimport-secret-xyz";
        String body = importBody("wechat", "alice-reimport", credential);

        UUID firstId = importToken(alice, credential);
        mvc.perform(delete("/api/v1/game-tokens/" + firstId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk());

        // 软删后 preview 不再判重，confirm 生成新 ID 且旧记录保持 REVOKED
        mvc.perform(post("/api/v1/game-tokens/import/preview")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].duplicate").value(false));

        MvcResult reimported = mvc.perform(post("/api/v1/game-tokens/import/confirm")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].status").value("ACTIVE"))
                .andExpect(content().string(not(containsString(credential))))
                .andReturn();
        UUID secondId = UUID.fromString(mapper.readTree(reimported.getResponse().getContentAsString())
                .get("data").get(0).get("id").asString());
        assertNotEquals(firstId, secondId);
        assertEquals("REVOKED", jdbc.queryForObject(
                "SELECT status FROM game_tokens WHERE id = ?", String.class, firstId));
        assertEquals("ACTIVE", jdbc.queryForObject(
                "SELECT status FROM game_tokens WHERE id = ?", String.class, secondId));

        // 再次导入仍与新的 ACTIVE 记录冲突
        mvc.perform(post("/api/v1/game-tokens/import/confirm")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TOKEN_DUPLICATE"));

        assertEquals(2, jdbc.queryForObject(
                "SELECT count(*) FROM audit_logs WHERE action = 'TOKEN_IMPORT'", Integer.class));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM audit_logs WHERE action = 'TOKEN_DELETE'", Integer.class));
        String allAudit = jdbc.queryForObject(
                "SELECT coalesce(string_agg(coalesce(detail::text, ''), ' '), '') FROM audit_logs", String.class);
        assertFalse(allAudit.contains(credential), "审计不得出现明文凭据");
    }

    @Test
    void deletedTokenIsFilteredOutFromGroupMembersList() throws Exception {
        UserEntity alice = createUser("alice");
        UUID keptToken = importToken(alice, "group-keep-secret-1");
        UUID revokedToken = importToken(alice, "group-revoke-secret-2");

        MvcResult created = mvc.perform(post("/api/v1/game-tokens/groups").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"name":"filter-group"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        UUID groupId = UUID.fromString(mapper.readTree(created.getResponse().getContentAsString())
                .get("data").get("id").asString());

        mvc.perform(post("/api/v1/game-tokens/groups/" + groupId + "/members")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tokenId\":\"" + keptToken + "\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/game-tokens/groups/" + groupId + "/members")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tokenId\":\"" + revokedToken + "\"}"))
                .andExpect(status().isOk());

        mvc.perform(delete("/api/v1/game-tokens/" + revokedToken).header(AUTH, bearer(alice)))
                .andExpect(status().isOk());

        mvc.perform(get("/api/v1/game-tokens/groups").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].tokenIds.length()").value(1))
                .andExpect(jsonPath("$.data[0].tokenIds[0]").value(keptToken.toString()));
        // 成员关联历史行仍保留，仅查询侧过滤 REVOKED
        assertEquals(2, jdbc.queryForObject(
                "SELECT count(*) FROM token_group_members WHERE group_id = ?", Integer.class, groupId));
    }

    @Test
    void updateRotatesCredentialAndRejectsDuplicateFingerprint() throws Exception {
        UserEntity alice = createUser("alice");
        UUID tokenId = importToken(alice, "rotate-secret-abc");
        importToken(alice, "other-secret-xyz");

        mvc.perform(put("/api/v1/game-tokens/" + tokenId).header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"platform":"qq","accountName":"renamed","credential":"new-secret-xyz"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.platform").value("qq"))
                .andExpect(jsonPath("$.data.accountName").value("renamed"))
                .andExpect(jsonPath("$.data.maskedHint").value("new****xyz"));
        mvc.perform(post("/api/v1/game-tokens/" + tokenId + "/reveal").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.credential").value("new-secret-xyz"));

        mvc.perform(put("/api/v1/game-tokens/" + tokenId).header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"platform":"qq","accountName":"renamed","credential":"other-secret-xyz"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TOKEN_DUPLICATE"));
    }

    @Test
    void groupsCrudAndCrossUserBindingIsForbidden() throws Exception {
        UserEntity alice = createUser("alice");
        UserEntity bob = createUser("bob");
        UUID aliceToken = importToken(alice, "group-secret-abc");

        MvcResult created = mvc.perform(post("/api/v1/game-tokens/groups").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"name":"main"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("main"))
                .andReturn();
        UUID groupId = UUID.fromString(mapper.readTree(created.getResponse().getContentAsString())
                .get("data").get("id").asString());

        mvc.perform(post("/api/v1/game-tokens/groups").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"name":"main"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TOKEN_GROUP_NAME_TAKEN"));

        String memberBody = "{\"tokenId\":\"" + aliceToken + "\"}";
        mvc.perform(post("/api/v1/game-tokens/groups/" + groupId + "/members")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON).content(memberBody))
                .andExpect(status().isOk());
        // 幂等重复加入
        mvc.perform(post("/api/v1/game-tokens/groups/" + groupId + "/members")
                        .header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON).content(memberBody))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/game-tokens/groups").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].tokenIds[0]").value(aliceToken.toString()));

        // bob 用 alice 的 groupId → 404；bob 在自己的组里绑定 alice 的 token → 403 FORBIDDEN_OWNER
        mvc.perform(post("/api/v1/game-tokens/groups/" + groupId + "/members")
                        .header(AUTH, bearer(bob)).contentType(MediaType.APPLICATION_JSON).content(memberBody))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TOKEN_GROUP_NOT_FOUND"));

        MvcResult bobGroup = mvc.perform(post("/api/v1/game-tokens/groups").header(AUTH, bearer(bob))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"name":"bob-main"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        UUID bobGroupId = UUID.fromString(mapper.readTree(bobGroup.getResponse().getContentAsString())
                .get("data").get("id").asString());
        mvc.perform(post("/api/v1/game-tokens/groups/" + bobGroupId + "/members")
                        .header(AUTH, bearer(bob)).contentType(MediaType.APPLICATION_JSON).content(memberBody))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN_OWNER"));

        mvc.perform(delete("/api/v1/game-tokens/groups/" + groupId + "/members/" + aliceToken)
                        .header(AUTH, bearer(alice)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/game-tokens/groups").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].tokenIds.length()").value(0));
        mvc.perform(delete("/api/v1/game-tokens/groups/" + groupId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/v1/game-tokens/groups/" + groupId).header(AUTH, bearer(alice)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TOKEN_GROUP_NOT_FOUND"));
    }

    @Test
    void gameRolesCrudIsOwnedAndDuplicateRejected() throws Exception {
        UserEntity alice = createUser("alice");
        UserEntity bob = createUser("bob");
        UUID aliceToken = importToken(alice, "roles-secret-abc");
        UUID bobToken = importToken(bob, "bob-roles-secret");
        String roleBody = """
                {"roleKey":"role-a","nickname":"Alice角色","server":"s1"}
                """;
        String base = "/api/v1/game-tokens/" + aliceToken + "/roles";

        MvcResult created = mvc.perform(post(base).header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON).content(roleBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roleKey").value("role-a"))
                .andExpect(jsonPath("$.data.server").value("s1"))
                .andReturn();
        UUID roleId = UUID.fromString(mapper.readTree(created.getResponse().getContentAsString())
                .get("data").get("id").asString());

        mvc.perform(post(base).header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON).content(roleBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("GAME_ROLE_DUPLICATE"));
        mvc.perform(get(base).header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
        mvc.perform(put(base + "/" + roleId).header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"roleKey":"role-b","nickname":"new","server":"s2"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roleKey").value("role-b"))
                .andExpect(jsonPath("$.data.nickname").value("new"));

        // 跨用户：bob 访问/修改/删除 alice 的 token 或角色 → 统一 404 TOKEN_NOT_FOUND
        mvc.perform(get(base).header(AUTH, bearer(bob)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TOKEN_NOT_FOUND"));
        mvc.perform(put(base + "/" + roleId).header(AUTH, bearer(bob))
                        .contentType(MediaType.APPLICATION_JSON).content(roleBody))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TOKEN_NOT_FOUND"));
        mvc.perform(delete(base + "/" + roleId).header(AUTH, bearer(bob)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TOKEN_NOT_FOUND"));

        // bob 用自己 token 路径操作 alice 的 roleId → 角色不在该 token 下，404 GAME_ROLE_NOT_FOUND
        mvc.perform(put("/api/v1/game-tokens/" + bobToken + "/roles/" + roleId).header(AUTH, bearer(bob))
                        .contentType(MediaType.APPLICATION_JSON).content(roleBody))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("GAME_ROLE_NOT_FOUND"));

        mvc.perform(delete(base + "/" + roleId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk());
        mvc.perform(get(base).header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(delete(base + "/" + roleId).header(AUTH, bearer(alice)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("GAME_ROLE_NOT_FOUND"));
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

    private static String importBody(String platform, String accountName, String credential) {
        return """
                {"entries":[{"platform":"%s","accountName":"%s","credential":"%s"}]}
                """.formatted(platform, accountName, credential);
    }

    private UUID importToken(UserEntity user, String credential) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/game-tokens/import/confirm")
                        .header(AUTH, bearer(user)).contentType(MediaType.APPLICATION_JSON)
                        .content(importBody("wechat", "acct-" + user.getUsername(), credential)))
                .andExpect(status().isOk())
                .andReturn();
        return UUID.fromString(mapper.readTree(result.getResponse().getContentAsString())
                .get("data").get(0).get("id").asString());
    }
}
