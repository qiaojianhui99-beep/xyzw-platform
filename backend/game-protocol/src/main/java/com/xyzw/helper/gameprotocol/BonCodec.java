package com.xyzw.helper.gameprotocol;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * BON (Binary Object Notation) 编解码器（对齐旧版 src/utils/bonProtocol.js）。
 * 每次 encode/decode 使用独立缓冲区与字符串表，完全线程安全。
 *
 * <p>编号与 JS Number 语义对齐：int32 范围整数编码为 INT32；超出 int32 的整数（含整数值 Double）
 * 编码为 INT64；非整数 Double 编码为 FLOAT64。</p>
 */
public final class BonCodec {

    private static final int TAG_NULL = 0;
    private static final int TAG_INT32 = 1;
    private static final int TAG_INT64 = 2;
    private static final int TAG_FLOAT32 = 3;
    private static final int TAG_FLOAT64 = 4;
    private static final int TAG_STRING = 5;
    private static final int TAG_BOOLEAN = 6;
    private static final int TAG_BINARY = 7;
    private static final int TAG_MAP = 8;
    private static final int TAG_ARRAY = 9;
    private static final int TAG_DATETIME = 10;
    private static final int TAG_STRING_REF = 99;

    private BonCodec() {
    }

    public static byte[] encode(Object value) {
        Encoder encoder = new Encoder();
        encoder.encodeValue(value);
        return encoder.toByteArray();
    }

