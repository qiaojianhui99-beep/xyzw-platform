package com.xyzw.helper.task;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Phase 8 P8-3 后台维护任务的跨副本 leader 租约：
 * 使用 SET NX PX 获取，释放时用 owner compare 脚本避免误删他人锁。
 * 维护任务失败不抛出到调用方调度线程；锁不可用时跳过一次执行。
 */
@Component
public class RedisLeaderLock {

    private static final Logger log = LoggerFactory.getLogger(RedisLeaderLock.class);
    private static final String KEY_PREFIX = "xyzw:lock:leader:";

    private final StringRedisTemplate redis;
    private final RedisScript<Long> releaseScript;

    public RedisLeaderLock(StringRedisTemplate redis,
                           @Qualifier("accountLockReleaseScript") RedisScript<Long> releaseScript) {
        this.redis = redis;
        this.releaseScript = releaseScript;
    }

    /** 获取成功则执行 task 并释放；未获取到锁或 Redis 不可用时返回 null。 */
    public <T> T runWithLock(String name, Duration ttl, Supplier<T> task) {
        if (name == null || name.isBlank() || ttl == null || ttl.isZero() || ttl.isNegative() || task == null) {
            throw new IllegalArgumentException("leader 锁参数无效");
        }
        String key = KEY_PREFIX + name;
        String owner = UUID.randomUUID().toString();
        Boolean acquired;
        try {
            acquired = redis.opsForValue().setIfAbsent(key, owner, ttl);
        } catch (RuntimeException e) {
            log.warn("leader 锁不可用 name={}，跳过本次维护任务", name);
            return null;
        }
        if (!Boolean.TRUE.equals(acquired)) {
            return null;
        }
        try {
            return task.get();
        } finally {
            try {
                redis.execute(releaseScript, java.util.List.of(key), owner);
            } catch (RuntimeException e) {
                log.warn("leader 锁释放失败 name={}，将依赖 TTL 自动过期", name);
            }
        }
    }
}
