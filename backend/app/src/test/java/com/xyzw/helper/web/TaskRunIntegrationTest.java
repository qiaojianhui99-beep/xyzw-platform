package com.xyzw.helper.web;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.model.entity.UserEntity;
import com.xyzw.helper.security.JwtTokenProvider;
import com.xyzw.helper.security.RefreshToken;
import com.xyzw.helper.service.TaskRunService;
import com.xyzw.helper.task.StepExecutor;
import com.xyzw.helper.task.TaskWorkerService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.mockito.Mockito.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** T7 Run 状态机集成测试：幂等生成、取消/流转、步骤与日志查询、SSE 骨架归属校验。 */
@SpringBootTest(properties = "xyzw.worker.batch-only=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class TaskRunIntegrationTest {

    private static final String AUTH = "Authorization";
    private static final String SCHEDULED_FOR = "2026-12-16T12:00:00+08:00";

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

    @Autowired MockMvc mvc;
    @Autowired UserMapper users;
    @Autowired JwtTokenProvider jwtTokenProvider;
    @Autowired TaskRunService taskRunService;
    @Autowired TaskWorkerService worker;
    @MockitoBean StepExecutor executor;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;

    private final JsonMapper mapper = JsonMapper.builder().build();

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE users CASCADE");
    }

    @Test
    void runCreationIsIdempotentAndOwned() throws Exception {
        UserEntity alice = createUser("alice");
        UserEntity bob = createUser("bob");
        UUID taskId = createTask(alice);
        UUID otherTask = createTask(bob);
        String createPath = "/api/v1/scheduled-tasks/" + taskId + "/runs";

        UUID runId = createRun(alice, taskId, SCHEDULED_FOR);
        mvc.perform(post(createPath).header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scheduledFor":"%s"}
                                """.formatted(SCHEDULED_FOR)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TASK_RUN_DUPLICATE"));

        mvc.perform(post(createPath).header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scheduledFor":"2026-12-16T13:00:00+08:00"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"));

        mvc.perform(get("/api/v1/task-runs").param("taskId", taskId.toString()).header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(20));
        mvc.perform(get("/api/v1/task-runs/" + runId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.taskId").value(taskId.toString()))
                .andExpect(jsonPath("$.data.steps.length()").value(0));

        // 跨用户：alice 的 run / task 对 bob 统一 404
        mvc.perform(get("/api/v1/task-runs/" + runId).header(AUTH, bearer(bob)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TASK_RUN_NOT_FOUND"));
        mvc.perform(post("/api/v1/task-runs/" + runId + "/cancel").header(AUTH, bearer(bob)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TASK_RUN_NOT_FOUND"));
        mvc.perform(get("/api/v1/task-runs/" + runId + "/logs").header(AUTH, bearer(bob)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TASK_RUN_NOT_FOUND"));
        mvc.perform(get("/api/v1/task-runs/" + runId + "/events").header(AUTH, bearer(bob)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TASK_RUN_NOT_FOUND"));
        mvc.perform(get("/api/v1/task-runs").param("taskId", taskId.toString()).header(AUTH, bearer(bob)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SCHEDULED_TASK_NOT_FOUND"));
        mvc.perform(post("/api/v1/scheduled-tasks/" + taskId + "/runs").header(AUTH, bearer(bob))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scheduledFor":"2026-12-16T14:00:00+08:00"}
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SCHEDULED_TASK_NOT_FOUND"));
        mvc.perform(post("/api/v1/scheduled-tasks/" + otherTask + "/runs").header(AUTH, bearer(bob))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scheduledFor":"%s"}
                                """.formatted(SCHEDULED_FOR)))
                .andExpect(status().isOk());
    }

    @Test
    void cancelTransitionsAndIllegalTransitions() throws Exception {
        UserEntity alice = createUser("alice");
        UUID taskId = createTask(alice);

        UUID pendingRun = createRun(alice, taskId, SCHEDULED_FOR);
        mvc.perform(post("/api/v1/task-runs/" + pendingRun + "/cancel").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELED"))
                .andExpect(jsonPath("$.data.finishedAt").exists());
        mvc.perform(post("/api/v1/task-runs/" + pendingRun + "/cancel").header(AUTH, bearer(alice)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RUN_STATE_TRANSITION_INVALID"));

        UUID runningRun = createRun(alice, taskId, "2026-12-16T13:00:00+08:00");
        taskRunService.startRun(runningRun, "worker-1", OffsetDateTime.now().plusMinutes(5));
        mvc.perform(get("/api/v1/task-runs/" + runningRun).header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RUNNING"))
                .andExpect(jsonPath("$.data.workerId").value("worker-1"))
                .andExpect(jsonPath("$.data.startedAt").exists());
        BusinessException repeatedStart = assertThrows(BusinessException.class,
                () -> taskRunService.startRun(runningRun, "worker-2", OffsetDateTime.now().plusMinutes(5)));
        assertEquals(ErrorCode.RUN_STATE_TRANSITION_INVALID, repeatedStart.getErrorCode());
        mvc.perform(post("/api/v1/task-runs/" + runningRun + "/cancel").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELED"));

        UUID succeededRun = createRun(alice, taskId, "2026-12-16T14:00:00+08:00");
        taskRunService.startRun(succeededRun, "worker-1", OffsetDateTime.now().plusMinutes(5));
        taskRunService.finishRun(succeededRun, "SUCCEEDED");
        mvc.perform(get("/api/v1/task-runs/" + succeededRun).header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.finishedAt").exists());
        mvc.perform(post("/api/v1/task-runs/" + succeededRun + "/cancel").header(AUTH, bearer(alice)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RUN_STATE_TRANSITION_INVALID"));
        BusinessException repeatedFinish = assertThrows(BusinessException.class,
                () -> taskRunService.finishRun(succeededRun, "FAILED"));
        assertEquals(ErrorCode.RUN_STATE_TRANSITION_INVALID, repeatedFinish.getErrorCode());
        assertThrows(BusinessException.class, () -> taskRunService.timeoutRun(succeededRun));

        UUID timedOutRun = createRun(alice, taskId, "2026-12-16T15:00:00+08:00");
        taskRunService.startRun(timedOutRun, "worker-1", OffsetDateTime.now().plusMinutes(5));
        taskRunService.timeoutRun(timedOutRun);
        mvc.perform(get("/api/v1/task-runs/" + timedOutRun).header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("TIMEOUT"));
        mvc.perform(post("/api/v1/task-runs/" + timedOutRun + "/cancel").header(AUTH, bearer(alice)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RUN_STATE_TRANSITION_INVALID"));
    }

    @Test
    void runDetailStepsLogsIncrementalQueryAndSseSkeleton() throws Exception {
        UserEntity alice = createUser("alice");
        UUID taskId = createTask(alice);
        UUID runId = createRun(alice, taskId, SCHEDULED_FOR);

        jdbc.update("""
                INSERT INTO task_run_steps (id, run_id, step_no, name, status)
                VALUES (?, ?, 1, 'login', 'SUCCEEDED')
                """, UUID.randomUUID(), runId);
        jdbc.update("""
                INSERT INTO task_run_steps (id, run_id, step_no, name, status, checkpoint)
                VALUES (?, ?, 2, 'fetch', 'UNKNOWN', '{"cursor":"abc"}'::jsonb)
                """, UUID.randomUUID(), runId);
        for (int seq = 1; seq <= 3; seq++) {
            jdbc.update("""
                    INSERT INTO task_logs (run_id, seq, level, message)
                    VALUES (?, ?, 'INFO', ?)
                    """, runId, seq, "log-line-" + seq);
        }

        mvc.perform(get("/api/v1/task-runs/" + runId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.steps.length()").value(2))
                .andExpect(jsonPath("$.data.steps[0].stepNo").value(1))
                .andExpect(jsonPath("$.data.steps[1].name").value("fetch"))
                .andExpect(jsonPath("$.data.steps[1].status").value("UNKNOWN"))
                .andExpect(jsonPath("$.data.steps[1].checkpoint.cursor").value("abc"));

        mvc.perform(get("/api/v1/task-runs/" + runId + "/logs")
                        .param("afterSeq", "1").param("limit", "10").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].seq").value(2))
                .andExpect(jsonPath("$.data[1].message").value("log-line-3"));
        mvc.perform(get("/api/v1/task-runs/" + runId + "/logs")
                        .param("afterSeq", "3").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get("/api/v1/task-runs/" + runId + "/logs").param("limit", "1000")
                        .header(AUTH, bearer(alice)))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/api/v1/task-runs/" + runId + "/logs").param("afterSeq", "-1")
                        .header(AUTH, bearer(alice)))
                .andExpect(status().isUnprocessableEntity());

        // Phase 5 P5-4：SSE 已实装为 text/event-stream 流式响应（完整流式/重连断言见 TaskRunSseIntegrationTest）
        mvc.perform(get("/api/v1/task-runs/" + runId + "/events")
                        .header(AUTH, bearer(alice))
                        .header("Last-Event-ID", "1"))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted());
        mvc.perform(get("/api/v1/task-runs/" + runId + "/events")
                        .header(AUTH, bearer(alice))
                        .header("Last-Event-ID", "not-a-number"))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void batchIsOneShotOwnedAndRunsOrderedActions() throws Exception {
        var owner = createUser("batch");
        var other = createUser("other");
        var token = insertToken(owner);
        String path = "/api/v1/task-runs/batch";
        String payload = """
                {"requestId":"%s","targetTokenIds":["%s","%s"],"actions":[
                  {"action":"role_sync","params":{}},{"action":"open_box","params":{"number":3}}]}
                """.formatted(UUID.randomUUID(), token, token);
        mvc.perform(post(path).header(AUTH, bearer(other)).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden());
        mvc.perform(post(path).header(AUTH, bearer(owner)).contentType(MediaType.APPLICATION_JSON)
                        .content(payload.replace("role_sync", "unknown")))
                .andExpect(status().isUnprocessableEntity());
        var result = mvc.perform(post(path).header(AUTH, bearer(owner)).contentType(MediaType.APPLICATION_JSON)
                        .content(payload)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING")).andReturn();
        String id = mapper.readTree(result.getResponse().getContentAsString()).get("data").get("id").asString();
        String base = "/api/v1/task-runs/" + id;
        mvc.perform(post(path).header(AUTH, bearer(owner)).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isConflict());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM scheduled_tasks", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM task_templates", Integer.class));
        mvc.perform(get(path).header(AUTH, bearer(other))).andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get(path).header(AUTH, bearer(owner))).andExpect(jsonPath("$.data.total").value(1));
        mvc.perform(get(base + "/logs").header(AUTH, bearer(other))).andExpect(status().isNotFound());
        mvc.perform(post(base + "/cancel").header(AUTH, bearer(other))).andExpect(status().isNotFound());
        // 单次执行模式不得领取早已到期的定时任务。
        var scheduled = createRun(owner, createTask(owner), "2020-01-01T00:00:00Z");
        when(executor.execute(any(), any())).thenReturn("ok");
        assertTrue(worker.runOnce("batch-test"));
        assertFalse(worker.runOnce("batch-test"));
        assertEquals("PENDING", taskRunService.getRun(owner.getId(), scheduled).status());
        var order = inOrder(executor);
        order.verify(executor).execute(argThat(c -> c.targetTokenIds().equals(List.of(token))
                        && c.userId().equals(owner.getId())), argThat(s -> "role_sync".equals(s.action())));
        order.verify(executor).execute(any(), argThat(s -> "open_box".equals(s.action())
                && "game_action".equals(s.type()) && s.params().get("number").equals(3)));
        mvc.perform(get(base).header(AUTH, bearer(owner))).andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.steps.length()").value(2));
        mvc.perform(get(base + "/logs").header(AUTH, bearer(owner))).andExpect(jsonPath("$.data[0].seq").value(1));
        jdbc.update("UPDATE game_tokens SET status = 'REVOKED' WHERE id = ?", token);
        mvc.perform(post(path).header(AUTH, bearer(owner)).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isNotFound());
    }

    @Test
    void batchSeparatesAccountsAndDoesNotReplayAnUncertainWrite() throws Exception {
        var owner = createUser("batch");
        var first = insertToken(owner);
        var second = insertToken(owner);
        String payload = """
                {"requestId":"%s","targetTokenIds":["%s","%s"],"actions":[
                  {"action":"study_quiz","params":{}},{"action":"camp_claim","params":{}}]}
                """.formatted(UUID.randomUUID(), first, second);
        var response = mvc.perform(post("/api/v1/task-runs/batch").header(AUTH, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk()).andReturn();
        String id = mapper.readTree(response.getResponse().getContentAsString()).get("data").get("id").asString();
        when(executor.execute(any(), any())).thenThrow(new com.xyzw.helper.task.StepUnknownResultException("unknown"))
                .thenReturn("ok").thenReturn("ok");
        assertTrue(worker.runOnce("mock-batch"));
        verify(executor, times(3)).execute(any(), any());
        mvc.perform(get("/api/v1/task-runs/" + id).header(AUTH, bearer(owner)))
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.steps[0].checkpoint.accounts[0].status").value("UNKNOWN"))
                .andExpect(jsonPath("$.data.steps[1].checkpoint.accounts[0].status").value("NOT_RUN"))
                .andExpect(jsonPath("$.data.steps[1].checkpoint.accounts[1].status").value("SUCCEEDED"));
    }

    @Test
    void manualActionsAreNotSchedulableAndMigrationStartsPaused() throws Exception {
        var owner = createUser("owner");
        var token = insertToken(owner);
        String payload = """
                {"name":"bundle","kind":"batch_daily","config":{"steps":[
                  {"type":"game_action","action":"study_quiz","params":{}}]}}
                """;
        mvc.perform(post("/api/v1/task-templates").header(AUTH, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON).content(payload.replace("study_quiz","legacy_gift")))
                .andExpect(status().isUnprocessableEntity());
        var template = mvc.perform(post("/api/v1/task-templates").header(AUTH, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON).content(payload)).andExpect(status().isOk()).andReturn();
        String templateId = mapper.readTree(template.getResponse().getContentAsString()).get("data").get("id").asString();
        mvc.perform(post("/api/v1/scheduled-tasks").header(AUTH, bearer(owner)).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"templateId":"%s","cron":"0 0 12 * * *","targetTokenIds":["%s"],"startPaused":true}
                        """.formatted(templateId, token)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PAUSED"));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM scheduled_task_runs", Integer.class));
    }

    @Test
    void threeUserStatesAndCrossUserBatchIsolation() throws Exception {
        var normal = createUser("normal_u");
        var peer = createUser("peer_u");
        var admin = createUser("admin_u");
        var token = insertToken(normal);
        String adminBearer = "Bearer " + jwtTokenProvider.issue(admin.getId(), RefreshToken.generate().sid(),
                0L, List.of("ROLE_USER", "ROLE_ADMIN"));

        // 1) 未登录：所有受保护接口统一 401
        mvc.perform(get("/api/v1/task-runs/batch")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/game-tokens")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/audit-logs")).andExpect(status().isUnauthorized());

        // 2) 普通用户：可访问助手批量接口，禁止访问管理员审计与会话管控接口
        mvc.perform(get("/api/v1/task-runs/batch").header(AUTH, bearer(normal))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/audit-logs").header(AUTH, bearer(normal))).andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/admin/users/" + peer.getId() + "/sessions").header(AUTH, bearer(normal)))
                .andExpect(status().isForbidden());

        // 3) 管理员：可访问审计日志与会话管控接口（对单独目标踢人，不影响 peer 后续跨用户隔离断言）
        var kickedTarget = createUser("kicked_u");
        mvc.perform(get("/api/v1/admin/audit-logs").header(AUTH, adminBearer)).andExpect(status().isOk());
        mvc.perform(delete("/api/v1/admin/users/" + kickedTarget.getId() + "/sessions").header(AUTH, adminBearer))
                .andExpect(status().isOk());

        // 4) 跨用户批量任务隔离：peer 无法查看、订阅 SSE、读取日志或取消 normal 的批量 Run
        String requestId = UUID.randomUUID().toString();
        String payload = """
                {"requestId":"%s","targetTokenIds":["%s"],"actions":[{"action":"role_sync","params":{}}]}
                """.formatted(requestId, token);
        var created = mvc.perform(post("/api/v1/task-runs/batch")
                        .header(AUTH, bearer(normal))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andReturn();
        String runId = mapper.readTree(created.getResponse().getContentAsString()).get("data").get("id").asString();

        // 重复提交保护：相同 requestId 返回 409 且不产生第二条记录
        mvc.perform(post("/api/v1/task-runs/batch")
                        .header(AUTH, bearer(normal))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BATCH_RUN_DUPLICATE"));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM scheduled_task_runs WHERE batch_user_id = ?",
                Integer.class, normal.getId()));

        mvc.perform(get("/api/v1/task-runs/batch").header(AUTH, bearer(peer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get("/api/v1/task-runs/" + runId).header(AUTH, bearer(peer)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TASK_RUN_NOT_FOUND"));
        mvc.perform(get("/api/v1/task-runs/" + runId + "/logs").header(AUTH, bearer(peer)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TASK_RUN_NOT_FOUND"));
        mvc.perform(get("/api/v1/task-runs/" + runId + "/events").header(AUTH, bearer(peer)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TASK_RUN_NOT_FOUND"));
        mvc.perform(post("/api/v1/task-runs/" + runId + "/cancel").header(AUTH, bearer(peer)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TASK_RUN_NOT_FOUND"));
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

    private UUID insertToken(UserEntity user) {
        UUID tokenId = UUID.randomUUID();
        String fingerprint = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "");
        jdbc.update("""
                INSERT INTO game_tokens (id, user_id, platform, account_name, credential,
                                         credential_fingerprint, masked_hint, status)
                VALUES (?, ?, 'wechat', 'acct', decode('0102', 'hex'), ?, 'abc****xyz', 'ACTIVE')
                """, tokenId, user.getId(), fingerprint);
        return tokenId;
    }

    private UUID createTask(UserEntity user) throws Exception {
        MvcResult templateResult = mvc.perform(post("/api/v1/task-templates").header(AUTH, bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"tpl","kind":"k","config":{}}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        UUID templateId = UUID.fromString(mapper.readTree(templateResult.getResponse().getContentAsString())
                .get("data").get("id").asString());
        UUID tokenId = insertToken(user);
        MvcResult taskResult = mvc.perform(post("/api/v1/scheduled-tasks").header(AUTH, bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"templateId":"%s","cron":"0 0 12 * * *","targetTokenIds":["%s"]}
                                """.formatted(templateId, tokenId)))
                .andExpect(status().isOk())
                .andReturn();
        return UUID.fromString(mapper.readTree(taskResult.getResponse().getContentAsString())
                .get("data").get("id").asString());
    }

    private UUID createRun(UserEntity user, UUID taskId, String scheduledFor) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/scheduled-tasks/" + taskId + "/runs")
                        .header(AUTH, bearer(user)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scheduledFor":"%s"}
                                """.formatted(scheduledFor)))
                .andExpect(status().isOk())
                .andReturn();
        return UUID.fromString(mapper.readTree(result.getResponse().getContentAsString())
                .get("data").get("id").asString());
    }
}
