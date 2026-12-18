package com.xyzw.helper.task;

import com.xyzw.helper.model.dto.TaskLogView;

import java.util.UUID;

/** Worker 日志事件发布口；SSE 端订阅 Redis Pub/Sub 后按 Last-Event-ID 从 PostgreSQL 补齐。 */
public interface TaskEventPublisher {

    void publishLog(UUID runId, TaskLogView log);
}
