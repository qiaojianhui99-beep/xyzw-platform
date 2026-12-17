package com.xyzw.helper.web;

import com.xyzw.helper.mapper.UserMapper;
import com.xyzw.helper.model.entity.UserEntity;
import com.xyzw.helper.security.JwtTokenProvider;
import com.xyzw.helper.security.RefreshToken;
import com.xyzw.helper.service.UserStorageService;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** T8 user_storage 集成测试：If-Match 版本乐观锁、409 携带最新版、敏感键 422、跨用户隔离与并发。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class UserStorageIntegrationTest {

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
    @Autowired UserStorageService userStorageService;
    @Autowired JdbcTemplate jdbc;

    private final JsonMapper mapper = JsonMapper.builder().build();

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE users CASCADE");
    }

    @Test
    void putRequiresIfMatchAndUsesOptimisticVersioning() throws Exception {
        UserEntity alice = createUser("alice");
        String bearer = bearer(alice);
        String path = "/api/v1/user-storage/settings";

        mvc.perform(put(path).header(AUTH, bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":{"theme":"dark"}}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        mvc.perform(put(path).header(AUTH, bearer).header("If-Match", "abc")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":{"theme":"dark"}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(put(path).header(AUTH, bearer).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":{"theme":"dark"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.value.theme").value("dark"));

        // 已存在时再用 If-Match: 0 创建 → 409 + 最新版
        mvc.perform(put(path).header(AUTH, bearer).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":{"theme":"ignored"}}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STORAGE_VERSION_CONFLICT"))
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.value.theme").value("dark"));

        mvc.perform(put(path).header(AUTH, bearer).header("If-Match", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":{"theme":"light"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.value.theme").value("light"));

        // 旧版本提交 → 409 + 服务端最新版（version 2 / light）
        mvc.perform(put(path).header(AUTH, bearer).header("If-Match", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":{"theme":"stale"}}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STORAGE_VERSION_CONFLICT"))
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.value.theme").value("light"));

        mvc.perform(get(path).header(AUTH, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.value.theme").value("light"));
        mvc.perform(get("/api/v1/user-storage/missing").header(AUTH, bearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STORAGE_NOT_FOUND"));

        String listJson = mvc.perform(get("/api/v1/user-storage").header(AUTH, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].key").value("settings"))
                .andExpect(jsonPath("$.data[0].version").value(2))
                .andExpect(jsonPath("$.data[0].value").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertFalse(listJson.contains("theme"), "键列表不得携带值内容");
    }

    @Test
    void sensitiveKeysAreRejectedWith422() throws Exception {
        UserEntity alice = createUser("alice");
        String bearer = bearer(alice);
        for (String key : List.of("game-token", "myPassword", "api_SECRET", "Credential-v1")) {
            mvc.perform(put("/api/v1/user-storage/" + key).header(AUTH, bearer).header("If-Match", "0")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"value":{"a":1}}
                                    """))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("STORAGE_SENSITIVE_KEY"));
            mvc.perform(get("/api/v1/user-storage/" + key).header(AUTH, bearer))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("STORAGE_SENSITIVE_KEY"));
        }
        mvc.perform(put("/api/v1/user-storage/bad$key").header(AUTH, bearer).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":{"a":1}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM user_storage", Integer.class));
        mvc.perform(get("/api/v1/user-storage").header(AUTH, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void jsonPayloadSizeLimitAllowsExact64KbAndRejectsOneByteOverWithoutEcho() throws Exception {
        UserEntity alice = createUser("alice");
        String bearer = bearer(alice);
        String path = "/api/v1/user-storage/size-boundary";

        // 序列化后的 JSON 字符串为 {"d":"<chars>"}，壳开销 8 字节，精确凑齐 65536 字节（64KB）
        String exactBody = "{\"value\":{\"d\":\"" + "a".repeat(64 * 1024 - 8) + "\"}}";
        mvc.perform(put(path).header(AUTH, bearer).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(exactBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1));

        // 64KB + 1 字节 → 422 VALIDATION_FAILED，且错误消息不回显载荷内容
        String sentinel = "SENTINEL-DO-NOT-ECHO";
        int pad = 64 * 1024 - 8 + 1 - sentinel.length();
        String oversizedBody = "{\"value\":{\"d\":\"" + sentinel + "b".repeat(pad) + "\"}}";
        mvc.perform(put(path).header(AUTH, bearer).header("If-Match", "1")
                        .contentType(MediaType.APPLICATION_JSON).content(oversizedBody))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(content().string(not(containsString(sentinel))));

        // 多字节 UTF-8 字符（字符数 < 64K 但 UTF-8 字节数 > 64KB）同样被拒
        String multiByteBody = "{\"value\":{\"d\":\"" + "中".repeat(22_000) + "\"}}";
        mvc.perform(put(path).header(AUTH, bearer).header("If-Match", "1")
                        .contentType(MediaType.APPLICATION_JSON).content(multiByteBody))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // 超限被拒后原记录仍为 v1，409 冲突分支不受影响
        mvc.perform(put(path).header(AUTH, bearer).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":{\"d\":\"small\"}}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STORAGE_VERSION_CONFLICT"))
                .andExpect(jsonPath("$.data.version").value(1));
    }

    @Test
    void deleteSupportsUnconditionalAndOptimisticLockAndIsolatesUsers() throws Exception {
        UserEntity alice = createUser("alice");
        UserEntity bob = createUser("bob");
        String aliceBearer = bearer(alice);
        String bobBearer = bearer(bob);
        String path = "/api/v1/user-storage/prefs";

        // 不存在的键删除返回 404；敏感键删除返回 422
        mvc.perform(delete(path).header(AUTH, aliceBearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STORAGE_NOT_FOUND"));
        mvc.perform(delete("/api/v1/user-storage/my-token").header(AUTH, aliceBearer))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("STORAGE_SENSITIVE_KEY"));

        // 创建 v1 并更新至 v2
        mvc.perform(put(path).header(AUTH, aliceBearer).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":{\"v\":1}}"))
                .andExpect(status().isOk());
        mvc.perform(put(path).header(AUTH, aliceBearer).header("If-Match", "1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":{\"v\":2}}"))
                .andExpect(status().isOk());

        // 跨用户隔离：bob 删除 alice 的键返回 404 且不影响 alice 数据
        mvc.perform(delete(path).header(AUTH, bobBearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STORAGE_NOT_FOUND"));

        // 乐观锁删除：If-Match: 0 非法（422）；过旧版本 If-Match: 1 返回 409 + 服务端最新 v2
        mvc.perform(delete(path).header(AUTH, aliceBearer).header("If-Match", "0"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(delete(path).header(AUTH, aliceBearer).header("If-Match", "1"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STORAGE_VERSION_CONFLICT"))
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.value.v").value(2));

        // 匹配版本 If-Match: 2 删除成功
        mvc.perform(delete(path).header(AUTH, aliceBearer).header("If-Match", "2"))
                .andExpect(status().isOk());
        mvc.perform(get(path).header(AUTH, aliceBearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STORAGE_NOT_FOUND"));

        // 重新创建后无条件删除（不带 If-Match）成功，再次删除 404
        mvc.perform(put(path).header(AUTH, aliceBearer).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":{\"v\":3}}"))
                .andExpect(status().isOk());
        mvc.perform(delete(path).header(AUTH, aliceBearer))
                .andExpect(status().isOk());
        mvc.perform(delete(path).header(AUTH, aliceBearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STORAGE_NOT_FOUND"));
    }

    @Test
    void localOnlyProcessKeysAreRejectedWith422() throws Exception {
        UserEntity alice = createUser("alice");
        String bearer = bearer(alice);
        for (String key : List.of("activeConnections", "bin_data_abc", "ws_connection_1",
                "xyzw_chat_msg_list", "test", "daily-settings:role1", "__storageLastWriteAt", "multi-game:s1")) {
            mvc.perform(put("/api/v1/user-storage/" + key).header(AUTH, bearer).header("If-Match", "0")
                            .contentType(MediaType.APPLICATION_JSON).content("{\"value\":{\"a\":1}}"))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM user_storage", Integer.class));
    }

    @Test
    void usersAreIsolatedAndConcurrentUpdatesHaveOneWinner() throws Exception {
        UserEntity alice = createUser("alice");
        UserEntity bob = createUser("bob");
        String aliceBearer = bearer(alice);
        String bobBearer = bearer(bob);
        String path = "/api/v1/user-storage/settings";

        mvc.perform(put(path).header(AUTH, aliceBearer).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":{"owner":"alice"}}
                                """))
                .andExpect(status().isOk());
        mvc.perform(get(path).header(AUTH, bobBearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STORAGE_NOT_FOUND"));
        mvc.perform(get("/api/v1/user-storage").header(AUTH, bobBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        mvc.perform(put(path).header(AUTH, bobBearer).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":{"owner":"bob"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1));
        mvc.perform(put(path).header(AUTH, bobBearer).header("If-Match", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":{"owner":"bob2"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2));
        mvc.perform(get(path).header(AUTH, aliceBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.value.owner").value("alice"));

        // 并发更新同一版本：一个成功一个 409
        String notesPath = "/api/v1/user-storage/notes";
        mvc.perform(put(notesPath).header(AUTH, aliceBearer).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":{"i":0}}
                                """))
                .andExpect(status().isOk());
        var nodeA = mapper.readTree("{\"i\":1}");
        var nodeB = mapper.readTree("{\"i\":2}");
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<UserStorageService.PutResult> results = new ArrayList<>();
        try {
            var taskA = pool.submit(() -> {
                ready.countDown();
                start.await(10, TimeUnit.SECONDS);
                return userStorageService.put(alice.getId(), "notes", 1L, nodeA);
            });
            var taskB = pool.submit(() -> {
                ready.countDown();
                start.await(10, TimeUnit.SECONDS);
                return userStorageService.put(alice.getId(), "notes", 1L, nodeB);
            });
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            Future<UserStorageService.PutResult> futureA = taskA;
            Future<UserStorageService.PutResult> futureB = taskB;
            results.add(futureA.get(15, TimeUnit.SECONDS));
            results.add(futureB.get(15, TimeUnit.SECONDS));
        } finally {
            start.countDown();
            pool.shutdownNow();
        }
        assertEquals(1, results.stream().filter(UserStorageService.PutResult::conflict).count(),
                "并发同版本更新必须只有一个成功");
        mvc.perform(get(notesPath).header(AUTH, aliceBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2));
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
}
