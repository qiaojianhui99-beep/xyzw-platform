package com.xyzw.helper.security;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/** reveal 明文出口限流：每用户固定 1 小时窗口 10 次，复用原子 Lua 脚本。 */
@Service
public class TokenRevealRateLimiter {

    public static final int MAX_REVEALS_PER_HOUR = 10;
    private static final long WINDOW_MILLIS = 60L * 60L * 1000L;

    private final StringRedisTemplate redis;
    private final RedisScript<Long> script;

    public TokenRevealRateLimiter(StringRedisTemplate redis,
                                  @Qualifier("rateLimitScript") RedisScript<Long> script) {
        this.redis = redis;
        this.script = script;
    }

    /** 原子检查并占用一次配额；超限不递增、不延长窗口。 */
    public Decision acquire(UUID userId) {
        Long retry = redis.execute(script, List.of("rate:token-reveal:user:" + userId),
                "ACQUIRE", Long.toString(WINDOW_MILLIS), Integer.toString(MAX_REVEALS_PER_HOUR));
        if (retry == null) {
            throw new IllegalStateException("Redis rate limit script returned no result");
        }
        boolean allowed = retry == 0;
        return new Decision(allowed, allowed ? 0 : (retry + 999) / 1000);
    }

    public record Decision(boolean allowed, long retryAfterSeconds) {}
}
