package com.xyzw.helper.task;

import java.util.Map;

/** 单账号、单步骤内可用的业务操作，分别由 Worker 和测试桩实现。 */
interface BatchOps {
    Map<String, Object> send(String cmd, Map<String, Object> params);
    Map<String, Object> role();
    long serverTime();
    void log(String level, String message);
    void sleep(long ms);
    void formation(int teamId, String label, Runnable action);
    void fish(int count, int fishType, boolean claimExchange);
    void arena(int count, int formationId);

    default void metric(String key, long value) {
    }

    default void skip(String reason) {
        throw new ActionSkipped(reason);
    }
}
