package com.xyzw.helper.integration.game;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameSessionPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class);

    @Test
    void bindsCommaSeparatedHostsAndDurationValues() {
        contextRunner.withPropertyValues(
                        "xyzw.game.allowed-ws-hosts=Official.Example.COM, backup.example.com",
                        "xyzw.game.command-delay=500ms",
                        "xyzw.game.max-concurrent-sessions=4")
                .run(context -> {
                    assertFalse(context.getStartupFailure() != null);
                    GameSessionProperties properties = context.getBean(GameSessionProperties.class);
                    assertEquals(java.util.List.of("official.example.com", "backup.example.com"),
                            properties.getAllowedWsHosts());
                    assertEquals(Duration.ofMillis(500), properties.getCommandDelay());
                    assertEquals(4, properties.getMaxConcurrentSessions());
                });
    }

    @Test
    void acceptsNumericMillisecondsForCommandDelay() {
        contextRunner.withPropertyValues("xyzw.game.command-delay=500")
                .run(context -> {
                    assertFalse(context.getStartupFailure() != null);
                    assertEquals(Duration.ofMillis(500), context.getBean(GameSessionProperties.class).getCommandDelay());
                });
    }

    @Test
    void emptyHostListFallsBackToOfficialHost() {
        contextRunner.withPropertyValues("xyzw.game.allowed-ws-hosts=")
                .run(context -> {
                    assertFalse(context.getStartupFailure() != null);
                    assertEquals(java.util.List.of(GameSessionProperties.DEFAULT_ALLOWED_WS_HOST),
                            context.getBean(GameSessionProperties.class).getAllowedWsHosts());
                });
    }

    @Test
    void wildcardHostIsRejectedAtStartup() {
        contextRunner.withPropertyValues("xyzw.game.allowed-ws-hosts=*")
                .run(context -> assertTrue(context.getStartupFailure() != null));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(GameSessionProperties.class)
    static class TestConfig {
    }
}
