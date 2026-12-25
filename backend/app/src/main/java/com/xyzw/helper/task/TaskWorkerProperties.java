package com.xyzw.helper.task;

import jakarta.annotation.PostConstruct;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.ZoneId;

/** Phase 5 Worker 配置（xyzw.worker.*）；API 进程默认关闭，Worker profile / 环境变量开启。 */
@Data
@ConfigurationProperties(prefix = "xyzw.worker")
public class TaskWorkerProperties {

    /** 是否启动后台轮询（调度生成 Run、领取执行、租约回收）。 */
    private boolean enabled = false;

    /** 仅消费单次批量执行，跳过定时计划扫描及其队列。 */
    private boolean batchOnly = false;

    /** Worker 标识；为空时自动生成 hostname-pid-uuid。 */
    private String workerId = "";

    /** Cron 表达式解释时区；必须显式配置，默认按业务期望的中国标准时间。 */
    private String cronZone = "Asia/Shanghai";

    /** 领取队列轮询间隔。 */
    private Duration pollInterval = Duration.ofSeconds(1);

    /** 调度器扫描 cron 生成 Run 的间隔。 */
    private Duration schedulerInterval = Duration.ofSeconds(30);

    /** 租约时长；执行期间按 leaseDuration / 3 续租。 */
    private Duration leaseDuration = Duration.ofSeconds(30);

    /** 单次调度扫描每个计划最多补生成多少个错过的 Run。 */
    private int maxCatchUpPerTask = 100;

    /** 跨 Worker 同账号互斥锁配置。 */
    private AccountLock accountLock = new AccountLock();

    /** Spring 配置绑定完成后立即校验时区，避免非法配置拖到调度线程才暴露。 */
    @PostConstruct
    void validateCronZone() {
        resolveCronZone();
    }

    @Data
    public static class AccountLock {
        private boolean enabled = true;
        private Duration ttl = Duration.ofSeconds(60);
        private Duration renewInterval = Duration.ofSeconds(20);
        private Duration acquireTimeout = Duration.ofSeconds(30);
        private Duration retryInterval = Duration.ofMillis(500);
    }

    public ZoneId resolveCronZone() {
        String value = cronZone == null ? "" : cronZone.trim();
        if (value.isEmpty()) {
            throw new IllegalStateException("xyzw.worker.cron-zone 不能为空");
        }
        try {
            return ZoneId.of(value);
        } catch (DateTimeException e) {
            throw new IllegalStateException("xyzw.worker.cron-zone 非法: " + value, e);
        }
    }
}
