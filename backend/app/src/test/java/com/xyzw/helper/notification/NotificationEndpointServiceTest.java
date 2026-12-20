package com.xyzw.helper.notification;

import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.mapper.NotificationEndpointMapper;
import com.xyzw.helper.model.dto.NotificationEndpointCreateRequest;
import com.xyzw.helper.model.dto.NotificationEndpointUpdateRequest;
import com.xyzw.helper.model.dto.NotificationEndpointView;
import com.xyzw.helper.model.entity.NotificationEndpointEntity;
import com.xyzw.helper.support.AuditRecorder;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationEndpointServiceTest {

    private final NotificationEndpointMapper mapper = mock(NotificationEndpointMapper.class);
    private final NotificationEndpointCipher cipher = mock(NotificationEndpointCipher.class);
    private final WebhookUrlValidator validator = mock(WebhookUrlValidator.class);
    private final AuditRecorder auditRecorder = mock(AuditRecorder.class);
    private final NotificationProperties properties = new NotificationProperties();
    private final NotificationEndpointService service =
            new NotificationEndpointService(mapper, cipher, validator, properties, auditRecorder);

    @Test
    void createEncryptsUrlAndReturnsOnlyMaskedView() {
        UUID userId = UUID.randomUUID();
        String url = "https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=super-secret";
        when(mapper.countByUser(userId)).thenReturn(0);
        when(validator.validate(url)).thenReturn(URI.create(url));
        when(cipher.encrypt(eq(userId), any(UUID.class), eq(url))).thenReturn(new byte[]{1, 2, 3});
        when(mapper.insertEndpoint(any(UUID.class), eq(userId), eq("WECOM"), eq("企微告警"),
                any(byte[].class), eq(true))).thenReturn(1);
        NotificationEndpointEntity saved = entity(userId, "WECOM", "企微告警", true);
        when(mapper.findOwnedById(any(UUID.class), eq(userId))).thenReturn(saved);
        when(cipher.decrypt(eq(userId), any(UUID.class), any(byte[].class))).thenReturn(url);

        NotificationEndpointView view = service.create(userId,
                new NotificationEndpointCreateRequest("企微告警", "wecom", url, null));

        assertEquals("qyapi.weixin.qq.com", view.targetHost());
        assertTrue(view.targetHint().startsWith("…"));
        assertEquals(5, view.targetHint().length());
        assertFalse(view.toString().contains("super-secret"));
        verify(auditRecorder).record(eq(userId), eq("NOTIFICATION_ENDPOINT_CREATE"),
                eq("notification_endpoint"), any(), any());
    }

    @Test
    void createRejectsWhenEndpointLimitReachedOrKindInvalid() {
        UUID userId = UUID.randomUUID();
        when(mapper.countByUser(userId)).thenReturn(properties.getMaxEndpointsPerUser());
        assertThrows(BusinessException.class, () -> service.create(userId,
                new NotificationEndpointCreateRequest("x", "WEBHOOK", "https://1.1.1.1/h", true)));
        when(mapper.countByUser(userId)).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.create(userId,
                new NotificationEndpointCreateRequest("x", "SLACK", "https://1.1.1.1/h", true)));
    }

    @Test
    void updateWithoutUrlKeepsCiphertextAndDeleteChecksOwnership() {
        UUID userId = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        NotificationEndpointEntity existing = entity(userId, "WEBHOOK", "旧名称", true);
        existing.setId(id);
        NotificationEndpointEntity renamed = entity(userId, "WEBHOOK", "新名称", false);
        renamed.setId(id);
        when(mapper.findOwnedById(id, userId)).thenReturn(existing, renamed);
        when(cipher.decrypt(userId, id, existing.getEndpointCiphertext()))
                .thenReturn("https://1.1.1.1/hook");

        NotificationEndpointView updated = service.update(userId, id,
                new NotificationEndpointUpdateRequest("新名称", null, false));

        assertEquals("新名称", updated.name());
        assertFalse(updated.enabled());
        verify(mapper).updateMeta(id, userId, "新名称", false);

        when(mapper.findOwnedById(id, userId)).thenReturn(existing);
        service.delete(userId, id);
        verify(mapper).deleteOwned(id, userId);
        verify(auditRecorder).record(eq(userId), eq("NOTIFICATION_ENDPOINT_DELETE"),
                eq("notification_endpoint"), eq(id.toString()), any());
    }

    @Test
    void listNeverReturnsCiphertextOrFullUrlFields() {
        UUID userId = UUID.randomUUID();
        NotificationEndpointEntity entity = entity(userId, "BARK", "Bark", true);
        when(mapper.findByUser(userId)).thenReturn(List.of(entity));
        when(cipher.decrypt(userId, entity.getId(), entity.getEndpointCiphertext()))
                .thenReturn("https://api.day.app/device-secret-key");
        List<NotificationEndpointView> views = service.list(userId);
        assertEquals(1, views.size());
        assertFalse(views.get(0).toString().contains("device-secret-key"));
        assertEquals("api.day.app", views.get(0).targetHost());
    }

    private static NotificationEndpointEntity entity(UUID userId, String kind, String name, boolean enabled) {
        NotificationEndpointEntity entity = new NotificationEndpointEntity();
        entity.setId(UUID.randomUUID());
        entity.setUserId(userId);
        entity.setKind(kind);
        entity.setName(name);
        entity.setEndpointCiphertext(new byte[]{1, 2, 3});
        entity.setEnabled(enabled);
        return entity;
    }
}
