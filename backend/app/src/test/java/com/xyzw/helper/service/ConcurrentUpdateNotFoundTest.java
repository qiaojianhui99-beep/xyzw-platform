package com.xyzw.helper.service;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.mapper.GameRoleMapper;
import com.xyzw.helper.mapper.GameTokenMapper;
import com.xyzw.helper.mapper.ScheduledTaskMapper;
import com.xyzw.helper.mapper.ScheduledTaskTargetMapper;
import com.xyzw.helper.mapper.TaskTemplateMapper;
import com.xyzw.helper.mapper.TokenGroupMapper;
import com.xyzw.helper.mapper.TokenGroupMemberMapper;
import com.xyzw.helper.model.dto.GameRoleRequest;
import com.xyzw.helper.model.dto.ScheduledTaskRequest;
import com.xyzw.helper.model.dto.TaskTemplateRequest;
import com.xyzw.helper.model.dto.TokenUpdateRequest;
import com.xyzw.helper.model.entity.GameRoleEntity;
import com.xyzw.helper.model.entity.GameTokenEntity;
import com.xyzw.helper.model.entity.ScheduledTaskEntity;
import com.xyzw.helper.model.entity.TaskTemplateEntity;
import com.xyzw.helper.security.TokenCipher;
import com.xyzw.helper.task.TaskWorkerProperties;
import com.xyzw.helper.security.TokenRevealRateLimiter;
import com.xyzw.helper.support.AuditRecorder;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** R8 定向回归单测：四个服务在并发删除/状态变更导致 update 返回 0 或回读为空时，统一抛出对应 404 BusinessException，不触发 NPE/500。 */
class ConcurrentUpdateNotFoundTest {

    private final UUID userId = UUID.randomUUID();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void scheduledTaskUpdateReturns404WhenUpdateAffectsZeroRowsOrRereadIsNull() {
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        ScheduledTaskTargetMapper targetMapper = mock(ScheduledTaskTargetMapper.class);
        TaskTemplateMapper templateMapper = mock(TaskTemplateMapper.class);
        GameTokenMapper tokenMapper = mock(GameTokenMapper.class);
        ScheduledTaskService service = new ScheduledTaskService(taskMapper, targetMapper, templateMapper, tokenMapper,
                Clock.fixed(Instant.parse("2026-12-19T08:00:00Z"), ZoneOffset.UTC), new TaskWorkerProperties());

        UUID taskId = UUID.randomUUID();
        UUID templateId = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();

        ScheduledTaskEntity existing = new ScheduledTaskEntity();
        existing.setId(taskId);
        existing.setUserId(userId);
        existing.setTemplateId(templateId);
        existing.setStatus("ENABLED");

        TaskTemplateEntity template = new TaskTemplateEntity();
        template.setId(templateId);
        template.setUserId(userId);

        GameTokenEntity token = new GameTokenEntity();
        token.setId(tokenId);
        token.setUserId(userId);
        token.setStatus("ACTIVE");

        when(templateMapper.findOwnedById(templateId, userId)).thenReturn(template);
        when(tokenMapper.findOwnerById(tokenId)).thenReturn(token);

        ScheduledTaskRequest request = new ScheduledTaskRequest(templateId, "0 0 12 * * *", List.of(tokenId));

        // 场景 1：updateTask 返回 0 行
        when(taskMapper.findOwnedById(taskId, userId)).thenReturn(existing);
        when(taskMapper.updateTask(taskId, userId, templateId, "0 0 12 * * *")).thenReturn(0);
        BusinessException zeroRows = assertThrows(BusinessException.class,
                () -> service.update(userId, taskId, request));
        assertEquals(ErrorCode.SCHEDULED_TASK_NOT_FOUND, zeroRows.getErrorCode());
        verify(targetMapper, never()).deleteAllForTask(any(), any());

        // 场景 2：updateTask 返回 1 行，但随后回读返回 null
        when(taskMapper.findOwnedById(taskId, userId)).thenReturn(existing, (ScheduledTaskEntity) null);
        when(taskMapper.updateTask(taskId, userId, templateId, "0 0 12 * * *")).thenReturn(1);
        BusinessException rereadNull = assertThrows(BusinessException.class,
                () -> service.update(userId, taskId, request));
        assertEquals(ErrorCode.SCHEDULED_TASK_NOT_FOUND, rereadNull.getErrorCode());
    }

