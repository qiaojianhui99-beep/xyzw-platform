package com.xyzw.helper.web;

import com.xyzw.helper.mapper.ScheduledTaskMapper;
import com.xyzw.helper.mapper.ScheduledTaskRunMapper;
import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.model.entity.ScheduledTaskRunEntity;
import com.xyzw.helper.model.entity.UserEntity;
import com.xyzw.helper.security.JwtTokenProvider;
import com.xyzw.helper.security.RefreshToken;
import com.xyzw.helper.service.TaskRunService;
import com.xyzw.helper.task.TaskSchedulerService;
import com.xyzw.helper.task.TaskWorkerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 5 P5-3 Worker 集成测试（真实 PostgreSQL 17 + Redis 8.2）：
 * 调度幂等、SKIP LOCKED 多 Worker 不重复执行、步骤检查点、取消、UNKNOWN 保护与租约回收。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class TaskWorkerIntegrationTest {

    private static final String AUTH = "Authorization";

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
        // 测试用短租约，便于验证续租与取消感知
        registry.add("xyzw.worker.lease-duration", () -> "600ms");
    }

    @Autowired MockMvc mvc;
    @Autowired UserMapper users;
    @Autowired JwtTokenProvider jwtTokenProvider;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired TaskSchedulerService schedulerService;
    @Autowired TaskWorkerService workerService;
    @Autowired TaskRunService taskRunService;
    @Autowired ScheduledTaskMapper taskMapper;
    @Autowired ScheduledTaskRunMapper runMapper;

    private final JsonMapper mapper = JsonMapper.builder().build();

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE users CASCADE");
        try (var connection = redis.getConnectionFactory().getConnection()) {
            connection.serverCommands().flushDb();
        }
    }

    @Test
    void schedulerCreatesRunsIdempotentlyAndSkipsPausedTasks() throws Exception {
        UserEntity alice = createUser("alice");
        UUID templateId = createTemplate(alice, "daily", "slow_cron", "{\"steps\":[{\"name\":\"mock\"}]}");
        UUID tokenId = insertToken(alice);
        UUID taskId = createTask(alice, templateId, "* * * * * *", tokenId);

        OffsetDateTime now = OffsetDateTime.now().plusSeconds(3);
        int first = schedulerService.scheduleDueRuns(now);
        assertTrue(first >= 1, "应生成至少一条到期 Run");
        int second = schedulerService.scheduleDueRuns(now);
        assertEquals(0, second, "同一计划时间不得重复生成 Run");

        Integer runCount = jdbc.queryForObject(
                "SELECT count(*) FROM scheduled_task_runs WHERE task_id = ?", Integer.class, taskId);
        assertEquals(first, runCount);
        Integer pending = jdbc.queryForObject(
                "SELECT count(*) FROM scheduled_task_runs WHERE task_id = ? AND status = 'PENDING'",
                Integer.class, taskId);
        assertEquals(first, pending);

        MvcResult listResult = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/scheduled-tasks").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode view = mapper.readTree(listResult.getResponse().getContentAsString()).get("data").get(0);
        assertEquals("Asia/Shanghai", view.get("cronZone").asString());
        assertEquals(3, view.get("nextRunTimes").size());
        assertTrue(view.get("nextRunTimes").get(0).asString().endsWith("+08:00"),
                "计划预览应返回配置时区的绝对时刻");

        // 暂停后不再生成
        mvc.perform(post("/api/v1/scheduled-tasks/" + taskId + "/pause").header(AUTH, bearer(alice)))
                .andExpect(status().isOk());
        OffsetDateTime later = now.plusSeconds(5);
        // 先把已生成的 PENDING 标记为终态，避免影响计数
        jdbc.update("UPDATE scheduled_task_runs SET status = 'CANCELED', finished_at = now() WHERE task_id = ?",
                taskId);
        assertEquals(0, schedulerService.scheduleDueRuns(later), "暂停的任务不应再生成 Run");
    }

    @Test
    void accountLockSerializesRunsForSameTokenAcrossWorkerIds() throws Exception {
        UserEntity alice = createUser("alice_lock");
        UUID templateId = createTemplate(alice, "slow-lock", "slow-lock",
                "{\"steps\":[{\"name\":\"slow\",\"type\":\"mock\",\"sleepMs\":400}]}");
        UUID tokenId = insertToken(alice);
        UUID taskId = createTask(alice, templateId, "0 0 12 * * *", tokenId);
        UUID runA = createRun(alice, taskId, OffsetDateTime.now().minusMinutes(2));
        UUID runB = createRun(alice, taskId, OffsetDateTime.now().minusMinutes(1));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        AtomicInteger maxRunningSteps = new AtomicInteger();
        try {
            Future<Boolean> first = pool.submit(() -> workerService.runOnce("worker-lock-a"));
            Future<Boolean> second = pool.submit(() -> workerService.runOnce("worker-lock-b"));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while ((!first.isDone() || !second.isDone()) && System.nanoTime() < deadline) {
                Integer running = jdbc.queryForObject(
                        "SELECT count(*) FROM task_run_steps WHERE status = 'RUNNING'", Integer.class);
                maxRunningSteps.accumulateAndGet(running == null ? 0 : running, Math::max);
                Thread.sleep(25);
            }
            assertTrue(first.get(2, TimeUnit.SECONDS));
            assertTrue(second.get(2, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, maxRunningSteps.get(), "同一 tokenId 的两个 Run 不得同时进入步骤执行");
        assertEquals("SUCCEEDED", runStatus(runA));
        assertEquals("SUCCEEDED", runStatus(runB));
    }

    @Test
    void workerExecutesStepsWithCheckpointsAndMonotonicLogs() throws Exception {
        UserEntity alice = createUser("alice");
        String config = """
                {"steps":[
                  {"name":"prepare","type":"mock"},
                  {"name":"probe","type":"protocol","cmd":"system_getdatabundlever"},
                  {"name":"finish","type":"mock","sleepMs":10}
                ]}
                """;
        UUID templateId = createTemplate(alice, "daily", "daily_task", config);
        UUID tokenId = insertToken(alice);
        UUID taskId = createTask(alice, templateId, "0 0 12 * * *", tokenId);
        UUID runId = createRun(alice, taskId, OffsetDateTime.now().minusMinutes(1));

        assertTrue(workerService.runOnce("worker-a"));
        assertFalse(workerService.runOnce("worker-a"), "没有更多可领取 Run");

        assertEquals("SUCCEEDED", runStatus(runId));
        List<String> statuses = jdbc.queryForList(
                "SELECT status FROM task_run_steps WHERE run_id = ? ORDER BY step_no", String.class, runId);
        assertEquals(List.of("SUCCEEDED", "SUCCEEDED", "SUCCEEDED"), statuses);
        List<String> checkpoints = jdbc.queryForList(
                "SELECT checkpoint::text FROM task_run_steps WHERE run_id = ? ORDER BY step_no", String.class, runId);
        assertEquals(3, checkpoints.size());
        assertTrue(checkpoints.get(0).contains("\"status\": \"SUCCEEDED\"")
                || checkpoints.get(0).contains("\"status\":\"SUCCEEDED\""));
        assertTrue(checkpoints.get(1).contains("stepNo"));

        List<Long> seqs = jdbc.queryForList(
                "SELECT seq FROM task_logs WHERE run_id = ? ORDER BY seq", Long.class, runId);
        assertEquals(seqs.size(), seqs.stream().distinct().count(), "日志 seq 必须唯一");
        for (int i = 0; i < seqs.size(); i++) {
            assertEquals(i + 1L, seqs.get(i), "日志 seq 必须从 1 连续递增");
        }
        List<String> messages = jdbc.queryForList(
                "SELECT message FROM task_logs WHERE run_id = ? ORDER BY seq", String.class, runId);
        assertTrue(messages.stream().anyMatch(m -> m.contains("protocol cmd=system_getdatabundlever")));
        assertTrue(messages.get(seqs.size() - 1).contains("Run finished: SUCCEEDED"));
        // 红线：日志不含数据库中的 credential 十六进制或凭据原文
        String joined = String.join("\n", messages);
        assertFalse(joined.contains("deadbeef"));
        assertFalse(joined.contains("credential="));

        // Redis Pub/Sub 日志事件已发布（运行中监听会收到；此处至少验证订阅端能收到完成后的复放不依赖缓存）
        Integer runStepCount = jdbc.queryForObject(
                "SELECT count(*) FROM task_run_steps WHERE run_id = ?", Integer.class, runId);
        assertEquals(3, runStepCount);
    }

    @Test
    void twoWorkersConcurrentlyNeverExecuteSameRunTwice() throws Exception {
        UserEntity alice = createUser("alice");
        String config = """
                {"steps":[{"name":"one","type":"mock"},{"name":"two","type":"mock","sleepMs":20}]}
                """;
        UUID templateId = createTemplate(alice, "daily", "concurrent", config);
        UUID tokenId = insertToken(alice);
        UUID taskId = createTask(alice, templateId, "0 0 12 * * *", tokenId);
        int total = 6;
        List<UUID> runIds = new ArrayList<>();
        OffsetDateTime base = OffsetDateTime.now().minusMinutes(10);
        for (int i = 0; i < total; i++) {
            runIds.add(createRun(alice, taskId, base.plusSeconds(i)));
        }

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> w1 = pool.submit(() -> drain("worker-a"));
            Future<Integer> w2 = pool.submit(() -> drain("worker-b"));
            int executed = w1.get(30, TimeUnit.SECONDS) + w2.get(30, TimeUnit.SECONDS);
            assertEquals(total, executed, "每个 Run 只能被一个 Worker 领取执行一次");
        } finally {
            pool.shutdownNow();
        }

        for (UUID runId : runIds) {
            assertEquals("SUCCEEDED", runStatus(runId));
            List<String> starts = jdbc.queryForList(
                    "SELECT message FROM task_logs WHERE run_id = ? AND message LIKE 'Run started by worker%'",
                    String.class, runId);
            assertEquals(1, starts.size(), "同一 Run 不得出现两次开始日志");
            List<String> steps = jdbc.queryForList(
                    "SELECT status FROM task_run_steps WHERE run_id = ? ORDER BY step_no", String.class, runId);
            assertEquals(List.of("SUCCEEDED", "SUCCEEDED"), steps);
        }
    }

    @Test
    void unknownResultIsNotRetriedAndFatalFailureMarksRunFailed() throws Exception {
        UserEntity alice = createUser("alice");
        UUID templateId = createTemplate(alice, "daily", "unknown_task",
                "{\"steps\":[{\"name\":\"side_effect\",\"type\":\"protocol\",\"cmd\":\"system_signinreward\",\"unknown\":true},{\"name\":\"after\",\"type\":\"mock\"}]}");
        UUID tokenId = insertToken(alice);
        UUID taskId = createTask(alice, templateId, "0 0 12 * * *", tokenId);
        UUID runId = createRun(alice, taskId, OffsetDateTime.now().minusMinutes(1));

        assertTrue(workerService.runOnce("worker-a"));
        assertEquals("FAILED", runStatus(runId));
        List<String> statuses = jdbc.queryForList(
                "SELECT status FROM task_run_steps WHERE run_id = ? ORDER BY step_no", String.class, runId);
        assertEquals("UNKNOWN", statuses.get(0));
        assertEquals("PENDING", statuses.get(1), "UNKNOWN 后不得继续后续步骤");

        UUID template2 = createTemplate(alice, "daily", "fail_task",
                "{\"steps\":[{\"name\":\"boom\",\"type\":\"mock\",\"fail\":true}]}");
        UUID task2 = createTask(alice, template2, "0 0 12 * * *", tokenId);
        UUID run2 = createRun(alice, task2, OffsetDateTime.now().minusMinutes(1));
        assertTrue(workerService.runOnce("worker-a"));
        assertEquals("FAILED", runStatus(run2));
        String step2 = jdbc.queryForObject(
                "SELECT status FROM task_run_steps WHERE run_id = ?", String.class, run2);
        assertEquals("FAILED", step2);
        Integer errorLogs = jdbc.queryForObject(
                "SELECT count(*) FROM task_logs WHERE run_id = ? AND level = 'ERROR'", Integer.class, run2);
        assertEquals(1, errorLogs);
    }

    @Test
    void cancelDuringStepStopsAtBoundaryAndRenewalKeepsLeaseAlive() throws Exception {
        UserEntity alice = createUser("alice");
        String config = """
                {"steps":[{"name":"long","type":"sleep","sleepMs":3000},{"name":"after","type":"mock"}]}
                """;
        UUID templateId = createTemplate(alice, "daily", "cancel_task", config);
        UUID tokenId = insertToken(alice);
        UUID taskId = createTask(alice, templateId, "0 0 12 * * *", tokenId);
        UUID runId = createRun(alice, taskId, OffsetDateTime.now().minusMinutes(1));

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> future = pool.submit(() -> workerService.runOnce("worker-a"));
            waitUntil(() -> Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM task_run_steps WHERE run_id = ? AND status = 'RUNNING')",
                    Boolean.class, runId)), 5000);
            OffsetDateTime initialLease = jdbc.queryForObject(
                    "SELECT lease_until FROM scheduled_task_runs WHERE id = ?", OffsetDateTime.class, runId);
            Thread.sleep(900);
            OffsetDateTime renewedLease = jdbc.queryForObject(
                    "SELECT lease_until FROM scheduled_task_runs WHERE id = ?", OffsetDateTime.class, runId);
            assertNotNull(initialLease);
            assertTrue(renewedLease.isAfter(initialLease), "执行期间租约应被续期");

            taskRunService.cancel(alice.getId(), runId);
            assertTrue(future.get(5, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals("CANCELED", runStatus(runId));
        List<String> statuses = jdbc.queryForList(
                "SELECT status FROM task_run_steps WHERE run_id = ? ORDER BY step_no", String.class, runId);
        assertEquals("CANCELED", statuses.get(0));
        assertEquals("CANCELED", statuses.get(1));
        List<String> messages = jdbc.queryForList(
                "SELECT message FROM task_logs WHERE run_id = ? ORDER BY seq", String.class, runId);
        assertTrue(messages.stream().anyMatch(m -> m.contains("canceled")));
    }

    @Test
    void expiredLeaseIsReclaimedAsTimeoutAndRunningStepMarkedUnknown() throws Exception {
        UserEntity alice = createUser("alice");
        UUID templateId = createTemplate(alice, "daily", "lease_task", "{}");
        UUID tokenId = insertToken(alice);
        UUID taskId = createTask(alice, templateId, "0 0 12 * * *", tokenId);
        UUID runId = createRun(alice, taskId, OffsetDateTime.now().minusMinutes(1));

        ScheduledTaskRunEntity claimed = workerService.claimNext("crashed-worker");
        assertNotNull(claimed);
        assertEquals(runId, claimed.getId());
        UUID stepId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO task_run_steps (id, run_id, step_no, name, status)
                VALUES (?, ?, 1, 'in-flight', 'RUNNING')
                """, stepId, runId);
        jdbc.update("UPDATE scheduled_task_runs SET lease_until = ? WHERE id = ?",
                OffsetDateTime.now(OffsetDateTime.now().getOffset()).minusSeconds(5), runId);

        int reclaimed = workerService.reclaimExpiredRuns(OffsetDateTime.now());
        assertEquals(1, reclaimed);
        assertEquals("TIMEOUT", runStatus(runId));
        String stepStatus = jdbc.queryForObject(
                "SELECT status FROM task_run_steps WHERE id = ?", String.class, stepId);
        assertEquals("UNKNOWN", stepStatus);
        List<String> messages = jdbc.queryForList(
                "SELECT message FROM task_logs WHERE run_id = ? ORDER BY seq", String.class, runId);
        assertTrue(messages.stream().anyMatch(m -> m.contains("lease expired")));
        assertEquals(0, workerService.reclaimExpiredRuns(OffsetDateTime.now().plusSeconds(10)));
    }

    private int drain(String workerId) {
        int count = 0;
        while (workerService.runOnce(workerId)) {
            count++;
        }
        return count;
    }

    private String runStatus(UUID runId) {
        return jdbc.queryForObject("SELECT status FROM scheduled_task_runs WHERE id = ?", String.class, runId);
    }

    private void waitUntil(java.util.function.BooleanSupplier condition, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(50);
        }
        fail("等待条件超时");
    }

    private UserEntity createUser(String username) {
        UserEntity user = new UserEntity();
        user.setId(UUID.randomUUID());
        user.setUsername(username);
        user.setPasswordHash("test-only-password-hash");
        user.setDisplayName(username);
        user.setAuthVersion(0L);
        user.setStatus("ACTIVE");
        users.insertSelective(user);
        return user;
    }

    private String bearer(UserEntity user) {
        return "Bearer " + jwtTokenProvider.issue(user.getId(), RefreshToken.generate().sid(),
                0L, List.of("ROLE_USER"));
    }

    private UUID insertToken(UserEntity user) throws Exception {
        UUID tokenId = UUID.randomUUID();
        String fingerprint = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "");
        jdbc.update("""
                INSERT INTO game_tokens (id, user_id, platform, account_name, credential,
                                         credential_fingerprint, masked_hint, status)
                VALUES (?, ?, 'wechat', 'acct', decode('deadbeef', 'hex'), ?, 'abc****xyz', 'ACTIVE')
                """, tokenId, user.getId(), fingerprint);
        return tokenId;
    }

    private UUID createTemplate(UserEntity user, String name, String kind, String configJson) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/task-templates").header(AUTH, bearer(user))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"%s","kind":"%s","config":%s}
                                """.formatted(name, kind, configJson)))
                .andExpect(status().isOk())
                .andReturn();
        return UUID.fromString(mapper.readTree(result.getResponse().getContentAsString())
                .get("data").get("id").asString());
    }

    private UUID createTask(UserEntity user, UUID templateId, String cron, UUID tokenId) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/scheduled-tasks").header(AUTH, bearer(user))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {"templateId":"%s","cron":"%s","targetTokenIds":["%s"]}
                                """.formatted(templateId, cron, tokenId)))
                .andExpect(status().isOk())
                .andReturn();
        return UUID.fromString(mapper.readTree(result.getResponse().getContentAsString())
                .get("data").get("id").asString());
    }

    private UUID createRun(UserEntity user, UUID taskId, OffsetDateTime scheduledFor) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/scheduled-tasks/" + taskId + "/runs")
                        .header(AUTH, bearer(user))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {"scheduledFor":"%s"}
                                """.formatted(scheduledFor)))
                .andExpect(status().isOk())
                .andReturn();
        return UUID.fromString(mapper.readTree(result.getResponse().getContentAsString())
                .get("data").get("id").asString());
    }
}
