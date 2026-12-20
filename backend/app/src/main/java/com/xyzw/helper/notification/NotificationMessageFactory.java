package com.xyzw.helper.notification;

import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/** 仅重组脱敏事件字段生成企微/钉钉/Bark/通用 Webhook 请求体；不执行任何用户模板或代码。 */
@Component
public class NotificationMessageFactory {

    private final ObjectMapper objectMapper;

    public NotificationMessageFactory(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String buildBody(NotificationEndpointKind kind, NotificationEvent event) {
        Map<String, Object> payload;
        switch (kind) {
            case WECOM, DINGTALK -> {
                payload = new LinkedHashMap<>();
                payload.put("msgtype", "text");
                payload.put("text", Map.of("content", text(event)));
            }
            case BARK -> {
                payload = new LinkedHashMap<>();
                payload.put("title", title(event));
                payload.put("body", text(event));
                payload.put("group", "xyzw");
            }
            case WEBHOOK -> payload = genericPayload(event);
            default -> throw new IllegalStateException("不支持的通知类型");
        }
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (RuntimeException e) {
            throw new IllegalStateException("通知消息序列化失败", e);
        }
    }

    static Map<String, Object> genericPayload(NotificationEvent event) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event", event.event());
        payload.put("occurredAt", event.occurredAt());
        payload.put("runId", event.runId());
        payload.put("templateKind", event.templateKind());
        payload.put("stepNo", event.stepNo());
        payload.put("stepName", event.stepName());
        payload.put("status", event.status());
        payload.put("stepStatus", event.stepStatus());
        payload.put("errorCode", event.errorCode());
        payload.put("accountRef", event.accountRef());
        payload.put("consolePath", event.consolePath());
        return payload;
    }

    static String title(NotificationEvent event) {
        return switch (event.event() == null ? "" : event.event()) {
            case "TASK_RUN_FAILED" -> "XYZW 任务执行失败";
            case "STEP_UNKNOWN" -> "XYZW 步骤结果未知";
            case "TOKEN_EXPIRED" -> "XYZW 游戏凭据已过期";
            default -> "XYZW 通知";
        };
    }

    static String text(NotificationEvent event) {
        StringBuilder builder = new StringBuilder();
        builder.append('[').append(nullSafe(event.event())).append("] ").append(title(event));
        if (event.runId() != null) {
            builder.append("\nRun: ").append(event.runId());
        }
        if (event.templateKind() != null) {
            builder.append("\n模板: ").append(event.templateKind());
        }
        if (event.stepNo() != null) {
            builder.append("\n步骤: ").append(event.stepNo()).append(' ')
                    .append(nullSafe(event.stepName())).append(" (").append(nullSafe(event.stepStatus())).append(')');
        }
        if (event.errorCode() != null) {
            builder.append("\n错误码: ").append(event.errorCode());
        }
        if (event.accountRef() != null) {
            builder.append("\n账号: ").append(event.accountRef());
        }
        builder.append("\n时间: ").append(nullSafe(event.occurredAt()));
        if (event.consolePath() != null) {
            builder.append("\n详情: ").append(event.consolePath());
        }
        return builder.toString();
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }
}
