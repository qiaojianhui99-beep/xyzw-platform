package com.xyzw.helper.service;

import com.xyzw.helper.mapper.GameTokenMapper;
import com.xyzw.helper.notification.NotificationEventService;
import com.xyzw.helper.support.AuditRecorder;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TokenExpiryServiceTest {

    @Test
    void writesAuditOnlyWhenActiveRowTransitionsOnceAndKeepsDetailSafe() {
        GameTokenMapper mapper = mock(GameTokenMapper.class);
        AuditRecorder audit = mock(AuditRecorder.class);
        UUID userId = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();
        when(mapper.markExpired(tokenId, userId)).thenReturn(1, 0);
        TokenExpiryService service = new TokenExpiryService(mapper, audit, mock(NotificationEventService.class));

        assertTrue(service.markExpired(userId, tokenId,
                TokenExpiryService.SOURCE_GAME_COMMAND, "store_purchase", "200760"));
        assertFalse(service.markExpired(userId, tokenId,
                TokenExpiryService.SOURCE_GAME_COMMAND, "store_purchase", "200760"));

        ArgumentCaptor<Map<String, ?>> detail = ArgumentCaptor.forClass(Map.class);
        verify(audit, times(1)).record(eq(userId), eq("TOKEN_EXPIRED"), eq("game_token"),
                eq(tokenId.toString()), detail.capture());
        assertTrue(detail.getValue().keySet().containsAll(java.util.Set.of("source", "command", "errorCode")));
        assertFalse(detail.getValue().toString().contains("credential"));
        verify(mapper, times(2)).markExpired(tokenId, userId);
    }

    @Test
    void noAuditWhenTokenIsAlreadyExpiredOrRevoked() {
        GameTokenMapper mapper = mock(GameTokenMapper.class);
        AuditRecorder audit = mock(AuditRecorder.class);
        UUID userId = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();
        when(mapper.markExpired(tokenId, userId)).thenReturn(0);
        TokenExpiryService service = new TokenExpiryService(mapper, audit, mock(NotificationEventService.class));

        assertFalse(service.markExpired(userId, tokenId, TokenExpiryService.SOURCE_GAME_WS_CLOSE, null, null));
        verify(audit, never()).record(any(), any(), any(), any(), anyMap());
    }
}
