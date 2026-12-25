package com.xyzw.helper.task;

/** 已完成或不满足前置条件，后续账号仍可执行。 */
final class ActionSkipped extends RuntimeException {
    ActionSkipped(String reason) {
        super(reason);
    }
}
