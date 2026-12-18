package com.xyzw.helper.persistence;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.mapper.RoleMapper;
import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.mapper.UserRoleMapper;
import com.xyzw.helper.model.entity.UserEntity;
import com.xyzw.helper.model.entity.UserRoleEntity;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** 独立 PostgreSQL 17 容器验证 Flyway、Flex 映射和数据库约束，不连接 local 开发库。 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class UserPersistenceTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired UserMapper users;
    @Autowired RoleMapper roles;
    @Autowired UserRoleMapper userRoles;
    @Autowired UserRepository repository;
    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;

    @BeforeEach
    void cleanUsers() {
        jdbc.execute("TRUNCATE users CASCADE");
    }

    @Test
    void migrationSeedsRolesAndIsRepeatableWithoutReapplyingScripts() {
        assertEquals(2, jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success AND version IN ('1', '2')", Integer.class));
        assertEquals(List.of("ROLE_ADMIN", "ROLE_USER"), jdbc.queryForList(
                "SELECT name FROM user_roles ORDER BY name", String.class));
        assertNotNull(roles.findByName("ROLE_USER").getId());
        assertEquals(0, flyway.migrate().migrationsExecuted);
    }

    @Test
    void userRoundTripPreservesUuidDefaultsAndTimezoneAwareDates() {
        UserEntity user = user("alice");
        repository.insert(user);
        UserEntity actual = users.findByUsername("alice");
        assertEquals(user.getId(), actual.getId());
        assertEquals(user.getId(), users.selectOneById(user.getId()).getId());
        assertEquals("ACTIVE", actual.getStatus());
        assertEquals(0L, actual.getAuthVersion());
        assertNotNull(actual.getCreatedAt());
        assertNotNull(actual.getUpdatedAt());
        assertTrue(actual.getCreatedAt().isBefore(OffsetDateTime.now().plusSeconds(5)));
        assertEquals(user.getPasswordHash(), actual.getPasswordHash());
        assertFalse(actual.toString().contains(user.getPasswordHash()));
        assertNull(users.findByUsername("missing"));
    }

    @Test
    void compositeRoleMappingWorksAndUserDeleteCascades() {
        UserEntity user = user("roles_test");
        repository.insert(user);
        for (String roleName : List.of("ROLE_USER", "ROLE_ADMIN")) {
            UserRoleEntity relation = new UserRoleEntity();
            relation.setUserId(user.getId());
            relation.setRoleId(roles.findByName(roleName).getId());
            userRoles.insert(relation);
        }
        assertEquals(List.of("ROLE_ADMIN", "ROLE_USER"), userRoles.findRoleNames(user.getId()));
        users.deleteById(user.getId());
        assertTrue(userRoles.findRoleNames(user.getId()).isEmpty());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM user_user_roles", Integer.class));
    }

    @Test
    void usernameUniqueConstraintBecomesBusinessConflict() {
        repository.insert(user("duplicate"));
        BusinessException exception = assertThrows(BusinessException.class,
                () -> repository.insert(user("duplicate")));
        assertEquals(ErrorCode.USERNAME_TAKEN, exception.getErrorCode());
        assertEquals(409, exception.getErrorCode().getHttpStatus());
    }

    @Test
    void primaryKeyConflictIsNotMisreportedAsUsernameTaken() {
        UserEntity first = user("first");
        repository.insert(first);
        UserEntity second = user("second");
        second.setId(first.getId());
        assertThrows(DuplicateKeyException.class, () -> repository.insert(second));
    }

    @Test
    void databaseRejectsNonNormalizedUsernamesAndInvalidAccountState() {
        assertThrows(DataIntegrityViolationException.class, () -> repository.insert(user("UPPERCASE")));
        UserEntity invalidStatus = user("invalid_status");
        invalidStatus.setStatus("UNKNOWN");
        assertThrows(DataIntegrityViolationException.class, () -> repository.insert(invalidStatus));
        UserEntity invalidVersion = user("invalid_version");
        invalidVersion.setAuthVersion(-1L);
        assertThrows(DataIntegrityViolationException.class, () -> repository.insert(invalidVersion));
    }

    @Test
    void concurrentDuplicateRegistrationHasOneWinnerAndOneBusinessConflict() throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var task = (java.util.concurrent.Callable<String>) () -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("start timed out");
                }
                try {
                    repository.insert(user("concurrent"));
                    return "CREATED";
                } catch (BusinessException exception) {
                    return exception.getErrorCode().name();
                }
            };
            var first = pool.submit(task);
            var second = pool.submit(task);
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            assertEquals(List.of("CREATED", "USERNAME_TAKEN"),
                    java.util.stream.Stream.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS))
                            .sorted().toList());
            assertEquals(1, jdbc.queryForObject(
                    "SELECT count(*) FROM users WHERE username = 'concurrent'", Integer.class));
        } finally {
            start.countDown();
        }
    }

    @Test
    void lockFirstUserRegistrationReturnsRowWithoutVoidMappingError() {
        assertEquals(1, users.lockFirstUserRegistration());
    }

    private UserEntity user(String username) {
        UserEntity user = new UserEntity();
        user.setId(UUID.randomUUID());
        user.setUsername(username);
        user.setPasswordHash("test-only-password-hash");
        user.setDisplayName("测试用户");
        return user;
    }
}
