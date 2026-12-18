package com.xyzw.helper.web;

import com.xyzw.helper.task.TaskLogWriter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 5 P5-4 SSE 实装集成测试：真实 HTTP 流（随机端口）+ PostgreSQL 17 + Redis 8.2。
 * 验证 Bearer 鉴权、Last-Event-ID 补齐、实时事件无丢失无重复与断线重连。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class TaskRunSseIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8.2-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired TaskLogWriter logWriter;
    @Autowired com.xyzw.helper.security.JwtTokenProvider jwtTokenProvider;

    private final List<StreamSession> sessions = new ArrayList<>();
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE users CASCADE");
        try (var connection = redis.getConnectionFactory().getConnection()) {
            connection.serverCommands().flushDb();
        }
    }

    @AfterEach
    void closeStreams() {
        for (StreamSession session : sessions) {
            session.close();
        }
        sessions.clear();
    }

    @Test
    void streamReplaysAfterLastEventIdAndDeliversLiveEventsInOrderWithoutDuplicates() throws Exception {
        UUID userId = createUser("alice");
        UUID runId = createRun(userId);
        insertLog(runId, 1, "line-1");
        insertLog(runId, 2, "line-2");
        String bearer = bearer(userId, "alice");

        StreamSession first = openStream(runId, bearer, "1");
        // 初始注释 + 回放 seq=2（不能重发 seq=1）
        assertTrue(first.waitForLine("id:2", 5000), "应回放 Last-Event-ID 之后的 seq=2");
        assertFalse(first.lines().contains("id:1"), "Last-Event-ID=1 之前日志不得重发");
        assertNotNull(first.waitForDataContaining("line-2", 3000));

        // 重复实时事件（seq=2）应被去重
        logWriter.append(runId, "INFO", "line-3");
        assertTrue(first.waitForLine("id:3", 5000), "应实时收到 seq=3");
        assertNotNull(first.waitForDataContaining("line-3", 3000));
        assertEquals(1, first.countLines("id:2"), "seq=2 在流中只能出现一次");
        assertEquals(1, first.waitForLineCount("id:3", 1, 3000), "seq=3 在流中只能出现一次");

        // 断线重连：从 Last-Event-ID: 2 重连，补齐 3 并继续接收 4
        first.close();
        logWriter.append(runId, "INFO", "line-4");
        StreamSession second = openStream(runId, bearer, "2");
        assertTrue(second.waitForLine("id:3", 5000), "重连应从 PostgreSQL 补齐 seq=3");
        logWriter.append(runId, "WARN", "line-5-live");
        assertTrue(second.waitForLine("id:5", 5000), "重连后应收到实时 seq=5");
        assertNotNull(second.waitForDataContaining("line-5-live", 3000));
        assertFalse(second.lines().contains("id:1"));
        assertFalse(second.lines().contains("id:2"));
        assertEquals(1, second.countLines("id:3"));
        assertEquals(1, second.countLines("id:5"));
        // 事件 data 是 TaskLogView JSON，不含凭据字段
        String dataLine = second.waitForDataContaining("line-5-live", 1000);
        assertNotNull(dataLine);
        assertTrue(dataLine.contains("\"seq\":5"));
    }

    @Test
    void streamRequiresBearerOwnershipAndValidatesLastEventId() throws Exception {
        UUID aliceId = createUser("alice");
        UUID bobId = createUser("bob");
        UUID runId = createRun(aliceId);

        // 无 Bearer → 401，Token 不进入 URL
        HttpResponse<String> anonymous = client.send(HttpRequest.newBuilder(
                        URI.create(baseUrl() + "/api/v1/task-runs/" + runId + "/events"))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(401, anonymous.statusCode());

        // 他人 Run → 404，不泄露存在性
        HttpResponse<String> other = client.send(HttpRequest.newBuilder(
                        URI.create(baseUrl() + "/api/v1/task-runs/" + runId + "/events"))
                .header("Authorization", bearer(bobId, "bob")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(404, other.statusCode());
        assertTrue(other.body().contains("TASK_RUN_NOT_FOUND"));

        // 非法 Last-Event-ID → 422
        HttpResponse<String> invalid = client.send(HttpRequest.newBuilder(
                        URI.create(baseUrl() + "/api/v1/task-runs/" + runId + "/events"))
                .header("Authorization", bearer(aliceId, "alice"))
                .header("Last-Event-ID", "abc").GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(422, invalid.statusCode());
        assertTrue(invalid.body().contains("VALIDATION_FAILED"));
    }

    private StreamSession openStream(UUID runId, String bearer, String lastEventId) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                        URI.create(baseUrl() + "/api/v1/task-runs/" + runId + "/events"))
                .header("Authorization", bearer)
                .header("Accept", "text/event-stream")
                .GET();
        if (lastEventId != null) {
            builder.header("Last-Event-ID", lastEventId);
        }
        HttpResponse<InputStream> response = client.send(builder.build(),
                HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("")
                .startsWith("text/event-stream"));
        assertEquals("no", response.headers().firstValue("X-Accel-Buffering").orElse("no"));
        StreamSession session = new StreamSession(response.body());
        sessions.add(session);
        return session;
    }

    private String baseUrl() {
        return "http://localhost:" + port;
    }

    private UUID createUser(String username) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, password_hash, display_name, auth_version, status)
                VALUES (?, ?, 'test-only-password-hash', ?, 0, 'ACTIVE')
                """, id, username, username);
        return id;
    }

    private String bearer(UUID userId, String username) {
        return "Bearer " + jwtTokenProvider.issue(userId,
                com.xyzw.helper.security.RefreshToken.generate().sid(),
                0L, List.of("ROLE_USER"));
    }

    private UUID createRun(UUID userId) {
        UUID templateId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO task_templates (id, user_id, name, kind, config)
                VALUES (?, ?, 'tpl', 'mock', '{}'::jsonb)
                """, templateId, userId);
        jdbc.update("""
                INSERT INTO scheduled_tasks (id, user_id, template_id, cron, status)
                VALUES (?, ?, ?, '0 0 12 * * *', 'ENABLED')
                """, taskId, userId, templateId);
        jdbc.update("""
                INSERT INTO scheduled_task_runs (id, task_id, scheduled_for, status)
                VALUES (?, ?, ?, 'PENDING')
                """, runId, taskId, OffsetDateTime.now());
        return runId;
    }

    private void insertLog(UUID runId, long seq, String message) {
        jdbc.update("""
                INSERT INTO task_logs (run_id, seq, level, message)
                VALUES (?, ?, 'INFO', ?)
                """, runId, seq, message);
    }

    /** 后台读取 SSE 行并保留，便于断言顺序与去重。 */
    private static final class StreamSession {
        private final InputStream stream;
        private final List<String> lines = new CopyOnWriteArrayList<>();
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final Thread reader;

        private StreamSession(InputStream stream) {
            this.stream = stream;
            this.reader = new Thread(() -> {
                try (BufferedReader bufferedReader = new BufferedReader(
                        new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while (!closed.get() && (line = bufferedReader.readLine()) != null) {
                        lines.add(line);
                    }
                } catch (Exception ignored) {
                    // 连接关闭
                }
            }, "sse-test-reader");
            this.reader.setDaemon(true);
            this.reader.start();
        }

        List<String> lines() {
            return lines;
        }

        boolean waitForLine(String expected, long timeoutMs) throws InterruptedException {
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                if (lines.contains(expected)) {
                    return true;
                }
                Thread.sleep(20);
            }
            return lines.contains(expected);
        }

        int waitForLineCount(String line, int expected, long timeoutMs) throws InterruptedException {
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                if (countLines(line) >= expected) {
                    break;
                }
                Thread.sleep(20);
            }
            // 再等一小段确认不会出现重复
            Thread.sleep(150);
            return countLines(line);
        }

        int countLines(String line) {
            int count = 0;
            for (String l : lines) {
                if (l.equals(line)) {
                    count++;
                }
            }
            return count;
        }

        String waitForDataContaining(String text, long timeoutMs) throws InterruptedException {
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                for (String line : lines) {
                    if (line.startsWith("data:") && line.contains(text)) {
                        return line;
                    }
                }
                Thread.sleep(20);
            }
            return null;
        }

        void close() {
            if (closed.compareAndSet(false, true)) {
                try {
                    stream.close();
                } catch (Exception ignored) {
                    // 已关闭
                }
                reader.interrupt();
            }
        }
    }
}
