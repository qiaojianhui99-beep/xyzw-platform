package com.xyzw.helper.task;

import java.util.UUID;

/** Worker 与 API（SSE）共享的 Redis Pub/Sub 频道命名。 */
public final class TaskEventChannels {

    private TaskEventChannels() {
    }

    public static String runEvents(UUID runId) {
        return "xyzw:task-run:events:" + runId;
    }
}
