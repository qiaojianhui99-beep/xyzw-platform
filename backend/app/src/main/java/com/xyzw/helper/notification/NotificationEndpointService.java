package com.xyzw.helper.notification;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.exception.ThrowUtils;
import com.xyzw.helper.mapper.NotificationEndpointMapper;
import com.xyzw.helper.model.dto.NotificationEndpointCreateRequest;
import com.xyzw.helper.model.dto.NotificationEndpointUpdateRequest;
import com.xyzw.helper.model.dto.NotificationEndpointView;
import com.xyzw.helper.model.entity.NotificationEndpointEntity;
import com.xyzw.helper.support.AuditRecorder;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 用户级通知端点 CRUD：URL 加密存储；响应/审计只输出主机与不可逆尾号。 */
@Service
public class NotificationEndpointService {

    private final NotificationEndpointMapper endpointMapper;
    private final NotificationEndpointCipher cipher;
    private final WebhookUrlValidator urlValidator;
    private final NotificationProperties properties;
    private final AuditRecorder auditRecorder;

    public NotificationEndpointService(NotificationEndpointMapper endpointMapper,
                                       NotificationEndpointCipher cipher,
                                       WebhookUrlValidator urlValidator,
                                       NotificationProperties properties,
                                       AuditRecorder auditRecorder) {
        this.endpointMapper = endpointMapper;
        this.cipher = cipher;
        this.urlValidator = urlValidator;
        this.properties = properties;
        this.auditRecorder = auditRecorder;
    }

    public List<NotificationEndpointView> list(UUID userId) {
        return endpointMapper.findByUser(userId).stream().map(this::toView).toList();
    }

    public NotificationEndpointView create(UUID userId, NotificationEndpointCreateRequest request) {
        ThrowUtils.throwIf(request == null, ErrorCode.VALIDATION_FAILED, "请求不能为空");
        if (endpointMapper.countByUser(userId) >= properties.getMaxEndpointsPerUser()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "通知端点数量已达上限");
        }
        NotificationEndpointKind kind = NotificationEndpointKind.parse(request.kind());
        String name = request.name().trim();
        URI uri = urlValidator.validate(request.url());
        boolean enabled = request.enabled() == null || request.enabled();
        UUID id = UUID.randomUUID();
        byte[] ciphertext = cipher.encrypt(userId, id, request.url().trim());
        endpointMapper.insertEndpoint(id, userId, kind.name(), name, ciphertext, enabled);

        Map<String, Object> auditDetail = new LinkedHashMap<>();
        auditDetail.put("kind", kind.name());
        auditDetail.put("host", uri.getHost());
        auditRecorder.record(userId, "NOTIFICATION_ENDPOINT_CREATE", "notification_endpoint",
                id.toString(), auditDetail);
        return toView(endpointMapper.findOwnedById(id, userId));
    }

    public NotificationEndpointView update(UUID userId, UUID id, NotificationEndpointUpdateRequest request) {
        ThrowUtils.throwIf(request == null, ErrorCode.VALIDATION_FAILED, "请求不能为空");
        NotificationEndpointEntity existing = endpointMapper.findOwnedById(id, userId);
        ThrowUtils.throwIf(existing == null, ErrorCode.NOT_FOUND, "通知端点不存在");

        String name = request.name() == null || request.name().isBlank()
                ? existing.getName() : request.name().trim();
        boolean enabled = request.enabled() == null ? Boolean.TRUE.equals(existing.getEnabled())
                : request.enabled();
        URI uri = null;
        if (request.url() != null && !request.url().isBlank()) {
            uri = urlValidator.validate(request.url());
            byte[] ciphertext = cipher.encrypt(userId, id, request.url().trim());
            endpointMapper.updateWithUrl(id, userId, name, enabled, ciphertext);
        } else {
            endpointMapper.updateMeta(id, userId, name, enabled);
            uri = tryParseUrl(existing);
        }

        Map<String, Object> auditDetail = new LinkedHashMap<>();
        auditDetail.put("kind", existing.getKind());
        if (uri != null && uri.getHost() != null) {
            auditDetail.put("host", uri.getHost());
        }
        auditRecorder.record(userId, "NOTIFICATION_ENDPOINT_UPDATE", "notification_endpoint",
                id.toString(), auditDetail);
        return toView(endpointMapper.findOwnedById(id, userId));
    }

    public void delete(UUID userId, UUID id) {
        NotificationEndpointEntity existing = endpointMapper.findOwnedById(id, userId);
        ThrowUtils.throwIf(existing == null, ErrorCode.NOT_FOUND, "通知端点不存在");
        endpointMapper.deleteOwned(id, userId);
        Map<String, Object> auditDetail = new LinkedHashMap<>();
        auditDetail.put("kind", existing.getKind());
        auditRecorder.record(userId, "NOTIFICATION_ENDPOINT_DELETE", "notification_endpoint",
                id.toString(), auditDetail);
    }

    private NotificationEndpointView toView(NotificationEndpointEntity entity) {
        String url = null;
        URI uri = null;
        try {
            url = cipher.decrypt(entity.getUserId(), entity.getId(), entity.getEndpointCiphertext());
            uri = URI.create(url);
        } catch (RuntimeException ignored) {
            // 解密失败时不回显任何 URL 信息，仅返回 unknown 主机
        }
        String host = uri == null || uri.getHost() == null ? "unknown" : uri.getHost();
        String hint = url == null ? "…" : "…" + sha256Tail(url);
        return new NotificationEndpointView(entity.getId(), entity.getName(), entity.getKind(),
                Boolean.TRUE.equals(entity.getEnabled()), host, hint,
                entity.getCreatedAt(), entity.getUpdatedAt());
    }

    private URI tryParseUrl(NotificationEndpointEntity entity) {
        try {
            return URI.create(cipher.decrypt(entity.getUserId(), entity.getId(),
                    entity.getEndpointCiphertext()));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String sha256Tail(String url) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(url.getBytes(StandardCharsets.UTF_8));
            String hex = HexFormat.of().formatHex(digest);
            return hex.substring(hex.length() - 4);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
