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
import com.xyzw.helper.task.StepExecutionException;
import com.xyzw.helper.task.StepPlanner;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

/** 任务模板 CRUD（T6）：所有读写带 userId；被未删除计划引用时拒绝删除（409），删除采用软删除保留历史。 */
@Service
public class TaskTemplateService {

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
        return list(userId, false);
    }

    /** includeDeleted 仅供历史执行记录显示已删除模板的名称与类型。 */
    public List<TaskTemplateView> list(UUID userId, boolean includeDeleted) {
        List<TaskTemplateEntity> entities = includeDeleted
                ? templateMapper.findByUserIdIncludingDeleted(userId)
                : templateMapper.findByUserId(userId);
        return entities.stream().map(this::toView).toList();
    }

    @Transactional
    public TaskTemplateView create(UUID userId, TaskTemplateRequest request) {
        UUID id = UUID.randomUUID();
        String config = serializeConfig(request.kind(), request.config());
        templateMapper.insertTemplate(id, userId, request.name(), request.kind(), config);
        TaskTemplateEntity created = templateMapper.findOwnedById(id, userId);
        ThrowUtils.throwIf(created == null, ErrorCode.TASK_TEMPLATE_NOT_FOUND);
        return toView(created);
    }

    @Transactional
    public TaskTemplateView update(UUID userId, UUID templateId, TaskTemplateRequest request) {
        TaskTemplateEntity existing = templateMapper.findOwnedById(templateId, userId);
        ThrowUtils.throwIf(existing == null, ErrorCode.TASK_TEMPLATE_NOT_FOUND);
        String config = serializeConfig(request.kind(), request.config());
        ThrowUtils.throwIf(templateMapper.updateTemplate(templateId, userId,
                request.name(), request.kind(), config) == 0, ErrorCode.TASK_TEMPLATE_NOT_FOUND);
        TaskTemplateEntity updated = templateMapper.findOwnedById(templateId, userId);
        ThrowUtils.throwIf(updated == null, ErrorCode.TASK_TEMPLATE_NOT_FOUND);
        return toView(updated);
    }

    @Transactional
    public void delete(UUID userId, UUID templateId) {
        // 与计划创建/改绑的 FOR SHARE 串行化，避免并发写入引用已删除模板的计划。
        ThrowUtils.throwIf(templateMapper.lockOwnedActiveById(templateId, userId) == null,
                ErrorCode.TASK_TEMPLATE_NOT_FOUND);
        ThrowUtils.throwIf(scheduledTaskMapper.countByTemplateId(templateId) > 0,
                ErrorCode.TASK_TEMPLATE_IN_USE);
        ThrowUtils.throwIf(templateMapper.softDeleteOwned(templateId, userId) == 0,
                ErrorCode.TASK_TEMPLATE_NOT_FOUND);
    }

    private String serializeConfig(String kind, JsonNode config) {
        JsonNode actual = config == null || config.isNull() ? objectMapper.createObjectNode() : config;
        String json;
        try {
            json = objectMapper.writeValueAsString(actual);
        } catch (RuntimeException e) {
            throw new IllegalStateException("任务配置序列化失败", e);
        }
        JsonPayloads.requireWithinLimit(json, JsonPayloads.MAX_JSON_BYTES);
        String normalized = kind.trim().toLowerCase(java.util.Locale.ROOT);
        ThrowUtils.throwIf(StepPlanner.retiredAction(normalized), ErrorCode.VALIDATION_FAILED, "任务功能已下线");
        ThrowUtils.throwIf(StepPlanner.manualOnly(normalized), ErrorCode.VALIDATION_FAILED, "此功能仅支持手动执行");
        if (actual.path("steps").isArray()) {
            for (var item : actual.path("steps")) {
                String action = item.path("action").asString(item.path("name").asString(""));
                ThrowUtils.throwIf(StepPlanner.retiredAction(action), ErrorCode.VALIDATION_FAILED, "步骤包含已下线功能");
                ThrowUtils.throwIf(StepPlanner.manualOnly(action.trim().toLowerCase(java.util.Locale.ROOT)),
                        ErrorCode.VALIDATION_FAILED, "请移除仅支持手动执行的功能");
            }
        }
        if ("batch_daily".equals(normalized)) {
            try {
                for (var step : StepPlanner.plan(kind, json, objectMapper)) {
                    ThrowUtils.throwIf(!"game_action".equals(step.type()) || step.action() == null,
                            ErrorCode.VALIDATION_FAILED, "批量模板仅支持已注册的功能");
                    StepPlanner.validateAction(step.action(), step.params(), false);
                }
            } catch (StepExecutionException | IllegalArgumentException e) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, e.getMessage());
            }
        }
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
