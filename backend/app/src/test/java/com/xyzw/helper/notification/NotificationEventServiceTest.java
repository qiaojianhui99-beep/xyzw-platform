package com.xyzw.helper.notification;

import com.xyzw.helper.config.XyzwTokenCryptoProperties;
import com.xyzw.helper.mapper.NotificationDeliveryMapper;
import com.xyzw.helper.mapper.ScheduledTaskMapper;
import com.xyzw.helper.mapper.ScheduledTaskRunMapper;
import com.xyzw.helper.mapper.ScheduledTaskTargetMapper;
import com.xyzw.helper.mapper.TaskRunStepMapper;
import com.xyzw.helper.mapper.TaskTemplateMapper;
import com.xyzw.helper.model.entity.ScheduledTaskEntity;
import com.xyzw.helper.model.entity.ScheduledTaskRunEntity;
import com.xyzw.helper.model.entity.TaskRunStepEntity;
import com.xyzw.helper.model.entity.TaskTemplateEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationEventServiceTest {

    private final NotificationDeliveryMapper deliveryMapper = mock(NotificationDeliveryMapper.class);
    private final ScheduledTaskRunMapper runMapper = mock(ScheduledTaskRunMapper.class);
    private final ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
    private final TaskTemplateMapper templateMapper = mock(TaskTemplateMapper.class);
    private final TaskRunStepMapper stepMapper = mock(TaskRunStepMapper.class);
    private final ScheduledTaskTargetMapper targetMapper = mock(ScheduledTaskTargetMapper.class);
    private final JsonMapper objectMapper = JsonMapper.builder().build();

    private NotificationEventService service;
    private UUID userId;
    private UUID tokenId;
    private UUID runId;
    private UUID taskId;
    private UUID templateId;

    @BeforeEach
    void setUp() {
        XyzwTokenCryptoProperties cryptoProperties = new XyzwTokenCryptoProperties(
                Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes()));
        service = new NotificationEventService(deliveryMapper, runMapper, taskMapper, templateMapper,
                stepMapper, targetMapper, new NotificationAccountRefHasher(cryptoProperties), objectMapper);
        userId = UUID.randomUUID();
        tokenId = UUID.randomUUID();
        runId = UUID.randomUUID();
        taskId = UUID.randomUUID();
        templateId = UUID.randomUUID();
        ScheduledTaskRunEntity run = new ScheduledTaskRunEntity();
        run.setId(runId);
        run.setTaskId(taskId);
        run.setStatus("FAILED");
        ScheduledTaskEntity task = new ScheduledTaskEntity();
        task.setId(taskId);
        task.setUserId(userId);
        task.setTemplateId(templateId);
        TaskTemplateEntity template = new TaskTemplateEntity();
        template.setId(templateId);
        template.setUserId(userId);
        template.setKind("daily_routine");
        when(runMapper.findById(runId)).thenReturn(run);
        when(taskMapper.findById(taskId)).thenReturn(task);
        when(templateMapper.findById(templateId)).thenReturn(template);
        when(targetMapper.findTokenIdsByTask(taskId, userId)).thenReturn(List.of(tokenId));
    }

    @Test
    void stepUnknownEventUsesStableKeyAndNeverLeaksTokenId() {
        TaskRunStepEntity step = new TaskRunStepEntity();
        step.setStepNo(1);
        step.setName("daily_routine");
        step.setStatus("UNKNOWN");
        when(stepMapper.findByRunId(runId)).thenReturn(List.of(step));

        service.enqueueStepUnknown(runId, 1, "daily_routine");

        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(deliveryMapper).enqueueForUser(eq(userId), eq("run:" + runId + ":step:1:unknown"),
                eq("STEP_UNKNOWN"), payload.capture());
        String json = payload.getValue();
        assertTrue(json.contains("\"event\":\"STEP_UNKNOWN\""));
        assertTrue(json.contains("\"accountRef\":\"acct_"));
        assertFalse(json.contains(tokenId.toString()));
        assertFalse(json.contains("credential"));
        assertFalse(json.contains("accountName"));
        assertFalse(json.contains("?p="));
    }

    @Test
    void runFailedEventUsesCheckpointErrorType() {
        TaskRunStepEntity step = new TaskRunStepEntity();
        step.setStepNo(2);
        step.setName("hang_up_claim");
        step.setStatus("UNKNOWN");
        step.setCheckpoint("{\"errorType\":\"GAME_SESSION_EXPIRED\"}");
        when(stepMapper.findByRunId(runId)).thenReturn(List.of(step));

        service.enqueueRunFailed(runId);

        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(deliveryMapper).enqueueForUser(eq(userId), eq("run:" + runId + ":failed"),
                eq("TASK_RUN_FAILED"), payload.capture());
        assertTrue(payload.getValue().contains("\"errorCode\":\"GAME_SESSION_EXPIRED\""));
        assertTrue(payload.getValue().contains("\"runId\":\"" + runId + "\""));
    }

    @Test
    void tokenExpiredEventUsesHashRefAndNeverLeaksTokenId() {
        service.enqueueTokenExpired(userId, tokenId, "200760");

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(deliveryMapper).enqueueForUser(eq(userId), key.capture(), eq("TOKEN_EXPIRED"), payload.capture());
        assertTrue(key.getValue().startsWith("token:" + tokenId + ":expired:"));
        assertTrue(payload.getValue().contains("\"event\":\"TOKEN_EXPIRED\""));
        assertTrue(payload.getValue().contains("\"consolePath\":\"/tokens\""));
        assertFalse(payload.getValue().contains(tokenId.toString()));
    }

    @Test
    void batchRunWithNullTaskIdResolvesBatchUserTemplateAndHashedAccountRef() {
        UUID batchRunId = UUID.randomUUID();
        UUID batchUserId = UUID.randomUUID();
        UUID firstToken = UUID.randomUUID();
        UUID failedToken = UUID.randomUUID();

        ScheduledTaskRunEntity batchRun = new ScheduledTaskRunEntity();
        batchRun.setId(batchRunId);
        batchRun.setTaskId(null);
        batchRun.setBatchUserId(batchUserId);
        batchRun.setStatus("FAILED");
        batchRun.setBatchConfig("""
                {"requestId":"%s","targetTokenIds":["%s","%s"],"actions":[{"action":"study_quiz","params":{}}]}
                """.formatted(UUID.randomUUID(), firstToken, failedToken));

        TaskRunStepEntity step = new TaskRunStepEntity();
        step.setStepNo(1);
        step.setName("study_quiz");
        step.setStatus("UNKNOWN");
        step.setCheckpoint("""
                {"action":"study_quiz","accounts":[
                  {"tokenId":"%s","status":"SUCCEEDED","metrics":{}},
                  {"tokenId":"%s","status":"UNKNOWN","metrics":{}}
                ]}
                """.formatted(firstToken, failedToken));

        when(runMapper.findById(batchRunId)).thenReturn(batchRun);
        when(stepMapper.findByRunId(batchRunId)).thenReturn(List.of(step));

        service.enqueueStepUnknown(batchRunId, 1, "study_quiz");
        service.enqueueRunFailed(batchRunId);

        ArgumentCaptor<String> unknownPayload = ArgumentCaptor.forClass(String.class);
        verify(deliveryMapper).enqueueForUser(eq(batchUserId), eq("run:" + batchRunId + ":step:1:unknown"),
                eq("STEP_UNKNOWN"), unknownPayload.capture());
        assertTrue(unknownPayload.getValue().contains("\"templateKind\":\"study_quiz\""));
        assertTrue(unknownPayload.getValue().contains("\"accountRef\":\"acct_"));
        assertFalse(unknownPayload.getValue().contains(firstToken.toString()));
        assertFalse(unknownPayload.getValue().contains(failedToken.toString()));

        ArgumentCaptor<String> failedPayload = ArgumentCaptor.forClass(String.class);
        verify(deliveryMapper).enqueueForUser(eq(batchUserId), eq("run:" + batchRunId + ":failed"),
                eq("TASK_RUN_FAILED"), failedPayload.capture());
        assertTrue(failedPayload.getValue().contains("\"templateKind\":\"study_quiz\""));
        assertTrue(failedPayload.getValue().contains("\"consolePath\":\"/tasks/runs/" + batchRunId + "\""));
        assertFalse(failedPayload.getValue().contains(failedToken.toString()));
    }

    @Test
    void enqueueFailureNeverBreaksCaller() {
        when(deliveryMapper.enqueueForUser(any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("db down"));
        assertDoesNotThrow(() -> service.enqueueTokenExpired(userId, tokenId, null));
    }
}
