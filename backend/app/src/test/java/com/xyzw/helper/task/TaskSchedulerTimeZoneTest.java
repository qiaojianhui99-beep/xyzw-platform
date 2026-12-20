package com.xyzw.helper.task;

import com.xyzw.helper.mapper.ScheduledTaskMapper;
import com.xyzw.helper.mapper.ScheduledTaskRunMapper;
import com.xyzw.helper.model.entity.ScheduledTaskEntity;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.times;

class TaskSchedulerTimeZoneTest {

    @Test
    void shanghaiCronProducesUtcAbsoluteInstantForEightAm() {
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        ScheduledTaskRunMapper runMapper = mock(ScheduledTaskRunMapper.class);
        TaskWorkerProperties properties = new TaskWorkerProperties();
        properties.setCronZone("Asia/Shanghai");
        TaskSchedulerService service = new TaskSchedulerService(taskMapper, runMapper, properties,
                Clock.fixed(Instant.parse("2026-12-19T00:05:00Z"), ZoneOffset.UTC));

        ScheduledTaskEntity task = task("0 0 8 * * *", OffsetDateTime.parse("2026-12-18T00:00:00Z"));
        when(taskMapper.findEnabled()).thenReturn(List.of(task));
        when(runMapper.findMaxScheduledFor(task.getId())).thenReturn(null);
        when(runMapper.insertRunIfAbsent(any(), eq(task.getId()), any())).thenReturn(1);

        assertEquals(1, service.scheduleDueRuns(OffsetDateTime.parse("2026-12-19T00:05:00Z")));

        ArgumentCaptor<OffsetDateTime> captor = ArgumentCaptor.forClass(OffsetDateTime.class);
        verify(runMapper).insertRunIfAbsent(any(), eq(task.getId()), captor.capture());
        assertEquals(Instant.parse("2026-12-19T00:00:00Z"), captor.getValue().toInstant());
    }

    @Test
    void utcZoneInterpretsSameCronAsEightUtc() {
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        ScheduledTaskRunMapper runMapper = mock(ScheduledTaskRunMapper.class);
        TaskWorkerProperties properties = new TaskWorkerProperties();
        properties.setCronZone("UTC");
        TaskSchedulerService service = new TaskSchedulerService(taskMapper, runMapper, properties,
                Clock.fixed(Instant.parse("2026-12-19T08:05:00Z"), ZoneOffset.UTC));

        ScheduledTaskEntity task = task("0 0 8 * * *", OffsetDateTime.parse("2026-12-18T00:00:00Z"));
        when(taskMapper.findEnabled()).thenReturn(List.of(task));
        when(runMapper.findMaxScheduledFor(task.getId())).thenReturn(null);
        when(runMapper.insertRunIfAbsent(any(), eq(task.getId()), any())).thenReturn(1);

        assertEquals(2, service.scheduleDueRuns(OffsetDateTime.parse("2026-12-19T08:05:00Z")));

        ArgumentCaptor<OffsetDateTime> captor = ArgumentCaptor.forClass(OffsetDateTime.class);
        verify(runMapper, times(2)).insertRunIfAbsent(any(), eq(task.getId()), captor.capture());
        assertEquals(Instant.parse("2026-12-19T08:00:00Z"),
                captor.getAllValues().get(1).toInstant());
    }

    @Test
    void invalidCronZoneIsRejectedAtConfigurationValidation() {
        TaskWorkerProperties properties = new TaskWorkerProperties();
        properties.setCronZone("");
        assertThrows(IllegalStateException.class, properties::validateCronZone);

        properties.setCronZone("Mars/Olympus");
        assertThrows(IllegalStateException.class, properties::validateCronZone);
    }

    @Test
    void catchUpLimitIsApplied() {
        ScheduledTaskMapper taskMapper = mock(ScheduledTaskMapper.class);
        ScheduledTaskRunMapper runMapper = mock(ScheduledTaskRunMapper.class);
        TaskWorkerProperties properties = new TaskWorkerProperties();
        properties.setCronZone("UTC");
        properties.setMaxCatchUpPerTask(2);
        ScheduledTaskEntity task = task("* * * * * *", OffsetDateTime.parse("2026-12-19T00:00:00Z"));
        when(taskMapper.findEnabled()).thenReturn(List.of(task));
        when(runMapper.findMaxScheduledFor(task.getId())).thenReturn(null);
        when(runMapper.insertRunIfAbsent(any(), eq(task.getId()), any())).thenReturn(1);

        TaskSchedulerService service = new TaskSchedulerService(taskMapper, runMapper, properties,
                Clock.fixed(Instant.parse("2026-12-19T00:00:10Z"), ZoneOffset.UTC));
        assertEquals(2, service.scheduleDueRuns(OffsetDateTime.parse("2026-12-19T00:00:10Z")));
        verify(runMapper, times(2)).insertRunIfAbsent(any(), eq(task.getId()), any());
    }

    private static ScheduledTaskEntity task(String cron, OffsetDateTime createdAt) {
        ScheduledTaskEntity task = new ScheduledTaskEntity();
        task.setId(java.util.UUID.randomUUID());
        task.setCron(cron);
        task.setStatus("ENABLED");
        task.setCreatedAt(createdAt);
        return task;
    }
}
