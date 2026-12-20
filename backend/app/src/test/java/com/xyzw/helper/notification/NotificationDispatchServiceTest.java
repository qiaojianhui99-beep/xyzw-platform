package com.xyzw.helper.notification;

import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.mapper.NotificationDeliveryMapper;
import com.xyzw.helper.mapper.NotificationEndpointMapper;
import com.xyzw.helper.model.entity.NotificationDeliveryEntity;
import com.xyzw.helper.model.entity.NotificationEndpointEntity;
import com.xyzw.helper.task.RedisLeaderLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationDispatchServiceTest {

    private final NotificationDeliveryMapper deliveryMapper = mock(NotificationDeliveryMapper.class);
    private final NotificationEndpointMapper endpointMapper = mock(NotificationEndpointMapper.class);
    private final NotificationEndpointCipher cipher = mock(NotificationEndpointCipher.class);
    private final WebhookUrlValidator validator = mock(WebhookUrlValidator.class);
    private final NotificationMessageFactory messageFactory = mock(NotificationMessageFactory.class);
    private final NotificationHttpSender sender = mock(NotificationHttpSender.class);
    private final RedisLeaderLock leaderLock = mock(RedisLeaderLock.class);
    private final JsonMapper objectMapper = JsonMapper.builder().build();
    private final NotificationProperties properties = new NotificationProperties();
    private NotificationDispatchService service;
    private NotificationDeliveryEntity delivery;
    private NotificationEndpointEntity endpoint;

    @BeforeEach
    void setUp() throws Exception {
        service = new NotificationDispatchService(deliveryMapper, endpointMapper, cipher, validator,
                messageFactory, sender, properties, leaderLock, objectMapper);
        UUID userId = UUID.randomUUID();
        endpoint = new NotificationEndpointEntity();
        endpoint.setId(UUID.randomUUID());
        endpoint.setUserId(userId);
        endpoint.setKind("WEBHOOK");
        endpoint.setEnabled(true);
        endpoint.setEndpointCiphertext(new byte[]{1});

        delivery = new NotificationDeliveryEntity();
        delivery.setId(9L);
        delivery.setEndpointId(endpoint.getId());
        delivery.setUserId(userId);
        delivery.setEventKey("run:1:failed");
        delivery.setEventType("TASK_RUN_FAILED");
        delivery.setPayload(objectMapper.writeValueAsString(new NotificationEvent(
                "TASK_RUN_FAILED", "2026-12-20T08:00:00Z", "run-1", "daily_routine", 1,
                "daily_routine", "FAILED", "UNKNOWN", "STEP_UNKNOWN", "acct_abc", "/tasks/runs/run-1")));
        delivery.setStatus("PENDING");
        delivery.setAttempts(0);

        when(deliveryMapper.findDue(any(), anyInt())).thenReturn(List.of(delivery));
        when(deliveryMapper.claim(eq(9L), any(), any())).thenReturn(1);
        when(endpointMapper.findById(endpoint.getId())).thenReturn(endpoint);
        when(cipher.decrypt(endpoint.getUserId(), endpoint.getId(), endpoint.getEndpointCiphertext()))
                .thenReturn("https://1.1.1.1/hook");
        when(validator.validate("https://1.1.1.1/hook")).thenReturn(URI.create("https://1.1.1.1/hook"));
        when(messageFactory.buildBody(eq(NotificationEndpointKind.WEBHOOK), any())).thenReturn("{}");
    }

    @Test
    void successfulDeliveryMarksSucceeded() {
        when(sender.send(any(), eq("{}"))).thenReturn(NotificationHttpSender.DeliveryResult.ok(204));
        NotificationDispatchService.DispatchSummary summary = service.dispatchDue();
        assertEquals(1, summary.succeeded());
        verify(deliveryMapper).updateResult(eq(9L), eq("SUCCEEDED"), eq(1), any(), isNull());
    }

    @Test
    void retryableFailureSchedulesBackoffByAttemptCount() {
        when(sender.send(any(), eq("{}")))
                .thenReturn(NotificationHttpSender.DeliveryResult.failure(true, 500, "http_500"));
        OffsetDateTime before = OffsetDateTime.now();
        service.dispatchDue();

        ArgumentCaptor<OffsetDateTime> next = ArgumentCaptor.forClass(OffsetDateTime.class);
        verify(deliveryMapper).updateResult(eq(9L), eq("PENDING"), eq(1), next.capture(), eq("http_500"));
        long delaySeconds = Duration.between(before, next.getValue()).toSeconds();
        assertTrue(delaySeconds >= 55 && delaySeconds <= 70, "首次失败应安排约 1 分钟后重试");

        delivery.setAttempts(1);
        service.dispatchDue();
        ArgumentCaptor<OffsetDateTime> second = ArgumentCaptor.forClass(OffsetDateTime.class);
        verify(deliveryMapper).updateResult(eq(9L), eq("PENDING"), eq(2), second.capture(), eq("http_500"));
        long secondDelay = Duration.between(before, second.getValue()).toSeconds();
        assertTrue(secondDelay >= 295 && secondDelay <= 310, "第二次失败应安排约 5 分钟后重试");
    }

    @Test
    void exhaustsMaxAttemptsAndStopsOnNonRetryable4xx() {
        delivery.setAttempts(5);
        when(sender.send(any(), eq("{}")))
                .thenReturn(NotificationHttpSender.DeliveryResult.failure(true, 429, "http_429"));
        service.dispatchDue();
        verify(deliveryMapper).updateResult(eq(9L), eq("FAILED"), eq(6), any(), eq("http_429"));

        delivery.setAttempts(0);
        when(sender.send(any(), eq("{}")))
                .thenReturn(NotificationHttpSender.DeliveryResult.failure(false, 400, "http_400"));
        service.dispatchDue();
        verify(deliveryMapper).updateResult(eq(9L), eq("FAILED"), eq(1), any(), eq("http_400"));
    }

    @Test
    void disabledEndpointInvalidUrlAndClaimRaceNeverSend() {
        endpoint.setEnabled(false);
        service.dispatchDue();
        verify(deliveryMapper).updateResult(eq(9L), eq("FAILED"), eq(1), any(), eq("endpoint_unavailable"));
        verify(sender, never()).send(any(), any());

        endpoint.setEnabled(true);
        when(validator.validate("https://1.1.1.1/hook"))
                .thenThrow(new BusinessException(com.xyzw.helper.common.ErrorCode.VALIDATION_FAILED, "bad"));
        service.dispatchDue();
        verify(deliveryMapper).updateResult(eq(9L), eq("FAILED"), eq(1), any(), eq("invalid_url"));

        when(deliveryMapper.claim(eq(9L), any(), any())).thenReturn(0);
        service.dispatchDue();
        verify(sender, never()).send(any(), any());
    }
}
