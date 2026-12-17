package com.xyzw.helper.persistence;

import com.xyzw.helper.mapper.GameRoleMapper;
import com.xyzw.helper.mapper.GameTokenMapper;
import com.xyzw.helper.mapper.TokenGroupMapper;
import com.xyzw.helper.mapper.TokenGroupMemberMapper;
import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.model.entity.GameRoleEntity;
import com.xyzw.helper.model.entity.GameTokenEntity;
import com.xyzw.helper.model.entity.TokenGroupEntity;
import com.xyzw.helper.model.entity.UserEntity;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** V4 token vault 的迁移幂等、外键级联、唯一约束、跨用户绑定与归属索引验证。 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class TokenVaultPersistenceTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired UserMapper users;
    @Autowired GameTokenMapper tokens;
    @Autowired TokenGroupMapper groups;
    @Autowired TokenGroupMemberMapper members;
    @Autowired GameRoleMapper roles;
    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE users CASCADE");
    }

    @Test
    void migrationReappliesCleanlyAndOwnershipIndexExists() {
        assertEquals(0, flyway.migrate().migrationsExecuted);
        assertEquals(4, jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success AND version IN ('1','2','4','8')",
                Integer.class));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM pg_indexes WHERE schemaname = 'public' "
                        + "AND tablename = 'game_tokens' AND indexname = 'idx_game_tokens_user'",
                Integer.class));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM pg_indexes WHERE schemaname = 'public' "
                        + "AND tablename = 'token_group_members' AND indexname = 'idx_token_group_members_token'",
                Integer.class));
        String partialIndexDef = jdbc.queryForObject("""
                SELECT indexdef FROM pg_indexes
                WHERE schemaname = 'public'
                  AND tablename = 'game_tokens'
                  AND indexname = 'uk_game_tokens_user_fingerprint'
                """, String.class);
        assertNotNull(partialIndexDef);
        assertTrue(partialIndexDef.contains("UNIQUE INDEX"), "应为唯一索引: " + partialIndexDef);
        assertTrue(partialIndexDef.contains("REVOKED"), "应过滤 REVOKED 记录（R2 部分唯一索引）: " + partialIndexDef);
    }

    @Test
    void revokedTokenDoesNotBlockReinsertingSameFingerprintForSameUser() {
        UserEntity alice = newUser("alice");
        String fingerprint = "9".repeat(64);

        GameTokenEntity first = insertToken(alice.getId(), fingerprint);
        assertEquals(1, tokens.countByUserAndFingerprint(alice.getId(), fingerprint));

        assertEquals(1, tokens.revoke(first.getId(), alice.getId()));
        assertEquals(0, tokens.countByUserAndFingerprint(alice.getId(), fingerprint),
                "REVOKED 记录不得计入判重");

        GameTokenEntity reimported = insertToken(alice.getId(), fingerprint);
        assertNotEquals(first.getId(), reimported.getId());
        assertEquals(1, tokens.countByUserAndFingerprint(alice.getId(), fingerprint));
        assertThrows(DataIntegrityViolationException.class, () -> insertToken(alice.getId(), fingerprint),
                "同用户两条 ACTIVE 仍受部分唯一索引拦截");
    }

    @Test
    void duplicateFingerprintPerUserIsRejectedAndOtherUserMayReuse() {
        UserEntity alice = newUser("alice");
        UserEntity bob = newUser("bob");
        String fingerprint = "a".repeat(64);

        GameTokenEntity first = insertToken(alice.getId(), fingerprint);
        assertEquals(fingerprint, tokens.findOwnedById(first.getId(), alice.getId()).getCredentialFingerprint());
        assertNull(tokens.findOwnedById(first.getId(), bob.getId()), "跨用户按 id 查询必须未命中");

        assertThrows(DataIntegrityViolationException.class, () -> insertToken(alice.getId(), fingerprint));
        assertNotNull(insertToken(bob.getId(), fingerprint), "相同指纹属于不同用户时允许并存");
    }

    @Test
    void deletingUserCascadesTokenVaultRows() {
        UserEntity alice = newUser("alice");
        GameTokenEntity token = insertToken(alice.getId(), "b".repeat(64));
        TokenGroupEntity group = insertGroup(alice.getId(), "主力");
        GameRoleEntity role = insertRole(token.getId(), "role-1");
        assertEquals(1, members.insertMember(group.getId(), token.getId(), alice.getId()));
        assertEquals(List.of(token.getId()), members.findTokenIds(group.getId(), alice.getId()));
        assertEquals(role.getId(), roles.findOwnedByTokenId(token.getId(), alice.getId()).get(0).getId());

        users.deleteById(alice.getId());

        assertEquals(0, count("game_tokens"));
        assertEquals(0, count("token_groups"));
        assertEquals(0, count("token_group_members"));
        assertEquals(0, count("game_roles"));
    }

    @Test
    void crossUserMembershipIsRejectedByCompositeForeignKeys() {
        UserEntity alice = newUser("alice");
        UserEntity bob = newUser("bob");
        GameTokenEntity tokenOfAlice = insertToken(alice.getId(), "c".repeat(64));
        TokenGroupEntity groupOfBob = insertGroup(bob.getId(), "bob-group");

        // bob 的分组 + alice 的 token + user_id=bob：token 侧复合外键拒绝
        assertThrows(DataIntegrityViolationException.class,
                () -> members.insertMember(groupOfBob.getId(), tokenOfAlice.getId(), bob.getId()));
        // 两个资源都属于 alice，但 user_id 填 bob：两侧复合外键都拒绝
        TokenGroupEntity groupOfAlice = insertGroup(alice.getId(), "alice-group");
        assertThrows(DataIntegrityViolationException.class,
                () -> members.insertMember(groupOfAlice.getId(), tokenOfAlice.getId(), bob.getId()));
        assertEquals(0, count("token_group_members"));
    }

    @Test
    void gameRoleUniquePerTokenAndOwnedQueryFiltersByUser() {
        UserEntity alice = newUser("alice");
        UserEntity bob = newUser("bob");
        GameTokenEntity token = insertToken(alice.getId(), "d".repeat(64));
        insertRole(token.getId(), "role-b");
        insertRole(token.getId(), "role-a");

        assertThrows(DataIntegrityViolationException.class, () -> insertRole(token.getId(), "role-a"));
        assertEquals(List.of("role-a", "role-b"), roles.findOwnedByTokenId(token.getId(), alice.getId()).stream()
                .map(GameRoleEntity::getRoleKey).toList());
        assertTrue(roles.findOwnedByTokenId(token.getId(), bob.getId()).isEmpty());
    }

    @Test
    void groupNameUniquePerUser() {
        UserEntity alice = newUser("alice");
        UserEntity bob = newUser("bob");
        insertGroup(alice.getId(), "主力");
        assertThrows(DataIntegrityViolationException.class, () -> insertGroup(alice.getId(), "主力"));
        assertNotNull(insertGroup(bob.getId(), "主力"), "不同用户可以同名分组");
    }

    @Test
    void invalidStatusAndFingerprintAreRejectedByCheckConstraints() {
        UserEntity alice = newUser("alice");
        GameTokenEntity invalidStatus = tokenEntity(alice.getId(), "e".repeat(64));
        invalidStatus.setStatus("UNKNOWN");
        assertThrows(DataIntegrityViolationException.class, () -> tokens.insertSelective(invalidStatus));

        assertThrows(DataIntegrityViolationException.class, () -> insertToken(alice.getId(), "not-a-hex"));

        GameTokenEntity emptyCredential = tokenEntity(alice.getId(), "f".repeat(64));
        emptyCredential.setCredential(new byte[0]);
        assertThrows(DataIntegrityViolationException.class, () -> tokens.insertSelective(emptyCredential));
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private UserEntity newUser(String username) {
        UserEntity user = new UserEntity();
        user.setId(UUID.randomUUID());
        user.setUsername(username);
        user.setPasswordHash("test-only-password-hash");
        user.setDisplayName("测试用户");
        users.insertSelective(user);
        return user;
    }

    private GameTokenEntity insertToken(UUID userId, String fingerprint) {
        GameTokenEntity token = tokenEntity(userId, fingerprint);
        tokens.insertSelective(token);
        return token;
    }

    private GameTokenEntity tokenEntity(UUID userId, String fingerprint) {
        GameTokenEntity token = new GameTokenEntity();
        token.setId(UUID.randomUUID());
        token.setUserId(userId);
        token.setPlatform("wechat");
        token.setAccountName("acct-" + token.getId());
        token.setCredential(new byte[]{1, 2, 3, 4});
        token.setCredentialFingerprint(fingerprint);
        token.setMaskedHint("abc****xyz");
        return token;
    }

    private TokenGroupEntity insertGroup(UUID userId, String name) {
        TokenGroupEntity group = new TokenGroupEntity();
        group.setId(UUID.randomUUID());
        group.setUserId(userId);
        group.setName(name);
        groups.insertSelective(group);
        return group;
    }

    private GameRoleEntity insertRole(UUID tokenId, String roleKey) {
        GameRoleEntity role = new GameRoleEntity();
        role.setId(UUID.randomUUID());
        role.setTokenId(tokenId);
        role.setRoleKey(roleKey);
        role.setNickname("角色-" + roleKey);
        role.setServer("s1");
        roles.insertSelective(role);
        return role;
    }
}
