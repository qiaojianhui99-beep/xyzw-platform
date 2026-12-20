package com.xyzw.helper.task;

import com.xyzw.helper.mapper.TaskLogMapper;
import com.xyzw.helper.model.dto.TaskLogView;
import com.xyzw.helper.model.entity.TaskLogEntity;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * SSE 实时日志（Phase 5 P5-4）：
 * 先订阅 Redis Pub/Sub，再从 PostgreSQL 按 Last-Event-ID 补齐并去重，事件 id = 日志 seq；
 * 订阅期间到达的实时事件暂存在缓冲区，回放结束后按 seq 去重输出；每 15 秒发送心跳注释。
 * 只推送日志视图字段，不含凭据；鉴权由控制器 Bearer 完成，Token 不进入 URL。
 */
@Service
public class TaskRunEventStreamService implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(TaskRunEventStreamService.class);
    private static final long HEARTBEAT_SECONDS = 15;
    private static final int BACKFILL_BATCH = 500;

    private final StringRedisTemplate redisTemplate;
    private final TaskLogMapper logMapper;
    private final ObjectMapper objectMapper;

    private volatile RedisMessageListenerContainer container;
    private final ScheduledExecutorService heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "task-sse-heartbeat");
        thread.setDaemon(true);
        return thread;
    });
    private final Set<StreamState> activeStreams = ConcurrentHashMap.newKeySet();

    public TaskRunEventStreamService(StringRedisTemplate redisTemplate, TaskLogMapper logMapper,
                                     ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.logMapper = logMapper;
        this.objectMapper = objectMapper;
    }

    public SseEmitter openStream(UUID runId, long lastEventId) {
        long startAfter = Math.max(0, lastEventId);
        SseEmitter emitter = new SseEmitter(0L);
        StreamState state = new StreamState(emitter, startAfter);
        activeStreams.add(state);

        UUID subscriptionRunId = runId;
        ChannelTopic topic = new ChannelTopic(TaskEventChannels.runEvents(runId));
        MessageListener listener = (Message message, byte[] pattern) -> onRedisMessage(subscriptionRunId, message, state);

        Runnable cleanup = () -> cleanup(state, listener, topic);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(ex -> cleanup.run());

        try {
            emitter.send(SseEmitter.event().comment("stream-open"));
        } catch (IOException | IllegalStateException e) {
            cleanup.run();
            return emitter;
        }

        try {
            RedisMessageListenerContainer listenerContainer = ensureContainer();
            listenerContainer.addMessageListener(listener, topic);
            state.setListener(listener, topic, listenerContainer);
        } catch (RuntimeException e) {
            log.warn("SSE 订阅 Redis 失败 runId={}", runId);
            finishQuietly(emitter, e);
            cleanup.run();
            return emitter;
        }

        // 订阅生效后从 PostgreSQL 补发 Last-Event-ID 之后的日志
        List<TaskLogView> backfill = new ArrayList<>();
        long cursor = startAfter;
        try {
            while (true) {
                List<TaskLogEntity> batch = logMapper.findAfterSeq(runId, cursor, BACKFILL_BATCH);
                if (batch.isEmpty()) {
                    break;
                }
                for (TaskLogEntity entity : batch) {
                    backfill.add(new TaskLogView(entity.getId(), entity.getSeq(), entity.getLevel(),
                            entity.getMessage(), entity.getCreatedAt()));
                    cursor = entity.getSeq();
                }
                if (batch.size() < BACKFILL_BATCH) {
                    break;
                }
            }
            state.finishReplay(backfill);
        } catch (RuntimeException e) {
            log.warn("SSE 回放日志失败 runId={}", runId);
            finishQuietly(emitter, e);
            cleanup.run();
            return emitter;
        }

        ScheduledFuture<?> heartbeat = heartbeatScheduler.scheduleAtFixedRate(() -> {
            if (state.isClosed()) {
                return;
            }
            state.sendComment("heartbeat");
        }, HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);
        state.setHeartbeat(heartbeat);
        return emitter;
    }

    private void onRedisMessage(UUID runId, Message message, StreamState state) {
        try {
            if (state.isClosed()) {
                return;
            }
            String body = new String(message.getBody(), StandardCharsets.UTF_8);
            JsonNode root = objectMapper.readTree(body);
            if (!"log".equals(root.path("type").asString(""))) {
                return;
            }
            JsonNode logNode = root.get("log");
            if (logNode == null) {
                return;
            }
            String runIdText = root.path("runId").asString("");
            if (!runIdText.isEmpty() && !runId.toString().equals(runIdText)) {
                return;
            }
            long seq = logNode.path("seq").asLong(0);
            if (seq <= 0) {
                return;
            }
            TaskLogView view = new TaskLogView(
                    logNode.hasNonNull("id") ? logNode.get("id").asLong() : null,
                    seq,
                    logNode.path("level").asString("INFO"),
                    logNode.path("message").asString(""),
                    parseTime(logNode.path("createdAt").asString("")));
            state.deliverLive(view);
        } catch (RuntimeException e) {
            log.debug("忽略无法解析的任务日志事件");
        }
    }

    private static OffsetDateTime parseTime(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(text);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private RedisMessageListenerContainer ensureContainer() {
        RedisMessageListenerContainer current = container;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (container == null) {
                RedisConnectionFactory connectionFactory = redisTemplate.getConnectionFactory();
                if (connectionFactory == null) {
                    throw new IllegalStateException("Redis connection factory unavailable");
                }
                RedisMessageListenerContainer created = new RedisMessageListenerContainer();
                created.setConnectionFactory(connectionFactory);
                created.afterPropertiesSet();
                created.start();
                container = created;
            }
            return container;
        }
    }

    private void cleanup(StreamState state, MessageListener listener, ChannelTopic topic) {
        if (!state.markClosed()) {
            return;
        }
        activeStreams.remove(state);
        state.cancelHeartbeat();
        RedisMessageListenerContainer listenerContainer = state.getListenerContainer();
        if (listenerContainer != null) {
            try {
                listenerContainer.removeMessageListener(listener, topic);
            } catch (RuntimeException ignored) {
                // 容器已销毁
            }
        }
    }

    private static void finishQuietly(SseEmitter emitter, Exception error) {
        try {
            emitter.completeWithError(error);
        } catch (Exception ignored) {
            // 连接已关闭
        }
    }

    /**
     * 客户端断开后 ResponseBodyEmitter.complete() 可能再次抛出 AsyncRequestNotUsableException
     * （IOException 子类）。它属于正常断连，必须在此静默收尾，不能逃逸到全局异常处理器。
     */
    static void completeQuietly(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (Exception ignored) {
            // 连接已关闭 / 响应已不可用
        }
    }

    @PreDestroy
    public void shutdown() {
        for (StreamState state : List.copyOf(activeStreams)) {
            state.complete();
        }
        heartbeatScheduler.shutdownNow();
    }

    @Override
    public void destroy() {
        shutdown();
        RedisMessageListenerContainer current = container;
        if (current != null) {
            try {
                current.destroy();
            } catch (Exception ignored) {
                // 关闭阶段忽略容器销毁异常
            }
            container = null;
        }
    }

    /** 单个 SSE 连接的状态：订阅先行、回放缓冲、按 seq 去重发送。 */
    private final class StreamState {
        private final SseEmitter emitter;
        private long lastSent;
        private boolean replaying = true;
        private boolean closed = false;
        private final Map<Long, TaskLogView> buffered = new TreeMap<>();
        private ScheduledFuture<?> heartbeat;
        private MessageListener listener;
        private ChannelTopic topic;
        private RedisMessageListenerContainer listenerContainer;

        private StreamState(SseEmitter emitter, long lastEventId) {
            this.emitter = emitter;
            this.lastSent = lastEventId;
        }

        synchronized void setListener(MessageListener listener, ChannelTopic topic,
                                      RedisMessageListenerContainer listenerContainer) {
            this.listener = listener;
            this.topic = topic;
            this.listenerContainer = listenerContainer;
        }

        synchronized void setHeartbeat(ScheduledFuture<?> heartbeat) {
            this.heartbeat = heartbeat;
        }

        RedisMessageListenerContainer getListenerContainer() {
            return listenerContainer;
        }

        boolean isClosed() {
            return closed;
        }

        synchronized boolean markClosed() {
            if (closed) {
                return false;
            }
            closed = true;
            return true;
        }

        synchronized void cancelHeartbeat() {
            if (heartbeat != null) {
                heartbeat.cancel(false);
            }
        }

        synchronized void deliverLive(TaskLogView view) {
            if (closed) {
                return;
            }
            if (replaying) {
                buffered.merge(view.seq(), view, (oldValue, newValue) -> newValue);
                return;
            }
            sendLogLocked(view);
        }

        synchronized void finishReplay(List<TaskLogView> backfill) {
            if (closed) {
                return;
            }
            for (TaskLogView view : backfill) {
                sendLogLocked(view);
            }
            replaying = false;
            for (TaskLogView view : buffered.values()) {
                sendLogLocked(view);
            }
            buffered.clear();
        }

        synchronized void sendComment(String comment) {
            if (closed) {
                return;
            }
            try {
                emitter.send(SseEmitter.event().comment(comment));
            } catch (IOException | RuntimeException e) {
                closeFromSendError();
            }
        }

        private void sendLogLocked(TaskLogView view) {
            if (closed || view.seq() <= lastSent) {
                return;
            }
            try {
                String json = objectMapper.writeValueAsString(view);
                emitter.send(SseEmitter.event()
                        .id(Long.toString(view.seq()))
                        .name("log")
                        .data(json));
                lastSent = view.seq();
            } catch (IOException | RuntimeException e) {
                closeFromSendError();
            }
        }

        private void closeFromSendError() {
            // 发送失败说明响应已不可用：只撤销订阅与心跳，绝不再调用 emitter.complete()。
            // 否则 Spring 会在异步派发阶段再次 flush 已损坏的响应，抛出
            // AsyncRequestNotUsableException 并落入全局异常处理器，形成 ERROR 风暴。
            cleanup(this, listener, topic);
        }

        synchronized void complete() {
            closed = true;
            cancelHeartbeat();
            completeQuietly(emitter);
        }
    }
}
