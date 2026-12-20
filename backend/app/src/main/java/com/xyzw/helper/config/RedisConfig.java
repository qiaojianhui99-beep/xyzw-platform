package com.xyzw.helper.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/** 认证数据只使用字符串序列化；Lua 脚本通过 Spring Data 的脚本缓存执行。 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({RefreshSessionProperties.class, AuthRateLimitProperties.class})
public class RedisConfig {
    @Bean
    public StringRedisTemplate stringRedisTemplate(RedisConnectionFactory connectionFactory) {
        return new StringRedisTemplate(connectionFactory);
    }

    @Bean
    public DefaultRedisScript<Long> refreshCreateScript() {
        return script("refresh_create");
    }

    @Bean
    public DefaultRedisScript<Long> refreshRotateScript() {
        return script("refresh_rotate");
    }

    @Bean
    public DefaultRedisScript<Long> refreshRevokeScript() {
        return script("refresh_revoke");
    }

    @Bean
    public DefaultRedisScript<Long> refreshRevokeAllScript() {
        return script("refresh_revoke_all");
    }

    @Bean
    public DefaultRedisScript<Long> rateLimitScript() {
        return script("rate_limit");
    }

    @Bean
    public DefaultRedisScript<Long> accountLockRenewScript() {
        return script("account_lock_renew");
    }

    @Bean
    public DefaultRedisScript<Long> accountLockReleaseScript() {
        return script("account_lock_release");
    }

    private DefaultRedisScript<Long> script(String name) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("redis/" + name + ".lua"));
        script.setResultType(Long.class);
        return script;
    }
}
