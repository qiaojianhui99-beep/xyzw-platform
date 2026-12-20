package com.xyzw.helper.metrics;

import com.xyzw.helper.integration.game.GameSessionManager;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 注册两个无标签 Gauge；其余 4 个指标由 XyzwMetrics 按固定标签集按需登记。 */
@Configuration
public class MetricsConfig {

    @Bean
    public Gauge xyzwTaskQueuePendingGauge(MeterRegistry registry, PendingQueueGauge pendingQueueGauge) {
        return Gauge.builder(XyzwMetrics.QUEUE_PENDING_GAUGE, pendingQueueGauge,
                        gauge -> gauge.get().doubleValue())
                .description("scheduled_task_runs 中 PENDING 数量（查询失败保留上次成功值）")
                .register(registry);
    }

    @Bean
    public Gauge xyzwGameSessionsActiveGauge(MeterRegistry registry, GameSessionManager sessionManager) {
        return Gauge.builder(XyzwMetrics.GAME_SESSIONS_ACTIVE_GAUGE, sessionManager,
                        GameSessionManager::activeSessionCount)
                .description("当前 Worker 内活跃游戏 WSS 会话数")
                .register(registry);
    }
}
