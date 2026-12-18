package com.xyzw.helper.gameprotocol;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 游戏协议消息封装（对齐旧版 ProtoMsg 的核心读取语义）。
 * body 保留原始字节，按需 BON 解码；cmd 统一小写（与旧版 getter 行为一致）。
 */
public final class GameMessage {

    private final Map<String, Object> raw;
    private Object decodedBody;

    private GameMessage(Map<String, Object> raw) {
        this.raw = raw;
    }

    public static GameMessage fromRawMap(Map<?, ?> source) {
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            copy.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        Object cmd = copy.get("cmd");
        if (cmd instanceof String s) {
            copy.put("cmd", s.toLowerCase());
        }
        return new GameMessage(copy);
    }

    public static GameMessage of(String cmd, long ack, long seq, long time, Object body) {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("cmd", cmd);
        raw.put("ack", ack);
        raw.put("seq", seq);
        raw.put("time", time);
        raw.put("body", body);
        return new GameMessage(raw);
    }

    public Map<String, Object> raw() {
        return Collections.unmodifiableMap(raw);
    }

    public String cmd() {
        Object cmd = raw.get("cmd");
        return cmd instanceof String s ? s.toLowerCase() : null;
    }

    public long ack() {
        return asLong(raw.get("ack"));
    }

    public long seq() {
        return asLong(raw.get("seq"));
    }

    public int code() {
        return (int) asLong(raw.get("code"));
    }

    public long time() {
        return asLong(raw.get("time"));
    }

    public Object resp() {
        return raw.get("resp");
    }

    public Object error() {
        return raw.get("error");
    }

    public Object body() {
        return raw.get("body");
    }

    /** 返回 body 的原始字节；body 不是 byte[] 时返回 null。 */
    public byte[] bodyBytes() {
        return raw.get("body") instanceof byte[] bytes ? bytes : null;
    }

    /** 惰性 BON 解码 body；body 为空或不是字节时返回原始 body。 */
    public Object bodyData() {
        if (decodedBody != null || raw.get("body") == null) {
            return decodedBody != null ? decodedBody : raw.get("body");
        }
        Object body = raw.get("body");
        decodedBody = body instanceof byte[] bytes ? BonCodec.decode(bytes) : body;
        return decodedBody;
    }

    public Map<String, Object> toRawMap() {
        return new LinkedHashMap<>(raw);
    }

    private static long asLong(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        return 0L;
    }
}
