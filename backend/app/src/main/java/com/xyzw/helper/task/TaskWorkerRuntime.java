package com.xyzw.helper.task;

import com.xyzw.helper.config.RetentionProperties;
import com.xyzw.helper.notification.NotificationDispatchService;
import com.xyzw.helper.notification.NotificationProperties;
import com.xyzw.helper.service.RetentionCleanupService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Worker 后台轮询运行时：仅当 xyzw.worker.enabled=true 时启动。
 * 调度器、队列领取与租约回收分别按配置间隔运行；全部异常只记录日志不终止线程。
 */
@Component
public class TaskWorkerRuntime implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(TaskWorkerRuntime.class);
    private static final int MAX_RUNS_PER_POLL = 8;

    private final TaskWorkerProperties properties;
    private final TaskSchedulerService schedulerService;
    private final TaskWorkerService workerService;
    private final RedisAccountLockService accountLockService;
    private final RetentionProperties retentionProperties;
    private final RetentionCleanupService retentionCleanupService;
    private final NotificationProperties notificationProperties;
    private final NotificationDispatchService notificationDispatchService;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private ScheduledExecutorService executor;
    private String workerId;

    public TaskWorkerRuntime(TaskWorkerProperties properties, TaskSchedulerService schedulerService,
                             TaskWorkerService workerService, RedisAccountLockService accountLockService,
                             RetentionProperties retentionProperties,
                             RetentionCleanupService retentionCleanupService,
                             NotificationProperties notificationProperties,
                             NotificationDispatchService notificationDispatchService) {
        this.properties = properties;
        this.schedulerService = schedulerService;
        this.workerService = workerService;
        this.accountLockService = accountLockService;
        this.retentionProperties = retentionProperties;
        this.retentionCleanupService = retentionCleanupService;
        this.notificationProperties = notificationProperties;
        this.notificationDispatchService = notificationDispatchService;
    }

    @Override
    public void start() {
        properties.resolveCronZone();
        if (!properties.isEnabled() || !running.compareAndSet(false, true)) {
            return;
        }
        accountLockService.validateConfiguration();
        workerId = resolveWorkerId();
        executor = Executors.newScheduledThreadPool(5, r -> {
            Thread thread = new Thread(r, "xyzw-worker");
            thread.setDaemon(true);
            return thread;
        });
        long pollMs = Math.max(100, properties.getPollInterval().toMillis());
        long schedulerMs = Math.max(100, properties.getSchedulerInterval().toMillis());
        long leaseReapMs = Math.max(500, properties.getLeaseDuration().toMillis() / 3);

        if (!properties.isBatchOnly()) {
            executor.scheduleWithFixedDelay(() -> {
                try {
                    schedulerService.scheduleDueRuns();
                } catch (RuntimeException e) {
                    log.warn("Worker 调度扫描异常", e);
                }
            }, 0, schedulerMs, TimeUnit.MILLISECONDS);
        }

        executor.scheduleWithFixedDelay(() -> {
            try {
                workerService.reclaimExpiredRuns(OffsetDateTime.now());
            } catch (RuntimeException e) {
                log.warn("Worker 租约回收异常", e);
            }
        }, leaseReapMs, leaseReapMs, TimeUnit.MILLISECONDS);

        executor.scheduleWithFixedDelay(() -> {
            try {
                for (int i = 0; i < MAX_RUNS_PER_POLL; i++) {
                    if (!workerService.runOnce(workerId)) {
                        break;
                    }
                }
            } catch (RuntimeException e) {
                log.warn("Worker 领取执行异常", e);
            }
        }, 0, pollMs, TimeUnit.MILLISECONDS);

        if (retentionProperties.isEnabled()) {
            long retentionMs = Math.max(1000L, retentionProperties.getInterval().toMillis());
            executor.scheduleWithFixedDelay(() -> {
                try {
                    retentionCleanupService.runScheduled();
                } catch (RuntimeException e) {
                    log.warn("Worker 保留清理异常", e);
                }
            }, Math.min(retentionMs, 30_000L), retentionMs, TimeUnit.MILLISECONDS);
        }

        long dispatchMs = Math.max(1000L, notificationProperties.getDispatchInterval().toMillis());
        executor.scheduleWithFixedDelay(() -> {
            try {
                notificationDispatchService.dispatchScheduled();
            } catch (RuntimeException e) {
                log.warn("Worker 通知投递异常", e);
            }
        }, Math.min(dispatchMs, 5000L), dispatchMs, TimeUnit.MILLISECONDS);

        log.info("Task worker started id={}", workerId);
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        if (executor != null) {
            executor.shutdownNow();
        }
        log.info("Task worker stopped id={}", workerId);
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    public String workerId() {
        return workerId;
    }

    private String resolveWorkerId() {
        String configured = properties.getWorkerId();
        if (configured != null && !configured.isBlank()) {
            return configured.trim();
        }
        String host = "worker";
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (Exception ignored) {
            // 使用默认前缀
        }
        return host + "-" + ProcessHandle.current().pid() + "-"
                + UUID.randomUUID().toString().substring(0, 8);
    }
}
