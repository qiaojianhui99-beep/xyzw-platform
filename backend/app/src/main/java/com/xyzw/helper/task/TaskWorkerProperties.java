package com.xyzw.helper.task;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** Phase 5 Worker 配置（xyzw.worker.*）；API 进程默认关闭，Worker profile / 环境变量开启。 */
@Data
@ConfigurationProperties(prefix = "xyzw.worker")
public class TaskWorkerProperties {

    /** 是否启动后台轮询（调度生成 Run、领取执行、租约回收）。 */
    private boolean enabled = false;

    /** Worker 标识；为空时自动生成 hostname-pid-uuid。 */
    private String workerId = "";

    /** 领取队列轮询间隔。 */
    private Duration pollInterval = Duration.ofSeconds(1);

    /** 调度器扫描 cron 生成 Run 的间隔。 */
    private Duration schedulerInterval = Duration.ofSeconds(30);

    /** 租约时长；执行期间按 leaseDuration / 3 续租。 */
    private Duration leaseDuration = Duration.ofSeconds(30);

    /** 单次调度扫描每个计划最多补生成多少个错过的 Run。 */
    private int maxCatchUpPerTask = 100;
}