    @Test
    void taskTemplateUpdateReturns404WhenUpdateAffectsZeroRowsOrRereadIsNull() {
        TaskTemplateMapper templateMapper = mock(TaskTemplateMapper.class);
        ScheduledTaskMapper scheduledTaskMapper = mock(ScheduledTaskMapper.class);
        TaskTemplateService service = new TaskTemplateService(templateMapper, scheduledTaskMapper, objectMapper);

        UUID templateId = UUID.randomUUID();
        TaskTemplateEntity existing = new TaskTemplateEntity();
        existing.setId(templateId);
        existing.setUserId(userId);
        TaskTemplateRequest request = new TaskTemplateRequest("tpl", "sign_in", objectMapper.createObjectNode());

        // 场景 1：updateTemplate 返回 0 行
        when(templateMapper.findOwnedById(templateId, userId)).thenReturn(existing);
        when(templateMapper.updateTemplate(eq(templateId), eq(userId), eq("tpl"), eq("sign_in"), anyString()))
                .thenReturn(0);
        BusinessException zeroRows = assertThrows(BusinessException.class,
                () -> service.update(userId, templateId, request));
        assertEquals(ErrorCode.TASK_TEMPLATE_NOT_FOUND, zeroRows.getErrorCode());

        // 场景 2：updateTemplate 返回 1 行，但回读返回 null
        when(templateMapper.findOwnedById(templateId, userId)).thenReturn(existing, (TaskTemplateEntity) null);
        when(templateMapper.updateTemplate(eq(templateId), eq(userId), eq("tpl"), eq("sign_in"), anyString()))
                .thenReturn(1);
        BusinessException rereadNull = assertThrows(BusinessException.class,
                () -> service.update(userId, templateId, request));
        assertEquals(ErrorCode.TASK_TEMPLATE_NOT_FOUND, rereadNull.getErrorCode());
    }

    @Test
    void tokenVaultUpdateReturns404WhenProfileOrCredentialUpdateAffectsZeroRows() {
        GameTokenMapper tokenMapper = mock(GameTokenMapper.class);
        TokenGroupMapper groupMapper = mock(TokenGroupMapper.class);
        TokenGroupMemberMapper memberMapper = mock(TokenGroupMemberMapper.class);
        GameRoleMapper gameRoleMapper = mock(GameRoleMapper.class);
        TokenCipher tokenCipher = mock(TokenCipher.class);
        TokenRevealRateLimiter rateLimiter = mock(TokenRevealRateLimiter.class);
        AuditRecorder auditRecorder = mock(AuditRecorder.class);
        TokenVaultService service = new TokenVaultService(tokenMapper, groupMapper, memberMapper,
                gameRoleMapper, tokenCipher, rateLimiter, auditRecorder);

        UUID tokenId = UUID.randomUUID();
        GameTokenEntity existing = new GameTokenEntity();
        existing.setId(tokenId);
        existing.setUserId(userId);
        existing.setStatus("ACTIVE");
        existing.setMaskedHint("old****xyz");
        existing.setCredentialFingerprint("0".repeat(64));

        when(tokenMapper.findActiveOwnedById(tokenId, userId)).thenReturn(existing);

        // 场景 1：仅更新资料返回 0 行
        when(tokenMapper.updateProfile(tokenId, userId, "wechat", "renamed")).thenReturn(0);
        BusinessException profileZero = assertThrows(BusinessException.class,
                () -> service.update(userId, tokenId, new TokenUpdateRequest("wechat", "renamed", null)));
        assertEquals(ErrorCode.TOKEN_NOT_FOUND, profileZero.getErrorCode());

        // 场景 2：轮换凭据更新返回 0 行
        when(tokenMapper.countByUserAndFingerprint(eq(userId), anyString())).thenReturn(0);
        when(tokenCipher.encrypt(eq(userId), eq(tokenId), eq("credential"), any())).thenReturn(new byte[]{1, 2, 3});
        when(tokenMapper.updateWithCredential(eq(tokenId), eq(userId), eq("qq"), eq("renamed"),
                any(), anyString(), anyString())).thenReturn(0);
        BusinessException credZero = assertThrows(BusinessException.class,
                () -> service.update(userId, tokenId, new TokenUpdateRequest("qq", "renamed", "new-secret-xyz")));
        assertEquals(ErrorCode.TOKEN_NOT_FOUND, credZero.getErrorCode());
    }

    @Test
    void gameRoleUpdateReturns404WhenUpdateAffectsZeroRows() {
        GameTokenMapper tokenMapper = mock(GameTokenMapper.class);
        GameRoleMapper roleMapper = mock(GameRoleMapper.class);
        GameRoleService service = new GameRoleService(tokenMapper, roleMapper);

        UUID tokenId = UUID.randomUUID();
        UUID roleId = UUID.randomUUID();
        GameTokenEntity token = new GameTokenEntity();
        token.setId(tokenId);
        token.setUserId(userId);
        token.setStatus("ACTIVE");

        GameRoleEntity role = new GameRoleEntity();
        role.setId(roleId);
        role.setTokenId(tokenId);

        when(tokenMapper.findOwnedMetaById(tokenId, userId)).thenReturn(token);
        when(roleMapper.findInToken(roleId, tokenId)).thenReturn(role);
        when(roleMapper.updateRole(roleId, tokenId, "role-1", "nick", "s1")).thenReturn(0);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.update(userId, tokenId, roleId, new GameRoleRequest("role-1", "nick", "s1")));
        assertEquals(ErrorCode.GAME_ROLE_NOT_FOUND, ex.getErrorCode());
    }
}
