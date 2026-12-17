package com.xyzw.helper.service;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.ThrowUtils;
import com.xyzw.helper.mapper.UserStorageMapper;
import com.xyzw.helper.model.dto.UserStorageMetaView;
import com.xyzw.helper.model.dto.UserStorageView;
import com.xyzw.helper.model.entity.UserStorageEntity;
import com.xyzw.helper.support.JsonPayloads;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 版本化 user_storage 云同步（T8）。
 * If-Match: 0 表示创建；>0 表示基于该版本更新并自增到 version+1。版本不匹配返回 PutResult(conflict)，
 * 由 Controller 以 409 + 服务端最新版（data）响应。
 * 敏感键黑名单：token / password / secret / credential（大小写不敏感的任意子串）命中即 422；
 * 进程级本机键（与原版 NEVER_SYNC 对齐）同样拒收，防止跨设备状态串味。
 */
@Service
public class UserStorageService {

    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z0-9_.:-]{1,128}");
    private static final List<String> SENSITIVE_SUBSTRINGS =
            List.of("token", "password", "secret", "credential");
    private static final Set<String> LOCAL_ONLY_EXACT = Set.of(
            "activeConnections", "xyzw_chat_msg_list", "test", "__storageLastWriteAt");
    private static final List<String> LOCAL_ONLY_PREFIXES = List.of(
            "bin_data_", "ws_connection_", "daily-settings:", "multi-game:");

    private final UserStorageMapper storageMapper;
    private final ObjectMapper objectMapper;

    public UserStorageService(UserStorageMapper storageMapper, ObjectMapper objectMapper) {
        this.storageMapper = storageMapper;
        this.objectMapper = objectMapper;
    }

    public List<UserStorageMetaView> list(UUID userId) {
        return storageMapper.listMeta(userId).stream()
                .filter(entity -> !isSensitiveKey(entity.getKey()))
                .map(entity -> new UserStorageMetaView(entity.getKey(), entity.getVersion(),
                        entity.getUpdatedAt()))
                .toList();
    }

    public UserStorageView get(UUID userId, String key) {
        requireValidKey(key);
        UserStorageEntity entity = storageMapper.findOwned(userId, key);
        ThrowUtils.throwIf(entity == null, ErrorCode.STORAGE_NOT_FOUND);
        return toView(entity);
    }

    @Transactional
    public PutResult put(UUID userId, String key, long expectedVersion, JsonNode value) {
        requireValidKey(key);
        ThrowUtils.throwIf(expectedVersion < 0, ErrorCode.VALIDATION_FAILED, "If-Match 须为非负整数");
        String valueJson = serializeValue(value);

        if (expectedVersion == 0) {
            int inserted = storageMapper.insertNew(userId, key, valueJson);
            if (inserted == 1) {
                return new PutResult(toView(storageMapper.findOwned(userId, key)), false);
            }
            return new PutResult(findLatest(userId, key), true);
        }

        int updated = storageMapper.updateConditional(userId, key, expectedVersion, valueJson);
        if (updated == 1) {
            return new PutResult(toView(storageMapper.findOwned(userId, key)), false);
        }
        return new PutResult(findLatest(userId, key), true);
    }

    /**
     * 删除归属当前用户的指定键：expectedVersion 为 null 时无条件删除（不存在 404）；
     * 非空时执行乐观锁删除，版本不匹配返回 conflict=true 并携带服务端最新版。
     */
    @Transactional
    public PutResult delete(UUID userId, String key, Long expectedVersion) {
        requireValidKey(key);
        if (expectedVersion == null) {
            ThrowUtils.throwIf(storageMapper.deleteOwned(userId, key) == 0, ErrorCode.STORAGE_NOT_FOUND);
            return new PutResult(null, false);
        }
        ThrowUtils.throwIf(expectedVersion <= 0, ErrorCode.VALIDATION_FAILED, "删除时 If-Match 须为正整数");
        int deleted = storageMapper.deleteConditional(userId, key, expectedVersion);
        if (deleted == 1) {
            return new PutResult(null, false);
        }
        UserStorageView latest = findLatest(userId, key);
        ThrowUtils.throwIf(latest == null, ErrorCode.STORAGE_NOT_FOUND);
        return new PutResult(latest, true);
    }

    private UserStorageView findLatest(UUID userId, String key) {
        UserStorageEntity latest = storageMapper.findOwned(userId, key);
        return latest == null ? null : toView(latest);
    }

    private void requireValidKey(String key) {
        ThrowUtils.throwIf(key == null || !KEY_PATTERN.matcher(key).matches(),
                ErrorCode.VALIDATION_FAILED, "存储键格式不合法");
        ThrowUtils.throwIf(isSensitiveKey(key), ErrorCode.STORAGE_SENSITIVE_KEY);
        ThrowUtils.throwIf(isLocalOnlyKey(key), ErrorCode.VALIDATION_FAILED, "本机进程状态键禁止云同步");
    }

    private static boolean isSensitiveKey(String key) {
        if (key == null) {
            return false;
        }
        String lower = key.toLowerCase(Locale.ROOT);
        return SENSITIVE_SUBSTRINGS.stream().anyMatch(lower::contains);
    }

    private static boolean isLocalOnlyKey(String key) {
        if (key == null) {
            return false;
        }
        if (LOCAL_ONLY_EXACT.contains(key)) {
            return true;
        }
        return LOCAL_ONLY_PREFIXES.stream().anyMatch(key::startsWith);
    }

    private String serializeValue(JsonNode value) {
        ThrowUtils.throwIf(value == null || value.isNull(), ErrorCode.VALIDATION_FAILED, "value 不能为空");
        String json;
        try {
            json = objectMapper.writeValueAsString(value);
        } catch (RuntimeException e) {
            throw new IllegalStateException("存储值序列化失败", e);
        }
        JsonPayloads.requireWithinLimit(json, JsonPayloads.MAX_JSON_BYTES);
        return json;
    }

    private UserStorageView toView(UserStorageEntity entity) {
        JsonNode value;
        try {
            value = entity.getValue() == null ? null : objectMapper.readTree(entity.getValue());
        } catch (RuntimeException e) {
            throw new IllegalStateException("存储值解析失败", e);
        }
        return new UserStorageView(entity.getKey(), value, entity.getVersion(), entity.getUpdatedAt());
    }

    /** view 成功时为落库后的记录；conflict 时为服务端最新版（键不存在时可为 null）。 */
    public record PutResult(UserStorageView view, boolean conflict) {
    }
}
