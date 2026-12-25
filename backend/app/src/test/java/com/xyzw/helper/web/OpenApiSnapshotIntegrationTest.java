package com.xyzw.helper.web;

import com.xyzw.helper.security.JwtTokenProvider;
import com.xyzw.helper.security.RefreshToken;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T06 CI 契约门禁：校验运行时 /v3/api-docs 与仓库 docs/api/openapi-v1.json 严格一致。
 * 忽略动态 servers URL，递归对 JSON 键排序后比对；若后端接口变动而未重新导出快照则阻断构建。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class OpenApiSnapshotIntegrationTest {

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
    @Autowired JwtTokenProvider jwtTokenProvider;
    @Autowired JdbcTemplate jdbc;

    @Test
    void runtimeApiDocsMatchesCommittedOpenApiSnapshot() throws Exception {
        UUID adminId = jdbc.queryForObject("SELECT id FROM users WHERE username = 'admin'", UUID.class);
        assertNotNull(adminId);
        String bearer = "Bearer " + jwtTokenProvider.issue(adminId, RefreshToken.generate().sid(),
                0L, List.of("ROLE_ADMIN", "ROLE_USER"));

        MvcResult result = mvc.perform(get("/v3/api-docs").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andReturn();
        String liveRaw = result.getResponse().getContentAsString(StandardCharsets.UTF_8);

        Path snapshotPath = resolveSnapshotPath();
        assertTrue(Files.isRegularFile(snapshotPath), "缺少 OpenAPI 快照文件: " + snapshotPath);
        String committedRaw = Files.readString(snapshotPath, StandardCharsets.UTF_8);

        JsonNode liveNorm = canonicalize(mapper.readTree(liveRaw));
        JsonNode committedNorm = canonicalize(mapper.readTree(committedRaw));

        if (!committedNorm.equals(liveNorm)) {
            List<String> livePaths = fieldNames(liveNorm.path("paths"));
            List<String> committedPaths = fieldNames(committedNorm.path("paths"));
            List<String> liveSchemas = fieldNames(liveNorm.path("components").path("schemas"));
            List<String> committedSchemas = fieldNames(committedNorm.path("components").path("schemas"));
            fail("docs/api/openapi-v1.json 与当前后端 /v3/api-docs 不一致，请按 docs/09 §6.3 重新导出并运行 pnpm generate:api。"
                    + " livePaths=" + livePaths.size() + " committedPaths=" + committedPaths.size()
                    + " liveSchemas=" + liveSchemas.size() + " committedSchemas=" + committedSchemas.size());
        }
    }

    private static Path resolveSnapshotPath() {
        Path cwd = Path.of("").toAbsolutePath().normalize();
        for (Path dir = cwd; dir != null; dir = dir.getParent()) {
            Path candidate = dir.resolve("docs/api/openapi-v1.json");
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return cwd.resolve("../../docs/api/openapi-v1.json").normalize();
    }

    private JsonNode canonicalize(JsonNode root) {
        JsonNode sorted = sortNode(root);
        if (sorted instanceof ObjectNode obj) {
            obj.remove("servers");
            if (obj.has("tags") && obj.get("tags").isArray()) {
                List<JsonNode> tags = new ArrayList<>();
                obj.get("tags").forEach(tags::add);
                tags.sort(Comparator.comparing(n -> n.path("name").asString("")));
                ArrayNode sortedTags = mapper.createArrayNode();
                tags.forEach(sortedTags::add);
                obj.set("tags", sortedTags);
            }
        }
        return sorted;
    }

    private JsonNode sortNode(JsonNode node) {
        if (node == null || node.isNull() || node.isValueNode()) {
            return node;
        }
        if (node.isObject()) {
            TreeMap<String, JsonNode> ordered = new TreeMap<>();
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                ordered.put(entry.getKey(), sortNode(entry.getValue()));
            }
            ObjectNode copy = mapper.createObjectNode();
            ordered.forEach(copy::set);
            return copy;
        }
        if (node.isArray()) {
            ArrayNode copy = mapper.createArrayNode();
            for (JsonNode item : node) {
                copy.add(sortNode(item));
            }
            return copy;
        }
        return node;
    }

    private static List<String> fieldNames(JsonNode obj) {
        List<String> names = new ArrayList<>();
        if (obj != null && obj.isObject()) {
            for (Map.Entry<String, JsonNode> e : obj.properties()) {
                names.add(e.getKey());
            }
        }
        return names;
    }
}
