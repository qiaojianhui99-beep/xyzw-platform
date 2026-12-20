package com.xyzw.helper.notification;

import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.mapper.NotificationDeliveryMapper;
import com.xyzw.helper.mapper.NotificationEndpointMapper;
import com.xyzw.helper.model.entity.NotificationDeliveryEntity;
import com.xyzw.helper.model.entity.NotificationEndpointEntity;
import com.xyzw.helper.task.RedisLeaderLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * P8-3.2 通知投递器：
 * - 多 Worker 通过 Redis leader 锁选出一个执行者；
 * - 每行先 claim 再发送，禁止跟随重定向并每次重新校验 DNS/SSRF；
 * - 退避 1m/5m/15m/60m/180m，最多 5 次重试；429/5xx/传输失败可重试，其他 4xx 终止；
 * - 所有日志与 last_error 仅记录固定错误摘要，不打印 URL。
 */
@Service
public class NotificationDispatchService {

    private static final Logger log = LoggerFactory.getLogger(NotificationDispatchService.class);
    static final long[] BACKOFF_MINUTES = {1, 5, 15, 60, 180};
    private static final int MAX_DUE_PER_RUN = 20;
    private static final Duration CLAIM_LEASE = Duration.ofMinutes(2);
    private static final Duration LEADER_TTL = Duration.ofMinutes(2);

    private final NotificationDeliveryMapper deliveryMapper;
    private final NotificationEndpointMapper endpointMapper;
    private final NotificationEndpointCipher cipher;
    private final WebhookUrlValidator urlValidator;
    private final NotificationMessageFactory messageFactory;
    private final NotificationHttpSender sender;
    private final NotificationProperties properties;
    private final RedisLeaderLock leaderLock;
    private final ObjectMapper objectMapper;

    public NotificationDispatchService(NotificationDeliveryMapper deliveryMapper,
                                       NotificationEndpointMapper endpointMapper,
                                       NotificationEndpointCipher cipher,
                                       WebhookUrlValidator urlValidator,
                                       NotificationMessageFactory messageFactory,
                                       NotificationHttpSender sender,
                                       NotificationProperties properties,
                                       RedisLeaderLock leaderLock,
                                       ObjectMapper objectMapper) {
        this.deliveryMapper = deliveryMapper;
        this.endpointMapper = endpointMapper;
        this.cipher = cipher;
        this.urlValidator = urlValidator;
        this.messageFactory = messageFactory;
        this.sender = sender;
        this.properties = properties;
        this.leaderLock = leaderLock;
        this.objectMapper = objectMapper;
    }

    /** 供 Worker 调度线程调用；通过 leader 锁避免多副本重复投递。 */
    public Optional<DispatchSummary> dispatchScheduled() {
        DispatchSummary summary = leaderLock.runWithLock("notification-dispatch",
                LEADER_TTL, this::dispatchDue);
        return Optional.ofNullable(summary);
    }

    public DispatchSummary dispatchDue() {
        OffsetDateTime now = OffsetDateTime.now();
        List<NotificationDeliveryEntity> due = deliveryMapper.findDue(now, MAX_DUE_PER_RUN);
        int succeeded = 0;
        int retried = 0;
        int failed = 0;
        for (NotificationDeliveryEntity delivery : due) {
            Outcome outcome = processOne(delivery, now);
            switch (outcome) {
                case SUCCEEDED -> succeeded++;
                case RETRIED -> retried++;
                case FAILED -> failed++;
                case SKIPPED -> { }
            }
        }
        if (succeeded + retried + failed > 0) {
            log.info("通知投递扫描完成 succeeded={} retried={} failed={}", succeeded, retried, failed);
        }
        return new DispatchSummary(succeeded, retried, failed);
    }

    private Outcome processOne(NotificationDeliveryEntity delivery, OffsetDateTime now) {
        if (deliveryMapper.claim(delivery.getId(), now, now.plus(CLAIM_LEASE)) != 1) {
            return Outcome.SKIPPED;
        }
        int attempts = delivery.getAttempts() == null ? 0 : delivery.getAttempts();
        try {
            NotificationEndpointEntity endpoint = endpointMapper.findById(delivery.getEndpointId());
            if (endpoint == null || !Boolean.TRUE.equals(endpoint.getEnabled())) {
                return finishFailure(delivery, attempts, now, false, "endpoint_unavailable");
            }
            NotificationEndpointKind kind;
            try {
                kind = NotificationEndpointKind.valueOf(endpoint.getKind());
            } catch (RuntimeException e) {
                return finishFailure(delivery, attempts, now, false, "invalid_kind");
            }
            String url;
            try {
                url = cipher.decrypt(endpoint.getUserId(), endpoint.getId(), endpoint.getEndpointCiphertext());
            } catch (RuntimeException e) {
                return finishFailure(delivery, attempts, now, false, "decrypt_failed");
            }
            URI uri;
            try {
                uri = urlValidator.validate(url);
            } catch (BusinessException e) {
                return finishFailure(delivery, attempts, now, false, "invalid_url");
            }
            NotificationEvent event;
            try {
                event = objectMapper.readValue(delivery.getPayload(), NotificationEvent.class);
            } catch (RuntimeException e) {
                return finishFailure(delivery, attempts, now, false, "invalid_payload");
            }
            String body;
            try {
                body = messageFactory.buildBody(kind, event);
            } catch (RuntimeException e) {
                return finishFailure(delivery, attempts, now, false, "message_build_failed");
            }

            NotificationHttpSender.DeliveryResult result = sender.send(uri, body);
            int newAttempts = attempts + 1;
            if (result.success()) {
                deliveryMapper.updateResult(delivery.getId(), "SUCCEEDED", newAttempts, now, null);
                return Outcome.SUCCEEDED;
            }
            return finishFailure(delivery, attempts, now, result.retryable(), result.errorSummary());
        } catch (RuntimeException e) {
            log.warn("通知投递异常 deliveryId={} error={}", delivery.getId(), e.getClass().getSimpleName());
            return finishFailure(delivery, attempts, now, true, "internal_error");
        }
    }

    private Outcome finishFailure(NotificationDeliveryEntity delivery, int attempts, OffsetDateTime now,
                                  boolean retryable, String errorSummary) {
        int newAttempts = attempts + 1;
        String safeError = sanitizeError(errorSummary);
        if (retryable && newAttempts < properties.getMaxAttempts()) {
            long delayMinutes = BACKOFF_MINUTES[Math.min(newAttempts - 1, BACKOFF_MINUTES.length - 1)];
            deliveryMapper.updateResult(delivery.getId(), "PENDING", newAttempts,
                    now.plusMinutes(delayMinutes), safeError);
            return Outcome.RETRIED;
        }
        deliveryMapper.updateResult(delivery.getId(), "FAILED", newAttempts, now, safeError);
        return Outcome.FAILED;
    }

    private static String sanitizeError(String errorSummary) {
        if (errorSummary == null || errorSummary.isBlank()) {
            return "failed";
        }
        String cleaned = errorSummary.replaceAll("[^A-Za-z0-9_.=-]", "_");
        return cleaned.length() > 120 ? cleaned.substring(0, 120) : cleaned;
    }

    private enum Outcome { SUCCEEDED, RETRIED, FAILED, SKIPPED }

    public record DispatchSummary(int succeeded, int retried, int failed) {
    }
}
