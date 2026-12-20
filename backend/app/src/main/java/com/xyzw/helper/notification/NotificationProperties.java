package com.xyzw.helper.notification;

import jakarta.annotation.PostConstruct;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** Phase 8 P8-3.2 通知配置（xyzw.notification.*）。 */
@Data
@ConfigurationProperties(prefix = "xyzw.notification")
public class NotificationProperties {

    /** 仅本机联调 profile 可显式允许受控本地 HTTP；生产必须保持 false。 */
    private boolean allowLocalHttp = false;

    /** 每用户最多通知端点数量。 */
    private int maxEndpointsPerUser = 20;

    /** 通知投递扫描间隔。 */
    private Duration dispatchInterval = Duration.ofSeconds(10);

    /** 单次 Webhook 请求/连接超时。 */
    private Duration requestTimeout = Duration.ofSeconds(5);

    /** 总尝试次数（首次 + 5 次退避重试）。 */
    private int maxAttempts = 6;

    @PostConstruct
    void validate() {
        if (maxEndpointsPerUser <= 0 || maxEndpointsPerUser > 100) {
            throw new IllegalStateException("xyzw.notification.max-endpoints-per-user 必须在 1~100 之间");
        }
        if (dispatchInterval == null || dispatchInterval.isZero() || dispatchInterval.isNegative()) {
            throw new IllegalStateException("xyzw.notification.dispatch-interval 必须为正数");
        }
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalStateException("xyzw.notification.request-timeout 必须为正数");
        }
        if (maxAttempts < 1 || maxAttempts > 10) {
            throw new IllegalStateException("xyzw.notification.max-attempts 必须在 1~10 之间");
        }
    }
}
