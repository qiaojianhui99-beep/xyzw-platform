package com.xyzw.helper.config;

import jakarta.annotation.PostConstruct;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** Phase 8 P8-3.3 历史运行记录与审计日志保留治理配置（xyzw.retention.*）。 */
@Data
@ConfigurationProperties(prefix = "xyzw.retention")
public class RetentionProperties {

    /** 是否启用定时清理；默认关闭，显式开启后仅在 Worker 生效。 */
    private boolean enabled = false;

    /** 终态 Run（含级联 Step/Log）保留天数。 */
    private int runDays = 30;

    /** 审计日志保留天数。 */
    private int auditDays = 180;

    /** 每批删除条数。 */
    private int batchSize = 1000;

    /** 批次之间的短暂间隔毫秒，避免长锁表。 */
    private long pauseMs = 100L;

    /** 仅统计候选数量并记录日志，不实际删除。 */
    private boolean dryRun = false;

    /** 清理扫描间隔。 */
    private Duration interval = Duration.ofHours(1);

    @PostConstruct
    void validate() {
        if (runDays <= 0 || auditDays <= 0) {
            throw new IllegalStateException("xyzw.retention.run-days 与 audit-days 必须为正整数");
        }
        if (batchSize <= 0 || batchSize > 10_000) {
            throw new IllegalStateException("xyzw.retention.batch-size 必须在 1~10000 之间");
        }
        if (pauseMs < 0) {
            throw new IllegalStateException("xyzw.retention.pause-ms 不能为负数");
        }
        if (interval == null || interval.isZero() || interval.isNegative()) {
            throw new IllegalStateException("xyzw.retention.interval 必须为正数");
        }
    }
}
