package com.xyzw.helper.service;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.mapper.GameRoleMapper;
import com.xyzw.helper.mapper.GameTokenMapper;
import com.xyzw.helper.mapper.TokenGroupMapper;
import com.xyzw.helper.mapper.TokenGroupMemberMapper;
import com.xyzw.helper.model.dto.TokenSummaryView;
import com.xyzw.helper.model.entity.GameRoleEntity;
import com.xyzw.helper.model.entity.GameTokenEntity;
import com.xyzw.helper.security.TokenCipher;
import com.xyzw.helper.security.TokenRevealRateLimiter;
import com.xyzw.helper.support.AuditRecorder;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TokenVaultRenewalTest {

    @Test
    void rotatesOnlyCredentialFieldsForExpiredOwnedBoundRole() {
        Fixture f = new Fixture();
        f.token.setStatus("EXPIRED");
        f.role.setRoleKey("role-1");
        f.role.setServer("100服");
        when(f.tokenMapper.findOwnedMetaById(f.tokenId, f.userId)).thenReturn(f.token);
        when(f.tokenMapper.findOwnedById(f.tokenId, f.userId)).thenReturn(f.token);
        when(f.roleMapper.findOwnedByTokenId(f.tokenId, f.userId)).thenReturn(List.of(f.role));
        when(f.tokenMapper.countByUserAndFingerprint(eq(f.userId), anyString())).thenReturn(0);
        when(f.cipher.encrypt(eq(f.userId), eq(f.tokenId), eq("credential"), any()))
                .thenReturn(new byte[]{1, 2, 3});
        when(f.tokenMapper.rotateExpiredCredential(eq(f.tokenId), eq(f.userId), any(), anyString(), anyString()))
                .thenReturn(1);

        TokenSummaryView result = f.service.rotateExpiredCredential(f.userId, f.tokenId,
                "new-credential-secret", "role-1", "100服");

        assertEquals(f.tokenId, result.id());
        assertEquals("旧账号", result.accountName());
        assertEquals("ACTIVE", result.status());
        verify(f.cipher).encrypt(eq(f.userId), eq(f.tokenId), eq("credential"), any());
        ArgumentCaptor<Map<String, ?>> detail = ArgumentCaptor.forClass(Map.class);
        verify(f.audit).record(eq(f.userId), eq("TOKEN_CREDENTIAL_ROTATED"), eq("game_token"),
                eq(f.tokenId.toString()), detail.capture());
        assertEquals("wechat_qr", detail.getValue().get("source"));
        assertEquals("EXPIRED", detail.getValue().get("previousStatus"));
        assertEquals("ACTIVE", detail.getValue().get("newStatus"));
        assertEquals("role-1", detail.getValue().get("roleKey"));
        assertEquals("100服", detail.getValue().get("server"));
        assertFalse(detail.getValue().toString().contains("new-credential-secret"));
    }

    @Test
    void rejectsActiveOrRevokedTokenBeforeExternalCredentialRotation() {
        Fixture f = new Fixture();
        f.token.setStatus("ACTIVE");
        when(f.tokenMapper.findOwnedMetaById(f.tokenId, f.userId)).thenReturn(f.token);

        BusinessException error = assertThrows(BusinessException.class,
                () -> f.service.validateRenewalTarget(f.userId, f.tokenId, "role-1", "100服"));
        assertEquals(ErrorCode.TOKEN_RENEWAL_NOT_ALLOWED, error.getErrorCode());
    }

    @Test
    void rejectsRoleThatDoesNotMatchOriginalBinding() {
        Fixture f = new Fixture();
        f.token.setStatus("EXPIRED");
        f.role.setRoleKey("other-role");
        f.role.setServer("200服");
        when(f.tokenMapper.findOwnedMetaById(f.tokenId, f.userId)).thenReturn(f.token);
        when(f.roleMapper.findOwnedByTokenId(f.tokenId, f.userId)).thenReturn(List.of(f.role));

        BusinessException error = assertThrows(BusinessException.class,
                () -> f.service.validateRenewalTarget(f.userId, f.tokenId, "role-1", "100服"));
        assertEquals(ErrorCode.VALIDATION_FAILED, error.getErrorCode());
    }

    @Test
    void rejectsDuplicateFingerprintWithoutUpdating() {
        Fixture f = new Fixture();
        f.token.setStatus("EXPIRED");
        f.role.setRoleKey("role-1");
        f.role.setServer("100服");
        when(f.tokenMapper.findOwnedMetaById(f.tokenId, f.userId)).thenReturn(f.token);
        when(f.tokenMapper.findOwnedById(f.tokenId, f.userId)).thenReturn(f.token);
        when(f.roleMapper.findOwnedByTokenId(f.tokenId, f.userId)).thenReturn(List.of(f.role));
        when(f.tokenMapper.countByUserAndFingerprint(eq(f.userId), anyString())).thenReturn(1);

        BusinessException error = assertThrows(BusinessException.class,
                () -> f.service.rotateExpiredCredential(f.userId, f.tokenId,
                        "duplicate-credential", "role-1", "100服"));
        assertEquals(ErrorCode.TOKEN_DUPLICATE, error.getErrorCode());
        verify(f.tokenMapper, never()).rotateExpiredCredential(any(), any(), any(), anyString(), anyString());
    }

    private static final class Fixture {
        final UUID userId = UUID.randomUUID();
        final UUID tokenId = UUID.randomUUID();
        final GameTokenMapper tokenMapper = mock(GameTokenMapper.class);
        final GameRoleMapper roleMapper = mock(GameRoleMapper.class);
        final TokenCipher cipher = mock(TokenCipher.class);
        final AuditRecorder audit = mock(AuditRecorder.class);
        final GameTokenEntity token = new GameTokenEntity();
        final GameRoleEntity role = new GameRoleEntity();
        final TokenVaultService service;

        Fixture() {
            token.setId(tokenId);
            token.setUserId(userId);
            token.setPlatform("wechat");
            token.setAccountName("旧账号");
            token.setCredentialFingerprint("0".repeat(64));
            token.setMaskedHint("old****ret");
            token.setLastUsedAt(java.time.OffsetDateTime.parse("2026-12-19T08:00:00Z"));
            service = new TokenVaultService(tokenMapper, mock(TokenGroupMapper.class),
                    mock(TokenGroupMemberMapper.class), roleMapper, cipher,
                    mock(TokenRevealRateLimiter.class), audit);
        }
    }
}
