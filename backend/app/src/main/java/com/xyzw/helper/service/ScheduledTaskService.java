package com.xyzw.helper.service;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.exception.ThrowUtils;
import com.xyzw.helper.mapper.GameTokenMapper;
import com.xyzw.helper.mapper.ScheduledTaskMapper;
import com.xyzw.helper.mapper.ScheduledTaskTargetMapper;
import com.xyzw.helper.mapper.TaskTemplateMapper;
import com.xyzw.helper.model.dto.ScheduledTaskRequest;
import com.xyzw.helper.model.dto.ScheduledTaskView;
import com.xyzw.helper.model.entity.GameTokenEntity;
import com.xyzw.helper.model.entity.ScheduledTaskEntity;
import com.xyzw.helper.model.entity.ScheduledTaskTargetEntity;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 计划任务 CRUD 与启停（T6）。
 * 模板与目标 token 必须属于当前用户：目标 token 不存在 → TOKEN_NOT_FOUND，
 * 属于他人 → FORBIDDEN_OWNER(403)，非 ACTIVE → TOKEN_NOT_FOUND；模板不匹配本人 → TASK_TEMPLATE_NOT_FOUND。
 */
@Service
public class ScheduledTaskService {

    private static final String STATUS_ENABLED = "ENABLED";
    private static final String STATUS_PAUSED = "PAUSED";

    private final ScheduledTaskMapper taskMapper;
    private final ScheduledTaskTargetMapper targetMapper;
    private final TaskTemplateMapper templateMapper;
    private final GameTokenMapper tokenMapper;

    public ScheduledTaskService(ScheduledTaskMapper taskMapper, ScheduledTaskTargetMapper targetMapper,
                                TaskTemplateMapper templateMapper, GameTokenMapper tokenMapper) {
        this.taskMapper = taskMapper;
        this.targetMapper = targetMapper;
        this.templateMapper = templateMapper;
        this.tokenMapper = tokenMapper;
    }

    public List<ScheduledTaskView> list(UUID userId) {
        List<ScheduledTaskEntity> tasks = taskMapper.findByUserId(userId);
        Map<UUID, List<UUID>> targetsByTask = targetMapper.findByUser(userId).stream()
                .collect(Collectors.groupingBy(ScheduledTaskTargetEntity::getTaskId,
                        LinkedHashMap::new,
                        Collectors.mapping(ScheduledTaskTargetEntity::getTokenId, Collectors.toList())));
        return tasks.stream().map(t -> toView(t,
                targetsByTask.getOrDefault(t.getId(), List.of()))).toList();
    }

    @Transactional
    public ScheduledTaskView create(UUID userId, ScheduledTaskRequest request) {
        String cron = validateCron(request.cron());
        requireOwnedTemplate(userId, request.templateId());
        List<UUID> targets = validateTargets(userId, request.targetTokenIds());
        UUID id = UUID.randomUUID();
        taskMapper.insertTask(id, userId, request.templateId(), cron);
        for (UUID tokenId : targets) {
            targetMapper.insertTarget(id, tokenId, userId);
        }
        ScheduledTaskEntity created = taskMapper.findOwnedById(id, userId);
        ThrowUtils.throwIf(created == null, ErrorCode.SCHEDULED_TASK_NOT_FOUND);
        return toView(created, targets.stream().sorted().toList());
    }

    @Transactional
    public ScheduledTaskView update(UUID userId, UUID taskId, ScheduledTaskRequest request) {
        ScheduledTaskEntity existing = requireOwnedTask(userId, taskId);
        String cron = validateCron(request.cron());
        requireOwnedTemplate(userId, request.templateId());
        List<UUID> targets = validateTargets(userId, request.targetTokenIds());
        ThrowUtils.throwIf(taskMapper.updateTask(taskId, userId, request.templateId(), cron) == 0,
                ErrorCode.SCHEDULED_TASK_NOT_FOUND);
        targetMapper.deleteAllForTask(taskId, userId);
        for (UUID tokenId : targets) {
            targetMapper.insertTarget(taskId, tokenId, userId);
        }
        ScheduledTaskEntity updated = taskMapper.findOwnedById(taskId, userId);
        ThrowUtils.throwIf(updated == null, ErrorCode.SCHEDULED_TASK_NOT_FOUND);
        return toView(updated, targets.stream().sorted().toList());
    }

    @Transactional
    public void delete(UUID userId, UUID taskId) {
        requireOwnedTask(userId, taskId);
        taskMapper.deleteOwned(taskId, userId);
    }

    @Transactional
    public ScheduledTaskView pause(UUID userId, UUID taskId) {
        return changeStatus(userId, taskId, true);
    }

    @Transactional
    public ScheduledTaskView resume(UUID userId, UUID taskId) {
        return changeStatus(userId, taskId, false);
    }

    private ScheduledTaskView changeStatus(UUID userId, UUID taskId, boolean pause) {
        ScheduledTaskEntity task = requireOwnedTask(userId, taskId);
        String expected = pause ? STATUS_ENABLED : STATUS_PAUSED;
        ThrowUtils.throwIf(!expected.equals(task.getStatus()), ErrorCode.TASK_STATE_TRANSITION_INVALID);
        int updated = pause ? taskMapper.pause(taskId, userId) : taskMapper.resume(taskId, userId);
        ThrowUtils.throwIf(updated == 0, ErrorCode.TASK_STATE_TRANSITION_INVALID);
        ScheduledTaskEntity current = taskMapper.findOwnedById(taskId, userId);
        ThrowUtils.throwIf(current == null, ErrorCode.SCHEDULED_TASK_NOT_FOUND);
        return toView(current, targetMapper.findTokenIdsByTask(taskId, userId));
    }

    private String validateCron(String cron) {
        String trimmed = cron.trim();
        ThrowUtils.throwIf(!CronExpression.isValidExpression(trimmed),
                ErrorCode.VALIDATION_FAILED, "cron 表达式不合法");
        return trimmed;
    }

    private void requireOwnedTemplate(UUID userId, UUID templateId) {
        ThrowUtils.throwIf(templateMapper.findOwnedById(templateId, userId) == null,
                ErrorCode.TASK_TEMPLATE_NOT_FOUND);
    }

    private List<UUID> validateTargets(UUID userId, List<UUID> tokenIds) {
        Set<UUID> unique = new LinkedHashSet<>(tokenIds);
        List<UUID> result = new ArrayList<>(unique.size());
        for (UUID tokenId : unique) {
            GameTokenEntity token = tokenMapper.findOwnerById(tokenId);
            ThrowUtils.throwIf(token == null, ErrorCode.TOKEN_NOT_FOUND);
            ThrowUtils.throwIf(!token.getUserId().equals(userId), ErrorCode.FORBIDDEN_OWNER);
            ThrowUtils.throwIf(!"ACTIVE".equals(token.getStatus()), ErrorCode.TOKEN_NOT_FOUND);
            result.add(tokenId);
        }
        return result;
    }

    private ScheduledTaskEntity requireOwnedTask(UUID userId, UUID taskId) {
        ScheduledTaskEntity task = taskMapper.findOwnedById(taskId, userId);
        ThrowUtils.throwIf(task == null, ErrorCode.SCHEDULED_TASK_NOT_FOUND);
        return task;
    }

    private static ScheduledTaskView toView(ScheduledTaskEntity task, List<UUID> targets) {
        return new ScheduledTaskView(task.getId(), task.getTemplateId(), task.getCron(),
                task.getStatus(), List.copyOf(targets), task.getCreatedAt(), task.getUpdatedAt());
    }
}
