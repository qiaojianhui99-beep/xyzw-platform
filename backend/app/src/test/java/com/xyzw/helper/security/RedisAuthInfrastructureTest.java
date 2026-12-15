package com.xyzw.helper.security;

import com.xyzw.helper.config.RedisConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.xyzw.helper.security.RedisRefreshSessionStore.RotationStatus.*;
import static org.junit.jupiter.api.Assertions.*;

/** 独立 Redis 8.2 容器，测试真正的 Lua 原子行为；不连接开发 Redis。 */
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringJUnitConfig(RedisAuthInfrastructureTest.TestConfig.class)
@TestPropertySource(properties = {"xyzw.auth.session.sliding-ttl=10s", "xyzw.auth.session.absolute-ttl=60s"})
class RedisAuthInfrastructureTest {
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8.2-alpine"))
            .withExposedPorts(6379);

    @Autowired StringRedisTemplate redis;
    @Autowired RedisRefreshSessionStore sessions;
    @Autowired RedisAuthRateLimiter limiter;

    private UUID userId;
    private RefreshToken token;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        token = RefreshToken.generate();
    }

    @AfterEach
    void cleanDatabase() {
        try (var connection = redis.getConnectionFactory().getConnection()) {
            connection.serverCommands().flushDb();
        }
    }

    @Test
    void createStoresOnlyHashAndKeepsSessionIndexWithoutTtl() {
        assertEquals(10000, sessions.create(userId, 4, token));
        var fields = redis.opsForHash().entries(hash(token));
        assertEquals(token.secretHash(), fields.get("tokenHash"));
        assertEquals("4", fields.get("av"));
        assertEquals("VALID", fields.get("status"));
        assertEquals("1", fields.get("generation"));
        assertFalse(fields.values().contains(token.value()));
        assertFalse(fields.values().contains(token.value().substring(44)));
        assertEquals(Boolean.TRUE, redis.opsForSet().isMember(index(userId), token.sid()));
        assertEquals(-1L, redis.getExpire(index(userId)));
        assertTrue(ttl(token) > 0 && ttl(token) <= 10000);
        var session = sessions.find(token.sid()).orElseThrow();
        assertEquals(userId, session.userId());
        assertEquals(4, session.authVersion());
        assertEquals(1, session.generation());
        assertEquals(60000, Duration.between(session.createdAt(), session.absoluteExpiresAt()).toMillis());
    }

    @Test
    void collisionNeverOverwritesExistingSession() {
        sessions.create(userId, 4, token);
        assertThrows(IllegalStateException.class, () -> sessions.create(UUID.randomUUID(), 8, token));
        assertEquals(userId, sessions.find(token.sid()).orElseThrow().userId());
        assertEquals(4, sessions.find(token.sid()).orElseThrow().authVersion());
    }

    @Test
    void successfulRotationUpdatesHashGenerationAndSlidingLeaseOnly() {
        sessions.create(userId, 4, token);
        var before = sessions.find(token.sid()).orElseThrow();
        RefreshToken next = token.rotateSecret();
        redis.expire(hash(token), Duration.ofMillis(5000));
        var result = sessions.rotate(userId, 4, true, token, next);
        assertEquals(OK, result.status());
        assertEquals(10000, result.ttlMillis());
        var after = sessions.find(token.sid()).orElseThrow();
        assertEquals(before.createdAt(), after.createdAt());
        assertEquals(before.absoluteExpiresAt(), after.absoluteExpiresAt());
        assertEquals(2, after.generation());
        assertEquals(next.secretHash(), redis.opsForHash().get(hash(token), "tokenHash"));
        assertTrue(ttl(token) > 5000 && ttl(token) <= 10000);
    }

    @Test
    void absoluteExpiryCapsSlidingLease() {
        sessions.create(userId, 4, token);
        long deadline = redis.execute(RedisScript.of("""
                local clock = redis.call('TIME')
                local deadline = tonumber(clock[1]) * 1000 + math.floor(tonumber(clock[2]) / 1000) + 3000
                redis.call('HSET', KEYS[1], 'absoluteExpiresAt', string.format('%.0f', deadline))
                return deadline
                """, Long.class), List.of(hash(token)));
        var result = sessions.rotate(userId, 4, true, token, token.rotateSecret());
        assertEquals(OK, result.status());
        assertTrue(result.ttlMillis() > 0 && result.ttlMillis() <= 3000);
        assertTrue(ttl(token) <= 3000);
        assertEquals(deadline, sessions.find(token.sid()).orElseThrow().absoluteExpiresAt().toEpochMilli());
    }

    @Test
    void expiredAbsoluteDeadlineRejectsAndRemovesSession() {
        sessions.create(userId, 4, token);
        redis.opsForHash().put(hash(token), "absoluteExpiresAt", "1");
        assertEquals(INVALID, sessions.rotate(userId, 4, true, token, token.rotateSecret()).status());
        assertRemoved(userId, token);
    }

    @Test
    void replayingPreviousSecretRevokesWholeSession() {
        sessions.create(userId, 4, token);
        RefreshToken next = token.rotateSecret();
        assertEquals(OK, sessions.rotate(userId, 4, true, token, next).status());
        assertEquals(INVALID, sessions.rotate(userId, 4, true, token, token.rotateSecret()).status());
        assertRemoved(userId, token);
        assertEquals(INVALID, sessions.rotate(userId, 4, true, next, next.rotateSecret()).status());
    }

    @Test
    void authVersionMismatchRevokesAndDoesNotLoseBigintPrecision() {
        long large = 9007199254740992L;
        sessions.create(userId, large, token);
        assertEquals(REVOKED, sessions.rotate(userId, large + 1, true, token, token.rotateSecret()).status());
        assertRemoved(userId, token);
    }

    @Test
    void disabledOrMissingDatabaseUserRevokesSession() {
        sessions.create(userId, 4, token);
        assertEquals(REVOKED, sessions.rotate(userId, 4, false, token, token.rotateSecret()).status());
        assertRemoved(userId, token);
    }

    @Test
    void missingHashPrunesStaleIndex() {
        redis.opsForSet().add(index(userId), token.sid());
        assertEquals(INVALID, sessions.rotate(userId, 4, true, token, token.rotateSecret()).status());
        assertRemoved(userId, token);
        assertTrue(sessions.find(token.sid()).isEmpty());
    }

    @Test
    void wrongUserCannotRotateOrDeleteForeignSession() {
        sessions.create(userId, 4, token);
        UUID wrongUser = UUID.randomUUID();
        assertEquals(INVALID, sessions.rotate(wrongUser, 4, true, token, token.rotateSecret()).status());
        assertFalse(sessions.revokeWithToken(wrongUser, token));
        assertFalse(sessions.revokeAuthenticated(wrongUser, token.sid()));
        assertEquals(userId, sessions.find(token.sid()).orElseThrow().userId());
        assertEquals(Boolean.TRUE, redis.opsForSet().isMember(index(userId), token.sid()));
    }

    @Test
    void cookieLogoutRequiresCurrentSecretAndIsIdempotent() {
        sessions.create(userId, 4, token);
        assertFalse(sessions.revokeWithToken(userId, token.rotateSecret()));
        assertTrue(sessions.find(token.sid()).isPresent());
        assertTrue(sessions.revokeWithToken(userId, token));
        assertFalse(sessions.revokeWithToken(userId, token));
        assertRemoved(userId, token);
    }

    @Test
    void authenticatedLogoutDeletesOnlyMatchingOwnersSession() {
        sessions.create(userId, 4, token);
        assertTrue(sessions.revokeAuthenticated(userId, token.sid()));
        assertRemoved(userId, token);
    }

    @Test
    void revokeAllRemovesOwnedHashesAndStaleIndexWithoutDeletingOthers() {
        sessions.create(userId, 4, token);
        RefreshToken second = RefreshToken.generate();
        sessions.create(userId, 4, second);
        RefreshToken expired = RefreshToken.generate();
        redis.opsForSet().add(index(userId), expired.sid());
        UUID otherUser = UUID.randomUUID();
        RefreshToken foreign = RefreshToken.generate();
        sessions.create(otherUser, 2, foreign);
        redis.opsForSet().add(index(userId), foreign.sid());
        assertEquals(2, sessions.revokeAll(userId));
        assertEquals(Boolean.FALSE, redis.hasKey(index(userId)));
        assertTrue(sessions.find(token.sid()).isEmpty());
        assertTrue(sessions.find(second.sid()).isEmpty());
        assertEquals(otherUser, sessions.find(foreign.sid()).orElseThrow().userId());
        assertEquals(0, sessions.revokeAll(userId));
    }

    @Test
    void concurrentRefreshHasOnlyOneWinnerThenReplayRevokesIt() throws Exception {
        sessions.create(userId, 4, token);
        List<RedisRefreshSessionStore.RotationStatus> results = concurrent(2,
                () -> sessions.rotate(userId, 4, true, token, token.rotateSecret()).status());
        assertEquals(1, results.stream().filter(OK::equals).count());
        assertEquals(1, results.stream().filter(INVALID::equals).count());
        assertRemoved(userId, token);
    }

    @Test
    void loginLocksAtThresholdAndSuccessfulLoginClearsBothDimensions() {
        String ip = "192.0.2.1";
        assertTrue(limiter.checkLogin("Alice", ip).allowed());
        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.checkLogin("ALICE", ip).allowed());
            limiter.recordLoginFailure("Alice", ip);
        }
        var blocked = limiter.checkLogin("alice", ip);
        assertFalse(blocked.allowed());
        assertTrue(blocked.retryAfterSeconds() > 0 && blocked.retryAfterSeconds() <= 900);
        assertEquals("5", redis.opsForValue().get("rate:login:user:alice"));
        assertEquals("5", redis.opsForValue().get("rate:login:ip:" + ip));
        limiter.clearLoginFailures("alice", ip);
        assertTrue(limiter.checkLogin("alice", ip).allowed());
        assertEquals(Boolean.FALSE, redis.hasKey("rate:login:user:alice"));
        assertEquals(Boolean.FALSE, redis.hasKey("rate:login:ip:" + ip));
    }

    @Test
    void ipLimitAppliesAcrossDifferentUsernames() {
        String ip = "192.0.2.2";
        for (int i = 0; i < 20; i++) {
            limiter.recordLoginFailure("user" + i, ip);
        }
        assertFalse(limiter.checkLogin("fresh_user", ip).allowed());
        assertTrue(limiter.checkLogin("fresh_user", "192.0.2.3").allowed());
    }

    @Test
    void furtherFailuresDoNotExtendFixedWindowAndBrokenTtlIsRepaired() {
        String ip = "192.0.2.4";
        limiter.recordLoginFailure("alice", ip);
        redis.expire("rate:login:user:alice", Duration.ofSeconds(5));
        redis.expire("rate:login:ip:" + ip, Duration.ofSeconds(5));
        limiter.recordLoginFailure("alice", ip);
        assertTrue(redis.getExpire("rate:login:user:alice", TimeUnit.MILLISECONDS) <= 5000);
        assertTrue(redis.getExpire("rate:login:ip:" + ip, TimeUnit.MILLISECONDS) <= 5000);
        redis.opsForValue().set("rate:login:user:alice", "5");
        assertFalse(limiter.checkLogin("alice", ip).allowed());
        assertTrue(redis.getExpire("rate:login:user:alice", TimeUnit.MILLISECONDS) > 0);
    }

    @Test
    void concurrentFailureIncrementsDoNotLoseUpdates() throws Exception {
        concurrent(40, () -> {
            limiter.recordLoginFailure("parallel", "192.0.2.5");
            return true;
        });
        assertEquals("40", redis.opsForValue().get("rate:login:user:parallel"));
        assertEquals("40", redis.opsForValue().get("rate:login:ip:192.0.2.5"));
        assertTrue(redis.getExpire("rate:login:user:parallel") > 0);
    }

    @Test
    void registrationQuotaIsAtomicAndBlockedCallsDoNotExtendWindow() throws Exception {
        String ip = "192.0.2.6";
        List<Boolean> results = concurrent(30, () -> limiter.acquireRegistration(ip).allowed());
        assertEquals(10, results.stream().filter(Boolean::booleanValue).count());
        assertEquals("10", redis.opsForValue().get("rate:register:ip:" + ip));
        redis.expire("rate:register:ip:" + ip, Duration.ofSeconds(5));
        var blocked = limiter.acquireRegistration(ip);
        assertFalse(blocked.allowed());
        assertTrue(blocked.retryAfterSeconds() >= 1 && blocked.retryAfterSeconds() <= 5);
        assertTrue(redis.getExpire("rate:register:ip:" + ip, TimeUnit.MILLISECONDS) <= 5000);
        assertTrue(limiter.acquireRegistration("192.0.2.7").allowed());
    }

    private long ttl(RefreshToken value) {
        return redis.getExpire(hash(value), TimeUnit.MILLISECONDS);
    }

    private String hash(RefreshToken value) {
        return "auth:rt:" + value.sid();
    }

    private String index(UUID id) {
        return "auth:user:sessions:" + id;
    }

    private void assertRemoved(UUID id, RefreshToken value) {
        assertEquals(Boolean.FALSE, redis.hasKey(hash(value)));
        assertEquals(Boolean.FALSE, redis.opsForSet().isMember(index(id), value.sid()));
    }

    private <T> List<T> concurrent(int count, Callable<T> operation) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(Math.min(count, 8))) {
            List<java.util.concurrent.Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                futures.add(pool.submit(() -> {
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Timed out waiting for concurrent operation");
                    }
                    return operation.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (var future : futures) {
                results.add(future.get(10, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            start.countDown();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @Import({RedisConfig.class, RedisRefreshSessionStore.class, RedisAuthRateLimiter.class})
    static class TestConfig {
        @Bean
        LettuceConnectionFactory redisConnectionFactory() {
            return new LettuceConnectionFactory(new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
        }
    }
}
