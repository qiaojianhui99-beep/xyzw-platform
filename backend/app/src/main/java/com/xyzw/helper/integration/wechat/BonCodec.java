package com.xyzw.helper.integration.wechat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * BON (Binary Object Notation) 编解码器（对齐原版 bonProtocol.js）。
 * 每次 encode/decode 均使用独立缓冲区与字符串表，完全线程安全。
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

    public static Object decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        return new Decoder(bytes).decodeValue();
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
                out.write(TAG_INT32);
                writeInt32(((Number) value).intValue());
                return;
            }
            if (value instanceof Long l) {
                long v = l;
                if (v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE) {
                    out.write(TAG_INT32);
                    writeInt32((int) v);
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
                if (Double.isFinite(v) && Math.floor(v) == v && v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE) {
                    out.write(TAG_INT32);
                    writeInt32((int) v);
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
            if (pos >= data.length) {
                return null;
            }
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
                case TAG_BOOLEAN -> readUInt8() == 1;
                case TAG_BINARY -> {
                    int len = read7BitInt();
                    byte[] copy = new byte[len];
                    ensureAvailable(len);
                    System.arraycopy(data, pos, copy, 0, len);
                    pos += len;
                    yield copy;
                }
                case TAG_MAP -> {
                    int count = read7BitInt();
                    Map<Object, Object> map = new LinkedHashMap<>(count);
                    for (int i = 0; i < count; i++) {
                        Object k = decodeValue();
                        Object v = decodeValue();
                        map.put(k, v);
                    }
                    yield map;
                }
                case TAG_ARRAY -> {
                    int len = read7BitInt();
                    List<Object> list = new ArrayList<>(len);
                    for (int i = 0; i < len; i++) {
                        list.add(decodeValue());
                    }
                    yield list;
                }
                case TAG_DATETIME -> Instant.ofEpochMilli(readInt64());
                case TAG_STRING_REF -> {
                    int idx = read7BitInt();
                    if (idx < 0 || idx >= strArr.size()) {
                        throw new IllegalArgumentException("Invalid BON string ref index: " + idx);
                    }
                    yield strArr.get(idx);
                }
                default -> null;
            };
        }

        private void ensureAvailable(int n) {
            if (n < 0 || pos + n > data.length) {
                throw new IllegalArgumentException("Unexpected end of BON stream");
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
                    throw new IllegalArgumentException("Format_Bad7BitInt32");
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
            String s = new String(data, pos, len, StandardCharsets.UTF_8);
            pos += len;
            return s;
        }
    }
}
