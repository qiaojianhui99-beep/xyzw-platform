package com.xyzw.helper.notification;

/**
 * 通知事件载荷（仅脱敏字段）：通用 Webhook 直接发送该 JSON，企微/钉钉/Bark 只按模板重组这些字段。
 * 严禁加入 accountName、maskedHint、tokenId、原始响应、异常堆栈或完整 Webhook URL。
 */
public record NotificationEvent(
        String event,
        String occurredAt,
        String runId,
        String templateKind,
        Integer stepNo,
        String stepName,
        String status,
        String stepStatus,
        String errorCode,
        String accountRef,
        String consolePath) {
}