    /**
     * 解码一个 BON 值；空输入抛 ProtocolDecodeException（旧版会返回 null，这里作为坏帧拒绝）。
     * 要求整个字节数组恰好被一个 BON 值消费，拒绝截断、未知标记、非法回引与尾随垃圾。
     */
    public static Object decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new ProtocolDecodeException("Empty BON payload");
        }
        Decoder decoder = new Decoder(bytes);
        Object value = decoder.decodeValue();
        if (decoder.pos != bytes.length) {
            throw new ProtocolDecodeException(
                    "Trailing bytes after BON value: " + (bytes.length - decoder.pos));
        }
        return value;
    }

    private static final class Encoder {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream(256);
        private final Map<String, Integer> strMap = new HashMap<>();

        void encodeValue(Object value) {
            if (value == null) {
                out.write(TAG_NULL);
                return;
            }
            if (value instanceof Boolean b) {
                out.write(TAG_BOOLEAN);
                out.write(b ? 1 : 0);
                return;
            }
            if (value instanceof Integer || value instanceof Short || value instanceof Byte) {
                writeInt32Value(((Number) value).intValue());
                return;
            }
            if (value instanceof Long l) {
                long v = l;
                if (v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE) {
                    writeInt32Value((int) v);
                } else {
                    out.write(TAG_INT64);
                    writeInt64(v);
                }
                return;
            }
            if (value instanceof Float f) {
                out.write(TAG_FLOAT32);
                writeInt32(Float.floatToRawIntBits(f));
                return;
            }
            if (value instanceof Double d) {
                double v = d;
                if (isInt32Integral(v)) {
                    writeInt32Value((int) v);
                } else if (Double.isFinite(v) && Math.floor(v) == v
                        && v >= -9007199254740992d && v <= 9007199254740992d) {
                    // JS encodeNumber: 整数超出 int32 走 encodeLong(INT64)
                    out.write(TAG_INT64);
                    writeInt64((long) v);
                } else {
                    out.write(TAG_FLOAT64);
                    writeInt64(Double.doubleToRawLongBits(v));
                }
                return;
            }
            if (value instanceof Number n) {
                encodeValue(n.doubleValue());
                return;
            }
            if (value instanceof String s) {
                encodeString(s);
                return;
            }
            if (value instanceof byte[] bin) {
                out.write(TAG_BINARY);
                write7BitInt(bin.length);
                out.write(bin, 0, bin.length);
                return;
            }
            if (value instanceof Instant instant) {
                out.write(TAG_DATETIME);
                writeInt64(instant.toEpochMilli());
                return;
            }
            if (value instanceof List<?> list) {
                out.write(TAG_ARRAY);
                write7BitInt(list.size());
                for (Object item : list) {
                    encodeValue(item);
                }
                return;
            }
            if (value instanceof Map<?, ?> map) {
                out.write(TAG_MAP);
                List<Map.Entry<?, ?>> entries = new ArrayList<>(map.size());
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    Object key = entry.getKey();
                    if (key instanceof String ks && ks.startsWith("_")) {
                        continue;
                    }
                    entries.add(entry);
                }
                write7BitInt(entries.size());
                for (Map.Entry<?, ?> entry : entries) {
                    encodeValue(entry.getKey());
                    encodeValue(entry.getValue());
                }
                return;
            }
            throw new IllegalArgumentException("Unsupported BON value type: " + value.getClass().getName());
        }

        private void writeInt32Value(int v) {
            out.write(TAG_INT32);
            writeInt32(v);
        }

        private static boolean isInt32Integral(double v) {
            return Double.isFinite(v) && Math.floor(v) == v
                    && v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE;
        }

        private void encodeString(String s) {
            Integer existing = strMap.get(s);
            if (existing != null) {
                out.write(TAG_STRING_REF);
                write7BitInt(existing);
                return;
            }
            out.write(TAG_STRING);
            byte[] utf8 = s.getBytes(StandardCharsets.UTF_8);
            write7BitInt(utf8.length);
            out.write(utf8, 0, utf8.length);
            strMap.put(s, strMap.size());
        }

        private void writeInt32(int v) {
            out.write(v & 0xFF);
            out.write((v >>> 8) & 0xFF);
            out.write((v >>> 16) & 0xFF);
            out.write((v >>> 24) & 0xFF);
        }

        private void writeInt64(long v) {
            writeInt32((int) v);
            writeInt32((int) (v >>> 32));
        }

        private void write7BitInt(int v) {
            int n = v;
            while ((n & ~0x7F) != 0) {
                out.write((n & 0x7F) | 0x80);
                n >>>= 7;
            }
            out.write(n & 0x7F);
        }

        byte[] toByteArray() {
            return out.toByteArray();
        }
    }

    private static final class Decoder {
        private final byte[] data;
        private final List<String> strArr = new ArrayList<>();
        private int pos = 0;

        Decoder(byte[] data) {
            this.data = data;
        }

        Object decodeValue() {
            int tag = readUInt8();
            return switch (tag) {
                case TAG_NULL -> null;
                case TAG_INT32 -> readInt32();
                case TAG_INT64 -> readInt64();
                case TAG_FLOAT32 -> Float.intBitsToFloat(readInt32());
                case TAG_FLOAT64 -> Double.longBitsToDouble(readInt64());
                case TAG_STRING -> {
                    String s = readUtf();
                    strArr.add(s);
                    yield s;
                }
                case TAG_BOOLEAN -> {
                    int b = readUInt8();
                    yield b == 1;
                }
                case TAG_BINARY -> {
                    int len = read7BitInt();
                    if (len < 0) {
                        throw new ProtocolDecodeException("Negative BON binary length");
                    }
                    ensureAvailable(len);
                    byte[] copy = new byte[len];
                    System.arraycopy(data, pos, copy, 0, len);
                    pos += len;
                    yield copy;
                }
                case TAG_MAP -> {
                    int count = read7BitInt();
                    if (count < 0 || count > data.length) {
                        throw new ProtocolDecodeException("Invalid BON map size: " + count);
                    }
                    Map<Object, Object> map = new LinkedHashMap<>(Math.min(count, 1024));
                    for (int i = 0; i < count; i++) {
                        Object k = decodeValue();
                        Object v = decodeValue();
                        map.put(k, v);
                    }
                    yield map;
                }
                case TAG_ARRAY -> {
                    int len = read7BitInt();
                    if (len < 0 || len > data.length) {
                        throw new ProtocolDecodeException("Invalid BON array size: " + len);
                    }
                    List<Object> list = new ArrayList<>(Math.min(len, 1024));
                    for (int i = 0; i < len; i++) {
                        list.add(decodeValue());
                    }
                    yield list;
                }
                case TAG_DATETIME -> Instant.ofEpochMilli(readInt64());
                case TAG_STRING_REF -> {
                    int idx = read7BitInt();
                    if (idx < 0 || idx >= strArr.size()) {
                        throw new ProtocolDecodeException("Invalid BON string ref index: " + idx);
                    }
                    yield strArr.get(idx);
                }
                default -> throw new ProtocolDecodeException("Unknown BON tag: " + tag);
            };
        }

        private void ensureAvailable(int n) {
            if (n < 0 || n > data.length - pos) {
                throw new ProtocolDecodeException("Unexpected end of BON stream");
            }
        }

        private int readUInt8() {
            ensureAvailable(1);
            return data[pos++] & 0xFF;
        }

        private int readInt32() {
            ensureAvailable(4);
            int b0 = data[pos++] & 0xFF;
            int b1 = data[pos++] & 0xFF;
            int b2 = data[pos++] & 0xFF;
            int b3 = data[pos++] & 0xFF;
            return b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
        }

        private long readInt64() {
            long lo = readInt32() & 0xFFFFFFFFL;
            long hi = readInt32();
            return lo | (hi << 32);
        }

        private int read7BitInt() {
            int value = 0;
            int shift = 0;
            int count = 0;
            int b;
            do {
                if (count++ >= 5) {
                    throw new ProtocolDecodeException("Format_Bad7BitInt32");
                }
                b = readUInt8();
                value |= (b & 0x7F) << shift;
                shift += 7;
            } while ((b & 0x80) != 0);
            return value;
        }

        private String readUtf() {
            int len = read7BitInt();
            if (len == 0) {
                return "";
            }
            ensureAvailable(len);
            byte[] slice = new byte[len];
            System.arraycopy(data, pos, slice, 0, len);
            pos += len;
            try {
                return StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(slice))
                        .toString();
            } catch (CharacterCodingException e) {
                throw new ProtocolDecodeException("Invalid UTF-8 in BON string", e);
            }
        }
    }
}
