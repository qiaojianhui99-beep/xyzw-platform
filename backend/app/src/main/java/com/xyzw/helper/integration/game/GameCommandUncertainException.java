package com.xyzw.helper.integration.game;

/**
 * 结果不确定异常：命令报文已写入游戏 WebSocket 后才出现超时或连接断开。
 * Worker 必须将其映射为步骤 UNKNOWN 并停止后续执行，严禁盲目重发有副作用的命令。
 */
public class GameCommandUncertainException extends GameCommandException {

    public GameCommandUncertainException(String message) {
        super(message);
    }

    public GameCommandUncertainException(String message, Throwable cause) {
        super(message, cause);
    }
}
