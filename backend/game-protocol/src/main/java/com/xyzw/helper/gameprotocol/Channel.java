package com.xyzw.helper.gameprotocol;

import java.util.Locale;

/** 游戏协议加密通道（对齐旧版 bonProtocol.js 的 lx / x / xtm 与 auto 自动识别）。 */
public enum Channel {
    LX("lx"),
    X("x"),
    XTM("xtm"),
    /** 旧版默认封装：加密固定走 x，解密按帧头自动识别。 */
    AUTO("auto");

    private final String wireName;

    Channel(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }

    public static Channel fromWireName(String name) {
        if (name == null || name.isBlank()) {
            return AUTO;
        }
        String normalized = name.trim().toLowerCase(Locale.ROOT);
        for (Channel channel : values()) {
            if (channel.wireName.equals(normalized)) {
                return channel;
            }
        }
        return AUTO;
    }
}
