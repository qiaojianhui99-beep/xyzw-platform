package com.xyzw.helper.task;

import com.xyzw.helper.integration.game.GameSessionProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * Phase 8 P8-1.3：跨 Worker 进程的同账号互斥锁。
 * 获取使用 SET NX PX；续期与释放都通过比较 owner 的 Lua 脚本，禁止误删他人锁。
 * Redis 故障一律 fail-closed，不退化为仅进程内锁。
 */
@Component
public class RedisAccountLockService {

    private static final Logger log = LoggerFactory.getLogger(RedisAccountLockService.class);
    private static final String KEY_PREFIX = "xyzw:lock:game-token:";

    private final StringRedisTemplate redis;
    private final TaskWorkerProperties properties;
    private final GameSessionProperties gameProperties;
    private final RedisScript<Long> renewScript;
    private final RedisScript<Long> releaseScript;

    public RedisAccountLockService(StringRedisTemplate redis,
                                   TaskWorkerProperties properties,
                                   GameSessionProperties gameProperties,
                                   @Qualifier("accountLockRenewScript") RedisScript<Long> renewScript,
                                   @Qualifier("accountLockReleaseScript") RedisScript<Long> releaseScript) {
        this.redis = redis;
        this.properties = properties;
        this.gameProperties = gameProperties;
        this.renewScript = renewScript;
        this.releaseScript = releaseScript;
    }

    /** Worker 启动时校验 TTL 必须覆盖命令超时与两次续期间隔。 */
    public void validateConfiguration() {
        TaskWorkerProperties.AccountLock lock = properties.getAccountLock();
        if (lock == null || !lock.isEnabled()) {
            return;
        }
        Duration ttl = requirePositive(lock.getTtl(), "xyzw.worker.account-lock.ttl");
        Duration renew = requirePositive(lock.getRenewInterval(), "xyzw.worker.account-lock.renew-interval");
        requirePositive(lock.getAcquireTimeout(), "xyzw.worker.account-lock.acquire-timeout");
        requirePositive(lock.getRetryInterval(), "xyzw.worker.account-lock.retry-interval");
        Duration commandTimeout = gameProperties.getCommandTimeout() == null
                ? Duration.ofSeconds(8) : gameProperties.getCommandTimeout();
        Duration minimum = commandTimeout.plus(renew.multipliedBy(2));
        if (ttl.compareTo(minimum) <= 0) {
            throw new IllegalStateException("xyzw.worker.account-lock.ttl 必须大于 "
                    + "xyzw.game.command-timeout + 2 × renew-interval（当前 TTL=" + ttl
                    + ", command-timeout=" + commandTimeout + ", renew-interval=" + renew + "）");
        }
    }

