package com.xyzw.helper.service;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.mapper.AuditLogMapper;
import com.xyzw.helper.model.dto.AuditLogPage;
import com.xyzw.helper.model.dto.AuditLogView;
import com.xyzw.helper.model.entity.AuditLogEntity;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** 审计查询（T4 管理端）：只读、按时间倒序分页，支持 user/action/时间范围过滤。 */
@Service
public class AuditLogService {

    private final AuditLogMapper auditLogMapper;
    private final ObjectMapper objectMapper;

    public AuditLogService(AuditLogMapper auditLogMapper, ObjectMapper objectMapper) {
        this.auditLogMapper = auditLogMapper;
        this.objectMapper = objectMapper;
    }

    public AuditLogPage search(int page, int size, UUID userId, String action,
                               OffsetDateTime from, OffsetDateTime to) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "时间范围不合法");
        }
        String actionFilter = action == null || action.isBlank() ? null : action.trim();
        long offset = (long) (page - 1) * size;
        long total = auditLogMapper.countSearch(userId, actionFilter, from, to);
        List<AuditLogView> records = auditLogMapper
                .search(userId, actionFilter, from, to, size, offset)
                .stream().map(this::toView).toList();
        return new AuditLogPage(records, total, page, size);
    }

    private AuditLogView toView(AuditLogEntity entity) {
        return new AuditLogView(entity.getId(),
                entity.getUserId() == null ? null : entity.getUserId().toString(),
                entity.getAction(), entity.getTargetType(), entity.getTargetId(),
                parseDetail(entity.getDetail()), entity.getRequestId(), entity.getIp(),
                entity.getCreatedAt());
    }

    private JsonNode parseDetail(String detail) {
        if (detail == null || detail.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(detail);
        } catch (RuntimeException e) {
            throw new IllegalStateException("审计详情解析失败", e);
        }
    }
}
