package com.xyzw.helper.task;

import com.xyzw.helper.model.dto.TaskLogView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 将任务日志事件发布到 Redis Pub/Sub。事件只含日志视图字段，绝不包含凭据或令牌。
 * Redis 发布失败只记录告警，不回滚已提交的 PostgreSQL 日志（SSE 侧会按 Last-Event-ID 补齐）。
 */
@Component
public class RedisTaskEventPublisher implements TaskEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(RedisTaskEventPublisher.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisTaskEventPublisher(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public void publishLog(UUID runId, TaskLogView view) {
        try {
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("type", "log");
            event.put("runId", runId.toString());
            Map<String, Object> logPayload = new LinkedHashMap<>();
            logPayload.put("id", view.id());
            logPayload.put("seq", view.seq());
            logPayload.put("level", view.level());
            logPayload.put("message", view.message());
            logPayload.put("createdAt", view.createdAt() == null ? null : view.createdAt().toString());
            event.put("log", logPayload);
            redisTemplate.convertAndSend(TaskEventChannels.runEvents(runId),
                    objectMapper.writeValueAsString(event));
        } catch (RuntimeException e) {
            log.warn("任务日志事件发布失败 runId={} seq={}: {}", runId, view.seq(), e.getMessage());
        }
    }
}