    /** 按 UUID 字符串升序依次获取全部目标账号锁；任一失败会释放已获取的部分。 */
    public AcquiredLocks acquire(UUID runId, String workerId, List<UUID> tokenIds,
                                 BooleanSupplier activeCheck) {
        TaskWorkerProperties.AccountLock lock = properties.getAccountLock();
        if (lock == null || !lock.isEnabled()) {
            return noop(runId);
        }
        validateConfiguration();
        List<UUID> targets = tokenIds == null ? List.of() : tokenIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .sorted(Comparator.comparing(UUID::toString))
                .toList();
        if (targets.isEmpty()) {
            return noop(runId);
        }

        long ttlMillis = lock.getTtl().toMillis();
        long retryMillis = Math.max(10L, lock.getRetryInterval().toMillis());
        long deadline = System.nanoTime() + lock.getAcquireTimeout().toNanos();
        String owner = workerId + ":" + runId + ":" + UUID.randomUUID();
        List<HeldLock> held = new ArrayList<>(targets.size());
        try {
            for (UUID tokenId : targets) {
                String key = KEY_PREFIX + tokenId;
                while (true) {
                    if (activeCheck != null && !activeCheck.getAsBoolean()) {
                        releaseQuietly(held, runId);
                        throw new RunCanceledException("等待同账号锁期间任务已取消");
                    }
                    Boolean acquired = redis.opsForValue().setIfAbsent(key, owner, lock.getTtl());
                    if (Boolean.TRUE.equals(acquired)) {
                        held.add(new HeldLock(key, owner));
                        break;
                    }
                    long remainingNanos = deadline - System.nanoTime();
                    if (remainingNanos <= 0) {
                        releaseQuietly(held, runId);
                        throw new AccountLockException("ACCOUNT_LOCK_TIMEOUT",
                                "等待同账号执行锁超时（" + lock.getAcquireTimeout() + "）");
                    }
                    long sleepMillis = Math.min(retryMillis,
                            Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remainingNanos)));
                    try {
                        Thread.sleep(sleepMillis);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        releaseQuietly(held, runId);
                        throw new RunCanceledException("等待同账号锁被中断");
                    }
                }
            }
        } catch (AccountLockException | RunCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            releaseQuietly(held, runId);
            throw new AccountLockException("ACCOUNT_LOCK_UNAVAILABLE", "同账号分布式锁不可用", e);
        }
        if (held.isEmpty()) {
            return noop(runId);
        }
        return new AcquiredLocks(runId, held, ttlMillis, lock.getRenewInterval());
    }

    private AcquiredLocks noop(UUID runId) {
        return new AcquiredLocks(runId);
    }

    private void releaseQuietly(List<HeldLock> held, UUID runId) {
        for (int i = held.size() - 1; i >= 0; i--) {
            HeldLock lock = held.get(i);
            try {
                redis.execute(releaseScript, List.of(lock.key()), lock.owner());
            } catch (RuntimeException e) {
                log.warn("释放同账号锁失败 runId={}，将依赖 TTL 自动过期", runId);
            }
        }
    }

    private static Duration requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalStateException(name + " 必须为正数");
        }
        return value;
    }

    private record HeldLock(String key, String owner) {
    }

    /** 已获取的锁句柄；实现 AutoCloseable，确保在 Run 的 finally 中释放。 */
    public final class AcquiredLocks implements AutoCloseable {
        private final UUID runId;
        private final List<HeldLock> held;
        private final long ttlMillis;
        private final AtomicBoolean owned = new AtomicBoolean(true);
        private final ScheduledExecutorService renewer;

        private AcquiredLocks(UUID runId, List<HeldLock> held, long ttlMillis, Duration renewInterval) {
            this.runId = runId;
            this.held = List.copyOf(held);
            this.ttlMillis = ttlMillis;
            this.renewer = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "account-lock-" + runId);
                thread.setDaemon(true);
                return thread;
            });
            long intervalMillis = Math.max(100L, renewInterval.toMillis());
            this.renewer.scheduleWithFixedDelay(this::renewAll,
                    intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
        }

        private AcquiredLocks(UUID runId) {
            this.runId = runId;
            this.held = List.of();
            this.ttlMillis = 0;
            this.owned.set(true);
            this.renewer = null;
        }

        public boolean isHeld() {
            return owned.get();
        }

        private void renewAll() {
            if (!owned.get()) {
                return;
            }
            try {
                for (HeldLock lock : held) {
                    Long renewed = redis.execute(renewScript, List.of(lock.key()),
                            lock.owner(), Long.toString(ttlMillis));
                    if (renewed == null || renewed != 1L) {
                        markLost();
                        return;
                    }
                }
            } catch (RuntimeException e) {
                markLost();
            }
        }

        private void markLost() {
            if (owned.compareAndSet(true, false)) {
                log.warn("同账号锁续期失败或租约丢失 runId={}，停止后续游戏命令", runId);
            }
        }

        @Override
        public void close() {
            owned.set(false);
            if (renewer != null) {
                renewer.shutdownNow();
            }
            releaseQuietly(held, runId);
        }
    }
}
