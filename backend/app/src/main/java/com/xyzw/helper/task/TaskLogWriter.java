package com.xyzw.helper.task;

import com.xyzw.helper.mapper.TaskLogMapper;
import com.xyzw.helper.model.dto.TaskLogView;
import com.xyzw.helper.model.entity.TaskLogEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Set;
import java.util.UUID;

/**
 * Worker 日志追加：行锁保证同一 Run 的 seq 严格单调递增；
 * 事务提交后才向 Redis 发布事件，避免 SSE 推送未提交数据。
 */
@Service
public class TaskLogWriter {

    private static final Set<String> LEVELS = Set.of("TRACE", "DEBUG", "INFO", "WARN", "ERROR");
    private static final int MAX_MESSAGE_LENGTH = 4000;

    private final TaskLogMapper logMapper;
    private final TaskEventPublisher eventPublisher;

    public TaskLogWriter(TaskLogMapper logMapper, TaskEventPublisher eventPublisher) {
        this.logMapper = logMapper;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public TaskLogView append(UUID runId, String level, String message) {
        String normalizedLevel = level == null ? "INFO" : level.toUpperCase();
        if (!LEVELS.contains(normalizedLevel)) {
            normalizedLevel = "INFO";
        }
        String safeMessage = sanitize(message);
        // 锁定 Run 行，确保并发写入时 COALESCE(MAX(seq),0)+1 不冲突
        logMapper.lockRunForLog(runId);
        TaskLogEntity entity = logMapper.appendLog(runId, normalizedLevel, safeMessage);
        TaskLogView view = new TaskLogView(entity.getId(), entity.getSeq(), entity.getLevel(),
                entity.getMessage(), entity.getCreatedAt());
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    eventPublisher.publishLog(runId, view);
                }
            });
        } else {
            eventPublisher.publishLog(runId, view);
        }
        return view;
    }

    private static String sanitize(String message) {
        String value = message == null ? "" : message;
        // 防御性截断，避免异常堆栈或超大响应撑爆日志表；不写入任何凭据
        if (value.length() > MAX_MESSAGE_LENGTH) {
            return value.substring(0, MAX_MESSAGE_LENGTH);
        }
        return value;
    }
}
