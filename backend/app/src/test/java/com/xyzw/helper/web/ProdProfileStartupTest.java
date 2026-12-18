package com.xyzw.helper.web;

import com.xyzw.helper.task.TaskWorkerRuntime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 生产配置启动回归测试（Phase 6 P6-1/P6-2）：
 * 验证 prod,api 组合可正常启动（含 SpringDoc/Knife4j 双关闭）、不注入种子管理员、不启动 Worker。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"prod", "api"})
@Testcontainers
class ProdProfileStartupTest {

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
        registry.add("xyzw.security.jwt-secret", () -> "prod-test-only-jwt-secret-0123456789abcdef");
        registry.add("xyzw.token.master-key", () -> "dGVzdC1vbmx5LXRva2VuLW1hc3Rlci1rZXktMDEyMzQ=");
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired TaskWorkerRuntime workerRuntime;

    @Test
    void prodApiStartsCleanlyWithoutSeedUsersWorkerOrPublicDocs() throws Exception {
        mvc.perform(get("/api/v1/meta/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("UP"));

        assertFalse(workerRuntime.isRunning(), "prod,api 进程不得启动后台 Worker");
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM users", Integer.class),
                "prod 启动不得写入本地种子管理员");

        // 生产关闭文档端点，未认证访问不得返回 200
        int apiDocsStatus = mvc.perform(get("/v3/api-docs")).andReturn().getResponse().getStatus();
        assertFalse(apiDocsStatus == 200, "prod 环境 /v3/api-docs 不得返回 200，实际: " + apiDocsStatus);
        int docHtmlStatus = mvc.perform(get("/doc.html")).andReturn().getResponse().getStatus();
        assertFalse(docHtmlStatus == 200, "prod 环境 /doc.html 不得返回 200，实际: " + docHtmlStatus);
    }
}
