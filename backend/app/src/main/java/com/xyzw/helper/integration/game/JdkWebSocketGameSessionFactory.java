package com.xyzw.helper.integration.game;

import org.springframework.stereotype.Component;

import java.net.http.HttpClient;
import java.time.Duration;

/** 默认 JDK WebSocket 游戏会话工厂。 */
@Component
public class JdkWebSocketGameSessionFactory implements GameSessionFactory {

    private final HttpClient httpClient;
    private final GameSessionProperties properties;

    public JdkWebSocketGameSessionFactory(GameSessionProperties properties) {
        this.properties = properties;
        Duration connectTimeout = properties.getConnectTimeout() == null
                ? Duration.ofSeconds(10)
                : properties.getConnectTimeout();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .build();
    }

    @Override
    public GameSession open(GameCredentialParser.GameConnectionSpec spec) {
        return JdkWebSocketGameSession.connect(httpClient, spec, properties);
    }
}
