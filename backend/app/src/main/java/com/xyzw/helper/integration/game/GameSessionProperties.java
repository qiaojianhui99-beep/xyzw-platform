package com.xyzw.helper.integration.game;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 游戏 WebSocket 会话配置（xyzw.game.*）。
 * 默认指向官方游戏接入点，测试环境可通过动态属性指向本地 Mock WSS 端点。
 */
@ConfigurationProperties(prefix = "xyzw.game")
public class GameSessionProperties {

    public static final String DEFAULT_WS_BASE_URL = "wss://xxz-xyzw.hortorgames.com/agent";
    public static final String DEFAULT_ALLOWED_WS_HOST = "xxz-xyzw.hortorgames.com";

    private String wsBaseUrl = DEFAULT_WS_BASE_URL;
    private List<String> allowedWsHosts = new ArrayList<>(List.of(DEFAULT_ALLOWED_WS_HOST));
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

    /** 绑定完成后归一化主机白名单；空列表回退到受控官方默认域名，显式通配符拒绝启动。 */
    @PostConstruct
    void normalizeAllowedWsHosts() {
        if (allowedWsHosts == null || allowedWsHosts.isEmpty()) {
            allowedWsHosts = new ArrayList<>(List.of(DEFAULT_ALLOWED_WS_HOST));
            return;
        }
        List<String> normalized = new ArrayList<>();
        for (String raw : allowedWsHosts) {
            if (raw == null) {
                continue;
            }
            for (String part : raw.split(",")) {
                String host = part.trim().toLowerCase(Locale.ROOT);
                if (host.isEmpty()) {
                    continue;
                }
                if (host.contains("*")) {
                    throw new IllegalStateException("xyzw.game.allowed-ws-hosts 不允许包含通配符: " + host);
                }
                if (host.contains("/") || host.contains("://") || host.contains("@")) {
                    throw new IllegalStateException("xyzw.game.allowed-ws-hosts 只能是主机名: " + host);
                }
                if (!normalized.contains(host)) {
                    normalized.add(host);
                }
            }
        }
        allowedWsHosts = normalized.isEmpty()
                ? new ArrayList<>(List.of(DEFAULT_ALLOWED_WS_HOST))
                : normalized;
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
