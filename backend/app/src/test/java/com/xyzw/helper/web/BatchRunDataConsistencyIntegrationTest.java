package com.xyzw.helper.web;

import com.xyzw.helper.mapper.GameTokenMapper;
import com.xyzw.helper.mapper.ScheduledTaskRunMapper;
import com.xyzw.helper.mapper.TaskRunStepMapper;
import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.model.entity.UserEntity;
import com.xyzw.helper.notification.NotificationEventService;
import com.xyzw.helper.security.JwtTokenProvider;
import com.xyzw.helper.security.RefreshToken;
import com.xyzw.helper.security.TokenCipher;
import com.xyzw.helper.service.DashboardService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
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
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T03 数据一致性集成测试：
 * 1. 即时批量 Run（task_id IS NULL）在 Dashboard 概览的统计、趋势、最近记录、UNKNOWN 计数中完整可见且跨用户隔离；
 * 2. 即时批量 Run 出现 FAILED / UNKNOWN 时按 batch_user_id 正确入队归属 Webhook，不含明文 tokenId；
 * 3. Flyway V9 -> V10 (notifications) -> V11 (soft delete) -> V12 (batch_runs) 顺序升级保留存量数据。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class BatchRunDataConsistencyIntegrationTest {

    private static final String AUTH = "Authorization";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8.2-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserMapper userMapper;
    @Autowired GameTokenMapper tokenMapper;
    @Autowired ScheduledTaskRunMapper runMapper;
    @Autowired TaskRunStepMapper stepMapper;
    @Autowired TokenCipher tokenCipher;
    @Autowired JwtTokenProvider jwtTokenProvider;
    @Autowired JdbcTemplate jdbc;
    @Autowired DashboardService dashboardService;
    @Autowired NotificationEventService notificationEventService;

    @Test
    void batchRunsAreVisibleInDashboardOverviewAndTriggerOwnerWebhookOnly() throws Exception {
        UserEntity alice = createUser("t03_alice_" + UUID.randomUUID().toString().substring(0, 8));
        UserEntity bob = createUser("t03_bob_" + UUID.randomUUID().toString().substring(0, 8));
        UUID aliceToken = insertActiveToken(alice, "爱丽丝主号");
        UUID bobToken = insertActiveToken(bob, "鲍勃主号");

        UUID aliceEndpointId = insertEnabledEndpoint(alice.getId(), "Alice-Alert");
        UUID bobEndpointId = insertEnabledEndpoint(bob.getId(), "Bob-Alert");

        // 1) SUCCEEDED batch run (multi-action)
        UUID succeededRun = createBatchRun(alice, List.of(aliceToken), List.of(
                Map.of("action", "role_sync", "params", Map.of()),
                Map.of("action", "claim_mail", "params", Map.of())
        ));
        markRunTerminal(succeededRun, "SUCCEEDED");
        UUID stepOk = UUID.randomUUID();
        stepMapper.insertStepIfAbsent(stepOk, succeededRun, 1, "role_sync");
        stepMapper.updateStatusAndCheckpoint(stepOk, "SUCCEEDED",
                mapper.writeValueAsString(Map.of("action", "role_sync",
                        "accounts", List.of(Map.of("tokenId", aliceToken.toString(), "status", "SUCCEEDED")))));

        // 2) FAILED batch run (single-action)
        UUID failedRun = createBatchRun(alice, List.of(aliceToken), List.of(
                Map.of("action", "bottle_collect", "params", Map.of())
        ));
        markRunTerminal(failedRun, "FAILED");
        UUID stepFailed = UUID.randomUUID();
        stepMapper.insertStepIfAbsent(stepFailed, failedRun, 1, "bottle_collect");
        stepMapper.updateStatusAndCheckpoint(stepFailed, "FAILED",
                mapper.writeValueAsString(Map.of("action", "bottle_collect",
                        "accounts", List.of(Map.of("tokenId", aliceToken.toString(), "status", "FAILED")))));

        // 3) UNKNOWN step inside FAILED batch run (single-action)
        UUID unknownRun = createBatchRun(alice, List.of(aliceToken), List.of(
                Map.of("action", "study_quiz", "params", Map.of("claimRewards", false))
        ));
        markRunTerminal(unknownRun, "FAILED");
        UUID stepUnknown = UUID.randomUUID();
        stepMapper.insertStepIfAbsent(stepUnknown, unknownRun, 1, "study_quiz");
        stepMapper.updateStatusAndCheckpoint(stepUnknown, "UNKNOWN",
                mapper.writeValueAsString(Map.of("action", "study_quiz",
                        "accounts", List.of(Map.of("tokenId", aliceToken.toString(), "status", "UNKNOWN")))));

        // Trigger notifications as Worker does
        notificationEventService.enqueueRunFailed(failedRun);
        notificationEventService.enqueueStepUnknown(unknownRun, 1, "study_quiz");
        notificationEventService.enqueueRunFailed(unknownRun);

        // Verify Dashboard overview for Alice includes all 3 batch runs
        MvcResult aliceOverviewRes = mvc.perform(get("/api/v1/dashboard/overview").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.last24Hours.total").value(3))
                .andExpect(jsonPath("$.data.last24Hours.succeeded").value(1))
                .andExpect(jsonPath("$.data.last24Hours.failed").value(2))
                .andExpect(jsonPath("$.data.unknownSteps").value(1))
                .andExpect(jsonPath("$.data.unknownRuns").value(1))
                .andExpect(jsonPath("$.data.recentRuns.length()").value(3))
                .andReturn();

        JsonNode recentRuns = mapper.readTree(aliceOverviewRes.getResponse().getContentAsString())
                .at("/data/recentRuns");
        boolean sawMultiBatch = false;
        boolean sawUnknownBatch = false;
        for (JsonNode r : recentRuns) {
            assertTrue(r.get("taskId").isNull(), "批量 Run 的 taskId 应为 null");
            String runId = r.get("id").asString();
            if (succeededRun.toString().equals(runId)) {
                sawMultiBatch = true;
                assertEquals("批量日常（2项）", r.get("templateName").asString());
                assertEquals("batch_daily", r.get("templateKind").asString());
                assertEquals(0, r.get("unknownStepCount").asInt());
            } else if (unknownRun.toString().equals(runId)) {
                sawUnknownBatch = true;
                assertEquals("批量日常（1项）", r.get("templateName").asString());
                assertEquals("study_quiz", r.get("templateKind").asString());
                assertEquals(1, r.get("unknownStepCount").asInt());
            }
        }
        assertTrue(sawMultiBatch, "Dashboard recentRuns 应包含多动作成功批量 Run");
        assertTrue(sawUnknownBatch, "Dashboard recentRuns 应包含 UNKNOWN 批量 Run");

        // Verify Bob cannot see any of Alice's batch runs in Dashboard
        mvc.perform(get("/api/v1/dashboard/overview").header(AUTH, bearer(bob)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.last24Hours.total").value(0))
                .andExpect(jsonPath("$.data.unknownSteps").value(0))
                .andExpect(jsonPath("$.data.unknownRuns").value(0))
                .andExpect(jsonPath("$.data.recentRuns.length()").value(0));

        // Verify Webhook deliveries enqueued ONLY for Alice's endpoint (3 events), 0 for Bob
        Integer aliceDeliveries = jdbc.queryForObject(
                "SELECT count(*) FROM notification_deliveries WHERE endpoint_id = ?",
                Integer.class, aliceEndpointId);
        Integer bobDeliveries = jdbc.queryForObject(
                "SELECT count(*) FROM notification_deliveries WHERE endpoint_id = ?",
                Integer.class, bobEndpointId);
        assertEquals(3, aliceDeliveries, "应为 Alice 入队 2 条 TASK_RUN_FAILED + 1 条 STEP_UNKNOWN");
        assertEquals(0, bobDeliveries, "不得跨用户入队给 Bob");

        List<String> payloads = jdbc.queryForList(
                "SELECT payload::text FROM notification_deliveries WHERE endpoint_id = ?",
                String.class, aliceEndpointId);
        assertEquals(3, payloads.size());
        boolean sawUnknownEvent = false;
        boolean sawFailedBottleEvent = false;
        for (String payload : payloads) {
            JsonNode node = mapper.readTree(payload);
            String accountRef = node.path("accountRef").asString("");
            assertTrue(accountRef.startsWith("acct_"), "通知应包含脱敏 accountRef: " + payload);
            assertFalse(payload.contains(aliceToken.toString()), "通知不得泄露明文 tokenId");
            assertFalse(payload.contains(bobToken.toString()), "通知不得泄露他人 tokenId");
            assertFalse(payload.contains("爱丽丝主号"), "通知不得泄露账号显示名");
            if ("STEP_UNKNOWN".equals(node.path("event").asString(""))
                    && "study_quiz".equals(node.path("templateKind").asString(""))) {
                sawUnknownEvent = true;
            }
            if ("TASK_RUN_FAILED".equals(node.path("event").asString(""))
                    && "bottle_collect".equals(node.path("templateKind").asString(""))) {
                sawFailedBottleEvent = true;
            }
        }
        assertTrue(sawUnknownEvent, "应包含 study_quiz 的 STEP_UNKNOWN 通知");
        assertTrue(sawFailedBottleEvent, "应包含 bottle_collect 的 TASK_RUN_FAILED 通知");
    }

    @Test
    void flywayUpgradesCleanlyFromV9ThroughV10V11V12PreservingLegacyRows() {
        String schema = "upgrade_v9_to_v12";
        var adminDs = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var adminJdbc = new JdbcTemplate(adminDs);
        adminJdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        adminJdbc.execute("CREATE SCHEMA " + schema);
        String sep = POSTGRES.getJdbcUrl().contains("?") ? "&" : "?";
        var ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl() + sep + "currentSchema=" + schema,
                POSTGRES.getUsername(), POSTGRES.getPassword());

        // Step 1: Migrate to V9
        Flyway flywayV9 = Flyway.configure()
                .dataSource(ds)
                .schemas(schema)
                .locations("classpath:db/migration")
                .target("9")
                .load();
        assertEquals(8, flywayV9.migrate().migrationsExecuted, "V1,V2,V4..V9 共 8 个迁移");

        // Seed existing V9 rows
        var schemaJdbc = new JdbcTemplate(ds);
        UUID userId = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID legacyRunId = UUID.randomUUID();
        schemaJdbc.update("INSERT INTO users (id, username, password_hash, display_name) VALUES (?, 'v9_user', 'hash', 'V9 User')", userId);
        schemaJdbc.update("INSERT INTO task_templates (id, user_id, name, kind, config) VALUES (?, ?, '旧日常', 'daily_routine', '{}'::jsonb)", tplId, userId);
        schemaJdbc.update("INSERT INTO scheduled_tasks (id, user_id, template_id, cron, status) VALUES (?, ?, ?, '0 0 8 * * *', 'ENABLED')", taskId, userId, tplId);
        schemaJdbc.update("INSERT INTO scheduled_task_runs (id, task_id, scheduled_for, status) VALUES (?, ?, now(), 'SUCCEEDED')", legacyRunId, taskId);

        // Step 2: Upgrade from V9 -> V10 (notifications) -> V11 (soft delete) -> V12 (batch_runs) -> V13 (retention indexes)
        Flyway flywayLatest = Flyway.configure()
                .dataSource(ds)
                .schemas(schema)
                .locations("classpath:db/migration")
                .load();
        assertEquals(4, flywayLatest.migrate().migrationsExecuted, "应顺序执行 V10、V11、V12、V13 共 4 个增量迁移");

        // Verify V13 retention indexes exist
        String runsIdxDef = schemaJdbc.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE schemaname = ? AND indexname = 'idx_runs_retention'",
                String.class, schema);
        assertNotNull(runsIdxDef);
        assertTrue(runsIdxDef.contains("finished_at") && runsIdxDef.contains("SUCCEEDED"),
                "idx_runs_retention 应为终态部分索引: " + runsIdxDef);
        String auditIdxDef = schemaJdbc.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE schemaname = ? AND indexname = 'idx_audit_retention'",
                String.class, schema);
        assertNotNull(auditIdxDef);
        assertTrue(auditIdxDef.contains("created_at") && auditIdxDef.contains("id"),
                "idx_audit_retention 应包含 (created_at, id): " + auditIdxDef);

        // Verify legacy row preserved and V10/V11/V12 schema features active
        assertEquals(1, schemaJdbc.queryForObject(
                "SELECT count(*) FROM scheduled_task_runs WHERE id = ? AND task_id = ? AND batch_user_id IS NULL",
                Integer.class, legacyRunId, taskId));
        assertEquals(0, schemaJdbc.queryForObject(
                "SELECT count(*) FROM notification_endpoints", Integer.class));
        assertNull(schemaJdbc.queryForObject(
                "SELECT deleted_at FROM task_templates WHERE id = ?", OffsetDateTime.class, tplId));

        // Verify batch run with NULL task_id works after V12
        UUID batchRunId = UUID.randomUUID();
        UUID batchReqId = UUID.randomUUID();
        schemaJdbc.update("""
                INSERT INTO scheduled_task_runs (id, batch_user_id, batch_request_id, batch_config, scheduled_for, status)
                VALUES (?, ?, ?, '{"actions":[{"action":"role_sync","params":{}}]}'::jsonb, now(), 'PENDING')
                """, batchRunId, userId, batchReqId);
        assertEquals(2, schemaJdbc.queryForObject(
                "SELECT count(*) FROM scheduled_task_runs", Integer.class));
    }

    private UserEntity createUser(String username) {
        UserEntity u = new UserEntity();
        u.setId(UUID.randomUUID());
        u.setUsername(username);
        u.setPasswordHash("unused");
        u.setDisplayName(username);
        u.setStatus("ACTIVE");
        u.setAuthVersion(0L);
        jdbc.update("""
                INSERT INTO users (id, username, password_hash, display_name, status, auth_version)
                VALUES (?, ?, ?, ?, 'ACTIVE', 0)
                """, u.getId(), u.getUsername(), u.getPasswordHash(), u.getDisplayName());
        return u;
    }

    private UUID insertActiveToken(UserEntity owner, String accountName) {
        UUID tokenId = UUID.randomUUID();
        byte[] cipher = tokenCipher.encrypt(owner.getId(), tokenId, "credential",
                ("{\"token\":\"t03-secret-" + tokenId + "\"}").getBytes(StandardCharsets.UTF_8));
        String fp = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "");
        jdbc.update("""
                INSERT INTO game_tokens (id, user_id, platform, account_name, credential,
                                         credential_fingerprint, masked_hint, status)
                VALUES (?, ?, 'wechat', ?, ?, ?, 'ab****yz', 'ACTIVE')
                """, tokenId, owner.getId(), accountName, cipher, fp);
        return tokenId;
    }

    private UUID insertEnabledEndpoint(UUID userId, String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO notification_endpoints (id, user_id, kind, name, endpoint_ciphertext, enabled)
                VALUES (?, ?, 'WEBHOOK', ?, ?, true)
                """, id, userId, name, new byte[]{1, 2, 3, 4});
        return id;
    }

    private UUID createBatchRun(UserEntity owner, List<UUID> tokenIds, List<Map<String, Object>> actions) throws Exception {
        String payload = mapper.writeValueAsString(Map.of(
                "requestId", UUID.randomUUID().toString(),
                "targetTokenIds", tokenIds.stream().map(UUID::toString).toList(),
                "actions", actions
        ));
        MvcResult res = mvc.perform(post("/api/v1/task-runs/batch")
                        .header(AUTH, bearer(owner))
                        .contentType("application/json")
                        .content(payload))
                .andExpect(status().isOk())
                .andReturn();
        return UUID.fromString(mapper.readTree(res.getResponse().getContentAsString()).at("/data/id").asString());
    }

    private void markRunTerminal(UUID runId, String status) {
        jdbc.update("UPDATE scheduled_task_runs SET status = ?, started_at = now(), finished_at = now() WHERE id = ?",
                status, runId);
    }

    private String bearer(UserEntity user) {
        return "Bearer " + jwtTokenProvider.issue(user.getId(), RefreshToken.generate().sid(),
                0L, List.of("ROLE_USER"));
    }
}
