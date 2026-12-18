package com.xyzw.helper.integration.game;

import com.xyzw.helper.task.HangUpSlotCalculator;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 覆盖凭据解析、SSRF 白名单、日志脱敏与挂机槽位计算边界。 */
class GameCredentialParserAndHangUpTest {

    private final JsonMapper mapper = JsonMapper.builder().build();
    private static final String DEFAULT_WS = "wss://xxz-xyzw.hortorgames.com/agent";

    @Test
    void parsesJsonBase64AndPlainCredentialsWithoutLeakingInMaskedEndpoint() {
        String rawSecret = "secret-game-token-alpha-123456";
        String json = "{\"token\":\"" + rawSecret + "\",\"sessId\":123,\"connId\":456,\"isRestore\":0}";

        var fromJson = GameCredentialParser.parse(json, DEFAULT_WS, List.of(), mapper);
        assertEquals(rawSecret, fromJson.actualToken());
        assertTrue(fromJson.wsUri().toString().contains("p=" + rawSecret + "&e=x&lang=chinese"));
        assertEquals(DEFAULT_WS, fromJson.maskedEndpoint());
        assertFalse(fromJson.toString().contains(rawSecret));

        String b64 = "data:text/plain;base64," + Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
        var fromB64 = GameCredentialParser.parse(b64, DEFAULT_WS, List.of(), mapper);
        assertEquals(rawSecret, fromB64.actualToken());

        var fromPlain = GameCredentialParser.parse(rawSecret, DEFAULT_WS, List.of(), mapper);
        assertEquals(rawSecret, fromPlain.actualToken());
    }

    @Test
    void rejectsUntrustedCustomWsUrlToPreventSsrf() {
        String malicious = "{\"token\":\"secret-token-value-12345\",\"wsUrl\":\"ws://169.254.169.254/latest\"}";
        GameCommandFailedException ex = assertThrows(GameCommandFailedException.class,
                () -> GameCredentialParser.parse(malicious, DEFAULT_WS, List.of("xxz-xyzw.hortorgames.com"), mapper));
        assertTrue(ex.getMessage().contains("白名单"));
        assertFalse(ex.getMessage().contains("secret-token-value-12345"));

        String allowed = "{\"token\":\"secret-token-value-12345\",\"wsUrl\":\"wss://xxz-xyzw.hortorgames.com/custom?p=abc\"}";
        var spec = GameCredentialParser.parse(allowed, DEFAULT_WS, List.of("xxz-xyzw.hortorgames.com"), mapper);
        assertEquals("wss://xxz-xyzw.hortorgames.com/custom", spec.maskedEndpoint());
        assertFalse(spec.maskedEndpoint().contains("abc"));
    }

    @Test
    void calculatesHangUpSlotsUsingServerClockAndSequentialExpiry() {
        // checkTime=1000s, serverTime=1500s -> elapsed=500s
        // helper0 (300s) expired (elapsed left 200s); helper1 (300s) active; helper2 (300s) active -> active=2, remaining=2
        Map<String, Object> role = Map.of(
                "hangUp", Map.of(
                        "checkTime", 1000L,
                        "helpFriend", List.of(
                                Map.of("slot", 0, "helpTime", 300L),
                                Map.of("slot", 1, "helpTime", 300L),
                                Map.of("slot", 2, "helpTime", 300L)
                        )
                )
        );
        var state = HangUpSlotCalculator.calculate(role, 1_500_000L);
        assertEquals(2, state.active());
        assertEquals(2, state.remaining());

        // Invalid duplicate slot -> unavailable
        Map<String, Object> badRole = Map.of(
                "hangUp", Map.of(
                        "checkTime", 1000L,
                        "helpFriend", List.of(
                                Map.of("slot", 1, "helpTime", 300L),
                                Map.of("slot", 1, "helpTime", 300L)
                        )
                )
        );
        assertThrows(HangUpSlotCalculator.HangUpStateUnavailableException.class,
                () -> HangUpSlotCalculator.calculate(badRole, 1_500_000L));
        assertThrows(HangUpSlotCalculator.HangUpStateUnavailableException.class,
                () -> HangUpSlotCalculator.calculate(role, 0L));
    }
}
