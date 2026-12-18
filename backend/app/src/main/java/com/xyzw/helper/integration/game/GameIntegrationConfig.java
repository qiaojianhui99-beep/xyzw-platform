package com.xyzw.helper.integration.game;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(GameSessionProperties.class)
public class GameIntegrationConfig {
}
