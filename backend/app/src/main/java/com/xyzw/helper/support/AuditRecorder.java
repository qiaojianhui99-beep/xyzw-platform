package com.xyzw.helper.support;

import com.xyzw.helper.common.RequestIds;
import com.xyzw.helper.config.XyzwSecurityProperties;
import com.xyzw.helper.mapper.AuditLogMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.UUID;

/**
 * 手动审计组件（不引入 AOP）：调用方只传非敏感 detail；不得放入凭据明文、Access/Refresh Token 或密钥。
 * 审计写入与业务在同一事务内执行，写失败会使业务回滚（尤其 reveal 不返回明文）。
 */
@Component
public class AuditRecorder {

    private final AuditLogMapper auditLogMapper;
    private final XyzwSecurityProperties securityProperties;
    private final ObjectMapper objectMapper;

    public AuditRecorder(AuditLogMapper auditLogMapper, XyzwSecurityProperties securityProperties,
                         ObjectMapper objectMapper) {
        this.auditLogMapper = auditLogMapper;
        this.securityProperties = securityProperties;
        this.objectMapper = objectMapper;
    }

    public void record(UUID userId, String action, String targetType, String targetId, Map<String, ?> detail) {
        HttpServletRequest request = currentRequest();
        String ip = request == null ? null
                : SourceIp.of(request, securityProperties.trustForwardedFor());
        String requestId = MDC.get("requestId");
        if (requestId == null || requestId.isBlank()) {
            requestId = RequestIds.current();
        }
        String detailJson = null;
        if (detail != null && !detail.isEmpty()) {
            try {
                detailJson = objectMapper.writeValueAsString(detail);
            } catch (RuntimeException e) {
                throw new IllegalStateException("审计详情序列化失败", e);
            }
        }
        auditLogMapper.insertLog(userId, action, targetType, targetId, detailJson, requestId, ip);
    }

    private static HttpServletRequest currentRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest() : null;
    }
}
