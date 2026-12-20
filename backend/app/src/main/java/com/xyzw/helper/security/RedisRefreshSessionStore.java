package com.xyzw.helper.security;

import com.xyzw.helper.config.RefreshSessionProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;
import org.springframework.util.Assert;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/** Refresh 凭证只保存哈希；所有修改与用户会话索引在同一 Lua 执行中完成。 */
@Repository
public class RedisRefreshSessionStore {
    private static final Pattern SID = Pattern.compile("[A-Za-z0-9_-]{43}");
    private final StringRedisTemplate redis;
    private final RefreshSessionProperties properties;
    private final RedisScript<Long> createScript;
    private final RedisScript<Long> rotateScript;
    private final RedisScript<Long> revokeScript;
    private final RedisScript<Long> revokeAllScript;

    public RedisRefreshSessionStore(StringRedisTemplate redis, RefreshSessionProperties properties,
            @Qualifier("refreshCreateScript") RedisScript<Long> createScript,
            @Qualifier("refreshRotateScript") RedisScript<Long> rotateScript,
            @Qualifier("refreshRevokeScript") RedisScript<Long> revokeScript,
            @Qualifier("refreshRevokeAllScript") RedisScript<Long> revokeAllScript) {
        this.redis = redis;
        this.properties = properties;
        this.createScript = createScript;
        this.rotateScript = rotateScript;
        this.revokeScript = revokeScript;
        this.revokeAllScript = revokeAllScript;
    }

    /** 返回滑动有效期毫秒；sid 冲突不会覆盖既有会话。 */
    public long create(UUID userId, long authVersion, RefreshToken token) {
        Assert.notNull(userId, "userId is required");
        Assert.isTrue(authVersion >= 0, "authVersion must not be negative");
        long ttl = execute(createScript, keys(token.sid(), userId), token.sid(), userId.toString(),
                token.secretHash(), Long.toString(authVersion),
                Long.toString(properties.slidingTtl().toMillis()), Long.toString(properties.absoluteTtl().toMillis()));
        if (ttl <= 0) {
            throw new IllegalStateException("Refresh session identifier already exists");
        }
        return ttl;
    }

    /** 只供服务端读取后查询数据库；返回对象不包含 tokenHash 或 secret。 */
    public Optional<Session> find(String sid) {
        validateSid(sid);
        Map<Object, Object> fields = redis.opsForHash().entries(hashKey(sid));
        if (fields.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Session(UUID.fromString((String) fields.get("userId")),
                Long.parseLong((String) fields.get("av")), (String) fields.get("status"),
                Instant.ofEpochMilli(Long.parseLong((String) fields.get("createdAt"))),
                Instant.ofEpochMilli(Long.parseLong((String) fields.get("absoluteExpiresAt"))),
                Long.parseLong((String) fields.get("generation"))));
    }

    /** currentAuthVersion 与 active 必须来自本次数据库读取，不能信任客户端 claims。 */
    public Rotation rotate(UUID userId, long currentAuthVersion, boolean active,
                           RefreshToken previous, RefreshToken next) {
        Assert.isTrue(previous.sid().equals(next.sid()), "Rotation must preserve sid");
        Assert.isTrue(!previous.secretHash().equals(next.secretHash()), "Rotation must replace secret");
        long result = execute(rotateScript, keys(previous.sid(), userId), previous.sid(), userId.toString(),
                previous.secretHash(), next.secretHash(), Long.toString(currentAuthVersion),
                active ? "1" : "0", Long.toString(properties.slidingTtl().toMillis()));
        if (result > 0) {
            return new Rotation(RotationStatus.OK, result);
        }
        RotationStatus status = switch ((int) result) {
            case -2 -> RotationStatus.REVOKED;
            case -3 -> RotationStatus.REPLAY;
            default -> RotationStatus.INVALID;
        };
        return new Rotation(status, 0);
    }

    /** Cookie 退出：必须持有当前 secret；错误 secret 不得删除会话。 */
    public boolean revokeWithToken(UUID userId, RefreshToken token) {
        return execute(revokeScript, keys(token.sid(), userId), token.sid(), userId.toString(),
                token.secretHash(), "COOKIE") == 1;
    }

    /** 仅供已验签且未过期的 Access Token 退出路径使用，userId 和 sid 来自认证上下文。 */
    public boolean revokeAuthenticated(UUID userId, String sid) {
        validateSid(sid);
        return execute(revokeScript, keys(sid, userId), sid, userId.toString(), "", "AUTHENTICATED") == 1;
    }

    /** 清除用户全部会话并清理过期索引；外层应先提交数据库 auth_version 递增。 */
    public long revokeAll(UUID userId) {
        return execute(revokeAllScript, List.of(indexKey(userId)), userId.toString());
    }

    private long execute(RedisScript<Long> script, List<String> keys, String... args) {
        Long result = redis.execute(script, keys, (Object[]) args);
        if (result == null) {
            throw new IllegalStateException("Redis authentication script returned no result");
        }
        return result;
    }

    private List<String> keys(String sid, UUID userId) {
        return List.of(hashKey(sid), indexKey(userId));
    }

    private String hashKey(String sid) {
        return "auth:rt:" + sid;
    }

    private String indexKey(UUID userId) {
        return "auth:user:sessions:" + userId;
    }

    private void validateSid(String sid) {
        Assert.isTrue(sid != null && SID.matcher(sid).matches(), "Invalid session identifier");
    }

    public enum RotationStatus { OK, INVALID, REVOKED, REPLAY }

    public record Rotation(RotationStatus status, long ttlMillis) {}

    public record Session(UUID userId, long authVersion, String status, Instant createdAt,
                          Instant absoluteExpiresAt, long generation) {}
}
