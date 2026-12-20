package com.xyzw.helper.notification;

import com.xyzw.helper.mapper.NotificationDeliveryMapper;
import com.xyzw.helper.mapper.NotificationEndpointMapper;
import com.xyzw.helper.model.dto.NotificationEndpointCreateRequest;
import com.xyzw.helper.model.dto.NotificationEndpointView;
import com.xyzw.helper.model.entity.NotificationDeliveryEntity;
import com.xyzw.helper.model.entity.NotificationEndpointEntity;
import com.xyzw.helper.support.AuditRecorder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(properties = {
        "xyzw.worker.enabled=false",
        "xyzw.notification.allow-local-http=true",
        "xyzw.token.master-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
})
class NotificationDeliveryPersistenceTest {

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

    @Autowired NotificationEndpointMapper endpointMapper;
    @Autowired NotificationDeliveryMapper deliveryMapper;
    @Autowired NotificationEndpointCipher cipher;
    @Autowired WebhookUrlValidator urlValidator;
    @Autowired NotificationEndpointService endpointService;
    @Autowired JdbcTemplate jdbc;

    @MockitoBean AuditRecorder auditRecorder;

    private UUID userId;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE users CASCADE");
        userId = insertUser();
    }

    @Test
    void endpointUrlIsEncryptedAtRestAndNeverReturnedInView() {
        String url = "http://127.0.0.1:18089/hook?token=super-secret-value";
        NotificationEndpointView created = endpointService.create(userId,
                new NotificationEndpointCreateRequest("本地联调", "WEBHOOK", url, true));

        NotificationEndpointEntity stored = endpointMapper.findOwnedById(created.id(), userId);
        assertNotNull(stored);
        String raw = new String(stored.getEndpointCiphertext(),
                java.nio.charset.StandardCharsets.ISO_8859_1);
        assertFalse(raw.contains("18089"));
        assertFalse(raw.contains("super-secret-value"));
        assertEquals(url, cipher.decrypt(userId, stored.getId(), stored.getEndpointCiphertext()));
        assertFalse(created.toString().contains("super-secret-value"));
        assertEquals("127.0.0.1", created.targetHost());
    }

    @Test
    void enqueueIsIdempotentByEndpointAndEventKeyAndDueQueryReturnsPending() {
        NotificationEndpointView endpoint = endpointService.create(userId,
                new NotificationEndpointCreateRequest("本地", "WEBHOOK", "http://127.0.0.1:18089/hook", true));
        String payload = "{\"event\":\"TASK_RUN_FAILED\",\"accountRef\":\"acct_0123456789abcdef\"}";

        assertEquals(1, deliveryMapper.enqueueForUser(userId, "run:abc:failed", "TASK_RUN_FAILED", payload));
        assertEquals(0, deliveryMapper.enqueueForUser(userId, "run:abc:failed", "TASK_RUN_FAILED", payload),
                "同一 endpoint + eventKey 必须去重");

        List<NotificationDeliveryEntity> due = deliveryMapper.findDue(
                java.time.OffsetDateTime.now().plusSeconds(1), 10);
        assertEquals(1, due.size());
        assertEquals(endpoint.id(), due.get(0).getEndpointId());
        assertTrue(due.get(0).getPayload().contains("acct_"));

        assertEquals(1, deliveryMapper.claim(due.get(0).getId(),
                java.time.OffsetDateTime.now().plusSeconds(1),
                java.time.OffsetDateTime.now().plusMinutes(2)));
        assertEquals(0, deliveryMapper.claim(due.get(0).getId(),
                java.time.OffsetDateTime.now().plusSeconds(1),
                java.time.OffsetDateTime.now().plusMinutes(2)), "已被领取的行不得并发重复发送");
    }

    private UUID insertUser() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, display_name, password_hash, auth_version, status)
                VALUES (?, ?, ?, ?, 0, 'ACTIVE')
                """, id, "notify-" + id.toString().substring(0, 8), "通知测试", "hash");
        return id;
    }
}
