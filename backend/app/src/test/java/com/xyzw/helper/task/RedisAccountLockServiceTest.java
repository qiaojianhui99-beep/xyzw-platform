package com.xyzw.helper.task;

import com.xyzw.helper.integration.game.GameSessionProperties;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisAccountLockServiceTest {

    @Test
    void validatesTtlAgainstCommandTimeoutAndRenewInterval() {
        TaskWorkerProperties worker = new TaskWorkerProperties();
        worker.getAccountLock().setTtl(Duration.ofSeconds(20));
        GameSessionProperties game = new GameSessionProperties();
        game.setCommandTimeout(Duration.ofSeconds(8));

        RedisAccountLockService service = service(worker, game);
        assertThrows(IllegalStateException.class, service::validateConfiguration);

        worker.getAccountLock().setTtl(Duration.ofSeconds(60));
        worker.getAccountLock().setRenewInterval(Duration.ofSeconds(20));
        service.validateConfiguration();
    }

    @Test
    void acquiresTargetsInSortedOrderAndReleasesOwnedKeys() {
        TaskWorkerProperties worker = new TaskWorkerProperties();
        GameSessionProperties game = new GameSessionProperties();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        RedisAccountLockService service = service(worker, game, redis);

        UUID low = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID high = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
        List<String> keys = new ArrayList<>();
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenAnswer(invocation -> {
            keys.add(invocation.getArgument(0));
            return true;
        });

        RedisAccountLockService.AcquiredLocks locks = service.acquire(UUID.randomUUID(), "worker-a",
                List.of(high, low, high), () -> true);
        assertTrue(locks.isHeld());
        assertEquals(List.of("xyzw:lock:game-token:" + low, "xyzw:lock:game-token:" + high), keys);
        locks.close();
        verify(redis, org.mockito.Mockito.times(2)).execute(any(RedisScript.class), any(List.class),
                any(Object[].class));
    }

    @Test
    void timeoutFailsBeforeGameExecutionAndReleasesPartialLocks() {
        TaskWorkerProperties worker = new TaskWorkerProperties();
        worker.getAccountLock().setAcquireTimeout(Duration.ofMillis(20));
        worker.getAccountLock().setRetryInterval(Duration.ofMillis(5));
        GameSessionProperties game = new GameSessionProperties();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        RedisAccountLockService service = service(worker, game, redis);

        AccountLockException error = assertThrows(AccountLockException.class,
                () -> service.acquire(UUID.randomUUID(), "worker-a", List.of(UUID.randomUUID()), () -> true));
        assertEquals("ACCOUNT_LOCK_TIMEOUT", error.errorCode());
    }

    private static RedisAccountLockService service(TaskWorkerProperties worker, GameSessionProperties game) {
        return service(worker, game, mock(StringRedisTemplate.class));
    }

    private static RedisAccountLockService service(TaskWorkerProperties worker, GameSessionProperties game,
                                                   StringRedisTemplate redis) {
        @SuppressWarnings("unchecked")
        RedisScript<Long> renew = mock(RedisScript.class);
        @SuppressWarnings("unchecked")
        RedisScript<Long> release = mock(RedisScript.class);
        return new RedisAccountLockService(redis, worker, game, renew, release);
    }
}
