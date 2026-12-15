package com.xyzw.helper.security;

import com.xyzw.helper.config.AuthRateLimitProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 固定时间窗口；登录失败计数从首次失败开始，后续失败不延长窗口。 */
@Service
public class RedisAuthRateLimiter {
    private final StringRedisTemplate redis;
    private final AuthRateLimitProperties properties;
    private final RedisScript<Long> script;

    public RedisAuthRateLimiter(StringRedisTemplate redis, AuthRateLimitProperties properties,
                               @Qualifier("rateLimitScript") RedisScript<Long> script) {
        this.redis = redis;
        this.properties = properties;
        this.script = script;
    }

    public Decision checkLogin(String username, String ip) {
        return execute("CHECK", loginKeys(username, ip), properties.loginWindow().toMillis(),
                properties.loginUserMax(), properties.loginIpMax());
    }

    /** 错误密码/用户不存在时，两个维度的失败计数同时递增。 */
    public void recordLoginFailure(String username, String ip) {
        execute("INCREMENT", loginKeys(username, ip), properties.loginWindow().toMillis(),
                properties.loginUserMax(), properties.loginIpMax());
    }

    public void clearLoginFailures(String username, String ip) {
        execute("RESET", loginKeys(username, ip), properties.loginWindow().toMillis(),
                properties.loginUserMax(), properties.loginIpMax());
    }

    /** 原子检查并占用一次注册配额，超限请求不再递增或延长窗口。 */
    public Decision acquireRegistration(String ip) {
        Assert.hasText(ip, "Source IP is required");
        return execute("ACQUIRE", List.of("rate:register:ip:" + ip),
                properties.registerWindow().toMillis(), properties.registerIpMax());
    }

    private List<String> loginKeys(String username, String ip) {
        Assert.hasText(username, "Username is required");
        Assert.hasText(ip, "Source IP is required");
        return List.of("rate:login:user:" + username.toLowerCase(Locale.ROOT), "rate:login:ip:" + ip);
    }

    private Decision execute(String mode, List<String> keys, long windowMillis, int... limits) {
        List<String> args = new ArrayList<>();
        args.add(mode);
        args.add(Long.toString(windowMillis));
        for (int limit : limits) {
            args.add(Integer.toString(limit));
        }
        Long retry = redis.execute(script, keys, args.toArray());
        if (retry == null) {
            throw new IllegalStateException("Redis rate limit script returned no result");
        }
        return new Decision(retry == 0, retry == 0 ? 0 : (retry + 999) / 1000);
    }

    public record Decision(boolean allowed, long retryAfterSeconds) {}
}
