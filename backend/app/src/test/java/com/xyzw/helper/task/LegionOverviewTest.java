package com.xyzw.helper.task;

import org.junit.jupiter.api.Test;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LegionOverviewTest {
    @Test void onlyRealPointsAndAnonymousAggregateAreReported() {
        var ops = mock(BatchOps.class);
        when(ops.serverTime()).thenReturn(OffsetDateTime.parse("2026-12-26T20:04:00+08:00").toInstant().toEpochMilli());
        when(ops.role()).thenReturn(Map.of("roleId", 44));
        var building = Map.of("position", Map.of("x", 2, "y", 5), "type", 4, "belongsLegionId", 76199);
        when(ops.send("legion_getbattlefield", Map.of())).thenReturn(Map.of("battlefield",
                Map.of("buildingData", Map.of("b", building))));
        when(ops.send("legionwar_getdetails", Map.of("date", "2026/12/26"))).thenReturn(Map.of(
                "roleDetailsList", List.of(Map.of("roleId", 44, "name", "private", "winCnt", 3,
                        "loseCnt", 1, "buildingCnt", 2))));
        LegionOverview.read(ops);
        verify(ops).log("INFO", "盐场点位 [[2,5,1,4]]");
        verify(ops).log(eq("INFO"), argThat(s -> s.contains("my_winCnt") && s.contains("members")));
        verify(ops, never()).log(anyString(), contains("private"));
        verify(ops, never()).log(anyString(), contains("76199"));
    }

    @Test void offlineShowsLastMatchWithoutRequestingLiveMap() {
        var ops = mock(BatchOps.class);
        when(ops.role()).thenReturn(Map.of());
        when(ops.serverTime()).thenReturn(OffsetDateTime.parse("2026-12-28T10:00:00+08:00").toInstant().toEpochMilli());
        LegionOverview.read(ops);
        verify(ops).send("legionwar_getdetails", Map.of("date", "2026/12/27"));
        verify(ops, never()).send(eq("legion_getbattlefield"), any());
        assertFalse(LegionOverview.open(OffsetDateTime.parse("2026-12-28T10:00:00+08:00")));
    }
}
