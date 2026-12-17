package com.xyzw.helper.security;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/** 微信扫码会话创建限流：每用户 1 小时最多 20 次，复用原子 rate_limit.lua 脚本。 */
@Service
public class WechatQrRateLimiter {

    public static final int MAX_SESSIONS_PER_HOUR = 20;
    private static final long WINDOW_MILLIS = 60L * 60L * 1000L;

    private final StringRedisTemplate redis;
    private final RedisScript<Long> script;

    public WechatQrRateLimiter(StringRedisTemplate redis,
                               @Qualifier("rateLimitScript") RedisScript<Long> script) {
        this.redis = redis;
        this.script = script;
    }

    public Decision acquire(UUID userId) {
        Long retry = redis.execute(script, List.of("rate:wechat-qr:user:" + userId),
                "ACQUIRE", Long.toString(WINDOW_MILLIS), Integer.toString(MAX_SESSIONS_PER_HOUR));
        if (retry == null) {
            throw new IllegalStateException("Redis rate limit script returned no result");
        }
        boolean allowed = retry == 0;
        return new Decision(allowed, allowed ? 0 : (retry + 999) / 1000);
    }

    public record Decision(boolean allowed, long retryAfterSeconds) {
    }
}
