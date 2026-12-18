package com.xyzw.helper.integration.game;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 游戏 WebSocket 会话配置（xyzw.game.*）。
 * 默认指向官方游戏接入点，测试环境可通过动态属性指向本地 Mock WSS 端点。
 */
@ConfigurationProperties(prefix = "xyzw.game")
public class GameSessionProperties {

    private String wsBaseUrl = "wss://xxz-xyzw.hortorgames.com/agent";
    private List<String> allowedWsHosts = new ArrayList<>(List.of("xxz-xyzw.hortorgames.com"));
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration commandTimeout = Duration.ofSeconds(8);
    private Duration heartbeatInitialDelay = Duration.ofSeconds(3);
    private Duration heartbeatInterval = Duration.ofSeconds(5);
    private Duration commandDelay = Duration.ofMillis(500);
    private int maxConcurrentSessions = 2;

    public String getWsBaseUrl() {
        return wsBaseUrl;
    }

    public void setWsBaseUrl(String wsBaseUrl) {
        this.wsBaseUrl = wsBaseUrl;
    }

    public List<String> getAllowedWsHosts() {
        return allowedWsHosts;
    }

    public void setAllowedWsHosts(List<String> allowedWsHosts) {
        this.allowedWsHosts = allowedWsHosts == null ? new ArrayList<>() : new ArrayList<>(allowedWsHosts);
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getCommandTimeout() {
        return commandTimeout;
    }

    public void setCommandTimeout(Duration commandTimeout) {
        this.commandTimeout = commandTimeout;
    }

    public Duration getHeartbeatInitialDelay() {
        return heartbeatInitialDelay;
    }

    public void setHeartbeatInitialDelay(Duration heartbeatInitialDelay) {
        this.heartbeatInitialDelay = heartbeatInitialDelay;
    }

    public Duration getHeartbeatInterval() {
        return heartbeatInterval;
    }

    public void setHeartbeatInterval(Duration heartbeatInterval) {
        this.heartbeatInterval = heartbeatInterval;
    }

    public Duration getCommandDelay() {
        return commandDelay;
    }

    public void setCommandDelay(Duration commandDelay) {
        this.commandDelay = commandDelay;
    }

    public int getMaxConcurrentSessions() {
        return maxConcurrentSessions;
    }

    public void setMaxConcurrentSessions(int maxConcurrentSessions) {
        this.maxConcurrentSessions = maxConcurrentSessions;
    }
}
