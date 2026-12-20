package com.xyzw.helper.web;

import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.model.entity.UserEntity;
import com.xyzw.helper.security.JwtTokenProvider;
import com.xyzw.helper.security.RefreshToken;
import org.flywaydb.core.Flyway;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** T6 任务域集成测试：V6 迁移、模板 CRUD、计划任务 CRUD/启停、cron 校验、跨用户目标绑定。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class TaskDomainIntegrationTest {

    private static final String AUTH = "Authorization";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired UserMapper users;
    @Autowired JwtTokenProvider jwtTokenProvider;
    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;

    private final JsonMapper mapper = JsonMapper.builder().build();

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE users CASCADE");
    }

    @Test
    void migrationCreatesTaskDomainTablesAndConstraints() throws Exception {
        assertEquals(0, flyway.migrate().migrationsExecuted);
        assertEquals(6, jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success AND version IN ('1','2','3','4','5','6')",
                Integer.class));
        for (String table : List.of("task_templates", "scheduled_tasks", "scheduled_task_targets",
                "scheduled_task_runs", "task_run_steps", "task_logs")) {
            assertEquals(1, jdbc.queryForObject(
                    "SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_name=?",
                    Integer.class, table), table);
        }
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM pg_indexes WHERE schemaname='public' AND indexname='idx_runs_claim'",
                Integer.class));
        // CHECK 约束拒绝非法状态
        UserEntity alice = createUser("alice");
        UUID templateId = createTemplate(alice, "t", "k", "{}");
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> jdbc.update("""
                INSERT INTO scheduled_tasks (id, user_id, template_id, cron, status)
                VALUES (?, ?, ?, '0 0 12 * * *', 'BROKEN')
                """, UUID.randomUUID(), alice.getId(), templateId));
    }

    @Test
    void templateCrudAndDeleteRestrictedWhileReferenced() throws Exception {
        UserEntity alice = createUser("alice");
        UUID tokenId = insertToken(alice);

        MvcResult created = mvc.perform(post("/api/v1/task-templates").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"日常","kind":"sign_in","config":{"days":1}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("日常"))
                .andExpect(jsonPath("$.data.config.days").value(1))
                .andExpect(jsonPath("$.data.createdAt", notNullValue()))
                .andExpect(jsonPath("$.data.updatedAt", notNullValue()))
                .andReturn();
        UUID templateId = UUID.fromString(mapper.readTree(created.getResponse().getContentAsString())
                .get("data").get("id").asString());

        mvc.perform(get("/api/v1/task-templates").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
        mvc.perform(put("/api/v1/task-templates/" + templateId).header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"日常2","kind":"sign_in","config":{"days":2}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("日常2"))
                .andExpect(jsonPath("$.data.config.days").value(2));

        UUID taskId = createScheduled(alice, templateId, "0 0 12 * * *", List.of(tokenId));

        mvc.perform(delete("/api/v1/task-templates/" + templateId).header(AUTH, bearer(alice)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TASK_TEMPLATE_IN_USE"));

        mvc.perform(delete("/api/v1/scheduled-tasks/" + taskId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/v1/task-templates/" + templateId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/task-templates").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void invalidCronAndTargetOwnershipRejected() throws Exception {
        UserEntity alice = createUser("alice");
        UserEntity bob = createUser("bob");
        UUID aliceToken = insertToken(alice);
        UUID bobToken = insertToken(bob);
        UUID aliceTemplate = createTemplate(alice, "alice-tpl", "k", "{}");
        UUID bobTemplate = createTemplate(bob, "bob-tpl", "k", "{}");

        mvc.perform(post("/api/v1/scheduled-tasks").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(taskBody(aliceTemplate, "not a cron", List.of(aliceToken))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v1/scheduled-tasks").header(AUTH, bearer(bob))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(taskBody(bobTemplate, "0 0 12 * * *", List.of(aliceToken))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN_OWNER"));

        mvc.perform(post("/api/v1/scheduled-tasks").header(AUTH, bearer(bob))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(taskBody(aliceTemplate, "0 0 12 * * *", List.of(bobToken))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TASK_TEMPLATE_NOT_FOUND"));

        mvc.perform(post("/api/v1/scheduled-tasks").header(AUTH, bearer(bob))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(taskBody(bobTemplate, "0 0 12 * * *", List.of(UUID.randomUUID()))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TOKEN_NOT_FOUND"));
    }

    @Test
    void scheduledTaskLifecycleIdorAndTargetReplace() throws Exception {
        UserEntity alice = createUser("alice");
        UserEntity bob = createUser("bob");
        UUID token1 = insertToken(alice);
        UUID token2 = insertToken(alice);
        UUID templateId = createTemplate(alice, "tpl", "k", "{}");

        UUID taskId = createScheduled(alice, templateId, "0 0 12 * * *", List.of(token1, token2));
        mvc.perform(get("/api/v1/scheduled-tasks").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].status").value("ENABLED"))
                .andExpect(jsonPath("$.data[0].targetTokenIds.length()").value(2));
        mvc.perform(get("/api/v1/scheduled-tasks").header(AUTH, bearer(bob)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        String taskPath = "/api/v1/scheduled-tasks/" + taskId;
        mvc.perform(put(taskPath).header(AUTH, bearer(bob)).contentType(MediaType.APPLICATION_JSON)
                        .content(taskBody(templateId, "0 0 12 * * *", List.of(token1))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SCHEDULED_TASK_NOT_FOUND"));
        mvc.perform(delete(taskPath).header(AUTH, bearer(bob)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SCHEDULED_TASK_NOT_FOUND"));
        mvc.perform(post(taskPath + "/pause").header(AUTH, bearer(bob)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SCHEDULED_TASK_NOT_FOUND"));
        mvc.perform(post(taskPath + "/resume").header(AUTH, bearer(bob)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SCHEDULED_TASK_NOT_FOUND"));

        mvc.perform(post(taskPath + "/pause").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAUSED"));
        mvc.perform(post(taskPath + "/pause").header(AUTH, bearer(alice)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TASK_STATE_TRANSITION_INVALID"));
        mvc.perform(post(taskPath + "/resume").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ENABLED"));
        mvc.perform(post(taskPath + "/resume").header(AUTH, bearer(alice)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TASK_STATE_TRANSITION_INVALID"));

        mvc.perform(put(taskPath).header(AUTH, bearer(alice)).contentType(MediaType.APPLICATION_JSON)
                        .content(taskBody(templateId, "0 30 8 * * *", List.of(token2))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cron").value("0 30 8 * * *"))
                .andExpect(jsonPath("$.data.targetTokenIds.length()").value(1))
                .andExpect(jsonPath("$.data.targetTokenIds[0]").value(token2.toString()));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM scheduled_task_targets WHERE task_id = ?", Integer.class, taskId));

        mvc.perform(delete(taskPath).header(AUTH, bearer(alice)))
                .andExpect(status().isOk());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM scheduled_task_targets", Integer.class));
        assertEquals("ARCHIVED", jdbc.queryForObject(
                "SELECT status FROM scheduled_tasks WHERE id = ?", String.class, taskId));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM scheduled_tasks WHERE id = ?", Integer.class, taskId));
        mvc.perform(get("/api/v1/scheduled-tasks").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void deletingScheduleArchivesItAndPreservesRunHistoryAndTemplateLabel() throws Exception {
        UserEntity alice = createUser("alice-history");
        UUID tokenId = insertToken(alice);
        UUID templateId = createTemplate(alice, "历史模板", "mock", "{\"steps\":[]}");
        UUID taskId = createScheduled(alice, templateId, "0 0 3 1 1 *", List.of(tokenId));

        MvcResult createdRun = mvc.perform(post("/api/v1/scheduled-tasks/" + taskId + "/runs")
                        .header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduledFor\":\"2026-12-20T10:00:00Z\"}"))
                .andExpect(status().isOk())
                .andReturn();
        UUID runId = UUID.fromString(mapper.readTree(createdRun.getResponse().getContentAsString())
                .get("data").get("id").asString());
        jdbc.update("""
                UPDATE scheduled_task_runs
                SET status = 'SUCCEEDED', worker_id = 'it-worker', lease_owner = 'it-worker',
                    started_at = now(), finished_at = now()
                WHERE id = ?
                """, runId);
        jdbc.update("""
                INSERT INTO task_run_steps (id, run_id, step_no, name, status)
                VALUES (?, ?, 1, 'history-step', 'SUCCEEDED')
                """, UUID.randomUUID(), runId);
        jdbc.update("INSERT INTO task_logs (run_id, seq, level, message) VALUES (?, 1, 'INFO', 'history log')",
                runId);

        mvc.perform(delete("/api/v1/scheduled-tasks/" + taskId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk());

        // 物理行仍在但标记归档，Run/步骤/日志全部保留。
        assertEquals("ARCHIVED", jdbc.queryForObject(
                "SELECT status FROM scheduled_tasks WHERE id = ?", String.class, taskId));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM scheduled_task_runs WHERE id = ?", Integer.class, runId));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM task_run_steps WHERE run_id = ?", Integer.class, runId));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM task_logs WHERE run_id = ?", Integer.class, runId));

        mvc.perform(get("/api/v1/scheduled-tasks").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get("/api/v1/scheduled-tasks").param("includeArchived", "true")
                        .header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(taskId.toString()))
                .andExpect(jsonPath("$.data[0].status").value("ARCHIVED"));

        mvc.perform(get("/api/v1/task-runs").param("taskId", taskId.toString())
                        .header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(runId.toString()));
        mvc.perform(get("/api/v1/task-runs/" + runId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.steps.length()").value(1))
                .andExpect(jsonPath("$.data.steps[0].name").value("history-step"));

        // 已删除计划不能继续编辑、触发或重复删除。
        mvc.perform(post("/api/v1/scheduled-tasks/" + taskId + "/runs").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduledFor\":\"2026-12-20T10:05:00Z\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SCHEDULED_TASK_NOT_FOUND"));
        mvc.perform(delete("/api/v1/scheduled-tasks/" + taskId).header(AUTH, bearer(alice)))
                .andExpect(status().isNotFound());

        // 模板随后可软删除；历史 Run 仍可读，默认列表隐藏归档模板。
        mvc.perform(delete("/api/v1/task-templates/" + templateId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM task_templates WHERE id = ? AND deleted_at IS NOT NULL",
                Integer.class, templateId));
        mvc.perform(get("/api/v1/task-templates").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get("/api/v1/task-templates").param("includeDeleted", "true")
                        .header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].name").value("历史模板"));
        mvc.perform(get("/api/v1/task-runs/" + runId).header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(runId.toString()));
    }

    @Test
    void templateConfigSizeLimitAllows64KbAndRejectsOverLimitWithoutEcho() throws Exception {
        UserEntity alice = createUser("alice");
        String exactConfig = "{\"d\":\"" + "x".repeat(64 * 1024 - 8) + "\"}";
        mvc.perform(post("/api/v1/task-templates").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"max-ok\",\"kind\":\"sign_in\",\"config\":" + exactConfig + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.createdAt", notNullValue()))
                .andExpect(jsonPath("$.data.updatedAt", notNullValue()));

        String sentinel = "TEMPLATE-SECRET-SENTINEL";
        int pad = 64 * 1024 - 8 + 1 - sentinel.length();
        String overConfig = "{\"d\":\"" + sentinel + "y".repeat(pad) + "\"}";
        mvc.perform(post("/api/v1/task-templates").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"too-large\",\"kind\":\"sign_in\",\"config\":" + overConfig + "}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(content().string(not(containsString(sentinel))));
    }

    @Test
    void revokedTargetTokenIsFilteredFromListAndPauseAndTaskCanBeSavedWithRemainingTargets() throws Exception {
        UserEntity alice = createUser("alice");
        UUID keptToken = insertToken(alice);
        UUID revokedToken = insertToken(alice);
        UUID templateId = createTemplate(alice, "tpl-r6", "k", "{}");

        // R7: create 返回非空 createdAt / updatedAt
        MvcResult created = mvc.perform(post("/api/v1/scheduled-tasks").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(taskBody(templateId, "0 0 12 * * *", List.of(keptToken, revokedToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.createdAt", notNullValue()))
                .andExpect(jsonPath("$.data.updatedAt", notNullValue()))
                .andReturn();
        UUID taskId = UUID.fromString(mapper.readTree(created.getResponse().getContentAsString())
                .get("data").get("id").asString());

        // 软删目标 token
        jdbc.update("UPDATE game_tokens SET status = 'REVOKED' WHERE id = ?", revokedToken);

        // R6: list 与 pause 均不返回已软删 token
        mvc.perform(get("/api/v1/scheduled-tasks").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].targetTokenIds.length()").value(1))
                .andExpect(jsonPath("$.data[0].targetTokenIds[0]").value(keptToken.toString()));

        mvc.perform(post("/api/v1/scheduled-tasks/" + taskId + "/pause").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAUSED"))
                .andExpect(jsonPath("$.data.targetTokenIds.length()").value(1))
                .andExpect(jsonPath("$.data.targetTokenIds[0]").value(keptToken.toString()));

        // 使用列表返回的剩余目标可直接保存更新
        mvc.perform(put("/api/v1/scheduled-tasks/" + taskId).header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(taskBody(templateId, "0 15 9 * * *", List.of(keptToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cron").value("0 15 9 * * *"))
                .andExpect(jsonPath("$.data.targetTokenIds.length()").value(1))
                .andExpect(jsonPath("$.data.targetTokenIds[0]").value(keptToken.toString()));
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

    private UUID createTemplate(UserEntity user, String name, String kind, String configJson) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/task-templates").header(AUTH, bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"%s","kind":"%s","config":%s}
                                """.formatted(name, kind, configJson)))
                .andExpect(status().isOk())
                .andReturn();
        return UUID.fromString(mapper.readTree(result.getResponse().getContentAsString())
                .get("data").get("id").asString());
    }

    private static String taskBody(UUID templateId, String cron, List<UUID> tokenIds) {
        String targets = tokenIds.stream().map(id -> "\"" + id + "\"")
                .collect(java.util.stream.Collectors.joining(","));
        return """
                {"templateId":"%s","cron":"%s","targetTokenIds":[%s]}
                """.formatted(templateId, cron, targets);
    }

    private UUID createScheduled(UserEntity user, UUID templateId, String cron, List<UUID> tokenIds)
            throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/scheduled-tasks").header(AUTH, bearer(user))
                        .contentType(MediaType.APPLICATION_JSON).content(taskBody(templateId, cron, tokenIds)))
                .andExpect(status().isOk())
                .andReturn();
        return UUID.fromString(mapper.readTree(result.getResponse().getContentAsString())
                .get("data").get("id").asString());
    }
}
