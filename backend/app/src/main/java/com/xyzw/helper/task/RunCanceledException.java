package com.xyzw.helper.task;

/** Run 在步骤边界/等待期间被取消或租约丢失，Worker 应停止执行。 */
public class RunCanceledException extends RuntimeException {
    public RunCanceledException(String message) {
        super(message);
    }
}
