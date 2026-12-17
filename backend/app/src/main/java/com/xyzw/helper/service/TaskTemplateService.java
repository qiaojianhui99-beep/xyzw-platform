package com.xyzw.helper.service;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.exception.ThrowUtils;
import com.xyzw.helper.mapper.ScheduledTaskMapper;
import com.xyzw.helper.mapper.TaskTemplateMapper;
import com.xyzw.helper.model.dto.TaskTemplateRequest;
import com.xyzw.helper.model.dto.TaskTemplateView;
import com.xyzw.helper.model.entity.TaskTemplateEntity;
import com.xyzw.helper.support.JsonPayloads;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

import static com.xyzw.helper.support.ConstraintViolations.isConstraint;

/** 任务模板 CRUD（T6）：所有读写带 userId；被计划任务引用时删除按 RESTRICT 拒绝（409）。 */
@Service
public class TaskTemplateService {

    private static final String FK_TEMPLATE_IN_USE = "fk_scheduled_tasks_template_owner";

    private final TaskTemplateMapper templateMapper;
    private final ScheduledTaskMapper scheduledTaskMapper;
    private final ObjectMapper objectMapper;

    public TaskTemplateService(TaskTemplateMapper templateMapper, ScheduledTaskMapper scheduledTaskMapper,
                               ObjectMapper objectMapper) {
        this.templateMapper = templateMapper;
        this.scheduledTaskMapper = scheduledTaskMapper;
        this.objectMapper = objectMapper;
    }

    public List<TaskTemplateView> list(UUID userId) {
        return templateMapper.findByUserId(userId).stream().map(this::toView).toList();
    }

    @Transactional
    public TaskTemplateView create(UUID userId, TaskTemplateRequest request) {
        UUID id = UUID.randomUUID();
        String config = serializeConfig(request.config());
        templateMapper.insertTemplate(id, userId, request.name(), request.kind(), config);
        TaskTemplateEntity created = templateMapper.findOwnedById(id, userId);
        ThrowUtils.throwIf(created == null, ErrorCode.TASK_TEMPLATE_NOT_FOUND);
        return toView(created);
    }

    @Transactional
    public TaskTemplateView update(UUID userId, UUID templateId, TaskTemplateRequest request) {
        TaskTemplateEntity existing = templateMapper.findOwnedById(templateId, userId);
        ThrowUtils.throwIf(existing == null, ErrorCode.TASK_TEMPLATE_NOT_FOUND);
        String config = serializeConfig(request.config());
        ThrowUtils.throwIf(templateMapper.updateTemplate(templateId, userId,
                request.name(), request.kind(), config) == 0, ErrorCode.TASK_TEMPLATE_NOT_FOUND);
        TaskTemplateEntity updated = templateMapper.findOwnedById(templateId, userId);
        ThrowUtils.throwIf(updated == null, ErrorCode.TASK_TEMPLATE_NOT_FOUND);
        return toView(updated);
    }

    @Transactional
    public void delete(UUID userId, UUID templateId) {
        ThrowUtils.throwIf(templateMapper.findOwnedById(templateId, userId) == null,
                ErrorCode.TASK_TEMPLATE_NOT_FOUND);
        ThrowUtils.throwIf(scheduledTaskMapper.countByTemplateId(templateId) > 0,
                ErrorCode.TASK_TEMPLATE_IN_USE);
        try {
            templateMapper.deleteOwned(templateId, userId);
        } catch (DataIntegrityViolationException e) {
            if (isConstraint(e, FK_TEMPLATE_IN_USE)) {
                throw new BusinessException(ErrorCode.TASK_TEMPLATE_IN_USE);
            }
            throw e;
        }
    }

    private String serializeConfig(JsonNode config) {
        JsonNode actual = config == null || config.isNull() ? objectMapper.createObjectNode() : config;
        String json;
        try {
            json = objectMapper.writeValueAsString(actual);
        } catch (RuntimeException e) {
            throw new IllegalStateException("任务配置序列化失败", e);
        }
        JsonPayloads.requireWithinLimit(json, JsonPayloads.MAX_JSON_BYTES);
        return json;
    }

    private JsonNode parseConfig(String config) {
        try {
            return config == null ? objectMapper.createObjectNode() : objectMapper.readTree(config);
        } catch (RuntimeException e) {
            throw new IllegalStateException("任务配置解析失败", e);
        }
    }

    private TaskTemplateView toView(TaskTemplateEntity entity) {
        return new TaskTemplateView(entity.getId(), entity.getName(), entity.getKind(),
                parseConfig(entity.getConfig()), entity.getCreatedAt(), entity.getUpdatedAt());
    }
}
