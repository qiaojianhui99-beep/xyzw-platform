package com.xyzw.helper.metrics;

import com.xyzw.helper.mapper.ScheduledTaskRunMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * xyzw_task_queue_pending 的有界缓存来源：
 * - 每 5 秒最多查询一次 scheduled_task_runs 的 PENDING 数量；
 * - 查询失败时保留上一成功值并告警；从未成功时返回 NaN，绝不把失败伪装成 0。
 */
@Component
public class PendingQueueGauge implements Supplier<Number> {

    private static final Logger log = LoggerFactory.getLogger(PendingQueueGauge.class);
    private static final long MIN_REFRESH_NANOS = Duration.ofSeconds(5).toNanos();
    private static final long WARN_INTERVAL_NANOS = Duration.ofSeconds(60).toNanos();

    private final ScheduledTaskRunMapper runMapper;
    private final LongSupplier nanoClock;
    private final AtomicReference<Double> lastSuccess = new AtomicReference<>();
    private volatile long lastAttemptNanos = Long.MIN_VALUE;
    private volatile long lastWarnNanos = Long.MIN_VALUE;

    @Autowired
    public PendingQueueGauge(ScheduledTaskRunMapper runMapper) {
        this(runMapper, System::nanoTime);
    }

    PendingQueueGauge(ScheduledTaskRunMapper runMapper, LongSupplier nanoClock) {
        this.runMapper = runMapper;
        this.nanoClock = nanoClock;
    }

    @Override
    public Number get() {
        long now = nanoClock.getAsLong();
        if (lastAttemptNanos != Long.MIN_VALUE && now - lastAttemptNanos < MIN_REFRESH_NANOS) {
            return currentValue();
        }
        synchronized (this) {
            now = nanoClock.getAsLong();
            if (lastAttemptNanos != Long.MIN_VALUE && now - lastAttemptNanos < MIN_REFRESH_NANOS) {
                return currentValue();
            }
            lastAttemptNanos = now;
            try {
                long count = runMapper.countPendingRuns();
                lastSuccess.set((double) count);
                return count;
            } catch (RuntimeException e) {
                if (lastWarnNanos == Long.MIN_VALUE || now - lastWarnNanos >= WARN_INTERVAL_NANOS) {
                    lastWarnNanos = now;
                    log.warn("队列 PENDING 指标刷新失败，{}",
                            lastSuccess.get() == null ? "保持 NaN" : "保留上次成功值");
                }
                return currentValue();
            }
        }
    }

    private double currentValue() {
        Double value = lastSuccess.get();
        return value == null ? Double.NaN : value;
    }
}
