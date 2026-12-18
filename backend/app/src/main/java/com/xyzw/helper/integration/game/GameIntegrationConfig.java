package com.xyzw.helper.integration.game;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableConfigurationProperties(GameSessionProperties.class)
public class GameIntegrationConfig {

    @Bean
    @ConditionalOnMissingBean(OfficialConfigFetcher.class)
    public OfficialConfigFetcher officialConfigFetcher(ObjectMapper objectMapper) {
        return new HttpOfficialConfigFetcher(objectMapper);
    }
}
