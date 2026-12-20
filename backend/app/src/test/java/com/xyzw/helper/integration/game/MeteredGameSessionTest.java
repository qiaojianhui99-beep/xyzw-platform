package com.xyzw.helper.integration.game;

import com.xyzw.helper.metrics.XyzwMetrics;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MeteredGameSessionTest {

    @Test
    void classifiesAllCommandOutcomesWithoutLeakingInputs() {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        XyzwMetrics metrics = new XyzwMetrics(registry);

        GameSession success = mock(GameSession.class);
        when(success.send(any(), anyMap(), any())).thenReturn(
                new GameCommandResult("role_getroleinfo", 1, 0, 1, Map.of(), Map.of()));
        new MeteredGameSession(success, metrics).send("role_getroleinfo", Map.of(), Duration.ofSeconds(1));

        GameSession businessError = mock(GameSession.class);
        when(businessError.send(any(), anyMap(), any()))
                .thenThrow(new GameCommandFailedException(200760, "session expired"));
        assertThrows(GameCommandFailedException.class,
                () -> new MeteredGameSession(businessError, metrics)
                        .send("role_getroleinfo", Map.of(), Duration.ofSeconds(1)));

        GameSession unknownCode = mock(GameSession.class);
        when(unknownCode.send(any(), anyMap(), any()))
                .thenThrow(new GameCommandFailedException(888888, "unknown"));
        assertThrows(GameCommandFailedException.class,
                () -> new MeteredGameSession(unknownCode, metrics)
                        .send("role_getroleinfo", Map.of(), Duration.ofSeconds(1)));

        GameSession uncertain = mock(GameSession.class);
        when(uncertain.send(any(), anyMap(), any()))
                .thenThrow(new GameCommandUncertainException("timeout"));
        assertThrows(GameCommandUncertainException.class,
                () -> new MeteredGameSession(uncertain, metrics)
                        .send("task_claimdailypoint", Map.of(), Duration.ofSeconds(1)));

        GameSession transport = mock(GameSession.class);
        when(transport.send(any(), anyMap(), any()))
                .thenThrow(new GameCommandFailedException("connection closed"));
        assertThrows(GameCommandFailedException.class,
                () -> new MeteredGameSession(transport, metrics)
                        .send("role_getroleinfo", Map.of(), Duration.ofSeconds(1)));

        String scrape = registry.scrape();
        assertTrue(scrape.contains("xyzw_game_command_duration_seconds_count{command=\"role_getroleinfo\",outcome=\"success\"} 1"));
        assertTrue(scrape.contains("xyzw_game_command_duration_seconds_count{command=\"role_getroleinfo\",outcome=\"business_error\"} 2"));
        assertTrue(scrape.contains("xyzw_game_command_duration_seconds_count{command=\"role_getroleinfo\",outcome=\"transport_error\"} 1"));
        assertTrue(scrape.contains("xyzw_game_command_duration_seconds_count{command=\"task_claimdailypoint\",outcome=\"uncertain\"} 1"));
        assertTrue(scrape.contains("xyzw_game_command_errors_total{command=\"role_getroleinfo\",error_code=\"200760\"} 1.0"));
        assertTrue(scrape.contains("xyzw_game_command_errors_total{command=\"role_getroleinfo\",error_code=\"other\"} 2.0"));
        assertTrue(scrape.contains("xyzw_game_command_errors_total{command=\"task_claimdailypoint\",error_code=\"other\"} 1.0"));
    }
}
