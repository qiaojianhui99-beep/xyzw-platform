package com.xyzw.helper.gameprotocol;

/**
 * 协议帧 / BON 数据格式错误。坏帧必须显式抛出，禁止静默返回 null 被上层当作合法消息。
 */
public class ProtocolDecodeException extends RuntimeException {

    public ProtocolDecodeException(String message) {
        super(message);
    }

    public ProtocolDecodeException(String message, Throwable cause) {
        super(message, cause);
    }
}
