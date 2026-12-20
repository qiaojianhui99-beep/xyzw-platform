package com.xyzw.helper.notification;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class NotificationMessageFactoryTest {

    private final NotificationMessageFactory factory =
            new NotificationMessageFactory(JsonMapper.builder().build());

    private final NotificationEvent event = new NotificationEvent(
            "TASK_RUN_FAILED", "2026-12-20T08:00:00Z", "run-1", "daily_routine", 1,
            "daily_routine", "FAILED", "UNKNOWN", "STEP_UNKNOWN", "acct_0123456789abcdef",
            "/tasks/runs/run-1");

    @Test
    void genericWebhookBodyContainsOnlySanitizedEventFields() {
        String body = factory.buildBody(NotificationEndpointKind.WEBHOOK, event);
        JsonNode node = JsonMapper.builder().build().readTree(body);
        assertEquals("TASK_RUN_FAILED", node.get("event").asString());
        assertEquals("run-1", node.get("runId").asString());
        assertEquals("acct_0123456789abcdef", node.get("accountRef").asString());
        assertEquals("STEP_UNKNOWN", node.get("errorCode").asString());
        assertFalse(body.contains("tokenId"));
        assertFalse(body.contains("accountName"));
        assertFalse(body.contains("credential"));
        assertFalse(body.contains("http"));
    }

    @Test
    void wecomDingTalkAndBarkBodiesUseFixedTemplates() {
        String wecom = factory.buildBody(NotificationEndpointKind.WECOM, event);
        assertTrue(wecom.contains("\"msgtype\":\"text\""));
        assertTrue(wecom.contains("TASK_RUN_FAILED"));
        assertTrue(wecom.contains("acct_0123456789abcdef"));
        assertFalse(wecom.contains("tokenId"));

        String ding = factory.buildBody(NotificationEndpointKind.DINGTALK, event);
        assertTrue(ding.contains("\"msgtype\":\"text\""));
        assertTrue(ding.contains("/tasks/runs/run-1"));

        String bark = factory.buildBody(NotificationEndpointKind.BARK, event);
        assertTrue(bark.contains("\"group\":\"xyzw\""));
        assertTrue(bark.contains("XYZW 任务执行失败"));
        assertFalse(bark.contains("credential"));
    }
}
