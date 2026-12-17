package com.xyzw.helper.integration.wechat;

import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorInputStream;
import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorOutputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Map;

/**
 * 游戏协议外层信封编解码器（对齐原版 bonProtocol.js 的 lx / x 与 g_utils.encode / parse）。
 * - lx ("pl"): LZ4 Frame 压缩 + 前 100 字节 XOR 掩码 + 前 4 字节魔数替换
 * - x  ("px"): 4 字节随机前缀 + 全文 XOR 掩码 + 前 4 字节魔数替换
 */
public final class GameEnvelopeCodec {

    private static final byte HEADER_P = 112; // 'p'
    private static final byte HEADER_L = 108; // 'l'
    private static final byte HEADER_X = 120; // 'x'

    private static final byte[] LZ4_FRAME_MAGIC = {0x04, 0x22, 0x4D, 0x18};
    private static final SecureRandom RANDOM = new SecureRandom();

    private GameEnvelopeCodec() {
    }

    /** 编码为 lx ("pl") 信封（用于 /login/serverlist 与 /login/authuser 请求体）。 */
    public static byte[] encodeLx(Object payload) {
        return encryptLx(BonCodec.encode(payload), 2 + RANDOM.nextInt(248));
    }

    /** 确定性 mask 版本，仅供黄金样本单测使用。 */
    static byte[] encryptLx(byte[] plainBon, int mask) {
        byte[] compressed = lz4FrameCompress(plainBon);
        if (compressed.length < 4) {
            throw new IllegalStateException("LZ4 frame unexpectedly shorter than 4 bytes");
        }
        int limit = Math.min(compressed.length, 100);
        for (int i = 0; i < limit; i++) {
            compressed[i] = (byte) ((compressed[i] & 0xFF) ^ mask);
        }
        compressed[0] = HEADER_P;
        compressed[1] = HEADER_L;
        embedMask(compressed, mask);
        return compressed;
    }

    /** 解密 lx ("pl") 信封。 */
    public static byte[] decryptLx(byte[] input) {
        if (input == null || input.length < 4) {
            throw new IllegalArgumentException("Invalid lx envelope");
        }
        byte[] buf = Arrays.copyOf(input, input.length);
        int mask = extractMask(buf);
        int limit = Math.min(100, buf.length);
        for (int i = 2; i < limit; i++) {
            buf[i] = (byte) ((buf[i] & 0xFF) ^ mask);
        }
        System.arraycopy(LZ4_FRAME_MAGIC, 0, buf, 0, 4);
        return lz4FrameDecompress(buf);
    }

    /** 编码为 x ("px") 信封。 */
    public static byte[] encodeX(Object payload) {
        byte[] prefix = new byte[4];
        RANDOM.nextBytes(prefix);
        return encryptX(BonCodec.encode(payload), prefix, 2 + RANDOM.nextInt(248));
    }

    static byte[] encryptX(byte[] plainBon, byte[] prefix4, int mask) {
        byte[] buf = new byte[plainBon.length + 4];
        System.arraycopy(prefix4, 0, buf, 0, 4);
        System.arraycopy(plainBon, 0, buf, 4, plainBon.length);
        for (int i = 0; i < buf.length; i++) {
            buf[i] = (byte) ((buf[i] & 0xFF) ^ mask);
        }
        buf[0] = HEADER_P;
        buf[1] = HEADER_X;
        embedMask(buf, mask);
        return buf;
    }

    /** 解密 x ("px") 信封。 */
    public static byte[] decryptX(byte[] input) {
        if (input == null || input.length < 4) {
            throw new IllegalArgumentException("Invalid x envelope");
        }
        byte[] buf = Arrays.copyOf(input, input.length);
        int mask = extractMask(buf);
        for (int i = 4; i < buf.length; i++) {
            buf[i] = (byte) ((buf[i] & 0xFF) ^ mask);
        }
        return Arrays.copyOfRange(buf, 4, buf.length);
    }

    /** 自动识别信封类型（pl / px / 明文 BON）并解码外层结构。 */
    public static Object parseRaw(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        byte[] plain = bytes;
        if (bytes.length > 4 && bytes[0] == HEADER_P && bytes[1] == HEADER_L) {
            plain = decryptLx(bytes);
        } else if (bytes.length > 4 && bytes[0] == HEADER_P && bytes[1] == HEADER_X) {
            plain = decryptX(bytes);
        }
        return BonCodec.decode(plain);
    }

    /**
     * 等价于原版 g_utils.parse(res.data).getData()：
     * 若外层 Map 含 byte[] body 字段，则进一步 BON 解码 body；否则直接返回外层对象。
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseMessageData(byte[] bytes) {
        Object raw = parseRaw(bytes);
        if (!(raw instanceof Map<?, ?> rawMap)) {
            throw new IllegalArgumentException("Unexpected game response envelope");
        }
        Object body = rawMap.get("body");
        if (body instanceof byte[] bodyBytes) {
            Object decodedBody = BonCodec.decode(bodyBytes);
            if (decodedBody instanceof Map<?, ?> bodyMap) {
                return (Map<String, Object>) bodyMap;
            }
            throw new IllegalArgumentException("Unexpected game response body type");
        }
        return (Map<String, Object>) rawMap;
    }

    private static void embedMask(byte[] buf, int mask) {
        buf[2] = (byte) ((buf[2] & 0b10101010)
                | (((mask >>> 7) & 1) << 6)
                | (((mask >>> 6) & 1) << 4)
                | (((mask >>> 5) & 1) << 2)
                | ((mask >>> 4) & 1));
        buf[3] = (byte) ((buf[3] & 0b10101010)
                | (((mask >>> 3) & 1) << 6)
                | (((mask >>> 2) & 1) << 4)
                | (((mask >>> 1) & 1) << 2)
                | (mask & 1));
    }

    private static int extractMask(byte[] buf) {
        int b2 = buf[2] & 0xFF;
        int b3 = buf[3] & 0xFF;
        return (((b2 >>> 6) & 1) << 7)
                | (((b2 >>> 4) & 1) << 6)
                | (((b2 >>> 2) & 1) << 5)
                | ((b2 & 1) << 4)
                | (((b3 >>> 6) & 1) << 3)
                | (((b3 >>> 4) & 1) << 2)
                | (((b3 >>> 2) & 1) << 1)
                | (b3 & 1);
    }

    private static byte[] lz4FrameCompress(byte[] input) {
        // 与 lz4js 对齐：独立块、默认 4MB 块大小、不附带 content checksum（标准 LZ4 Frame 均兼容）
        FramedLZ4CompressorOutputStream.Parameters params = new FramedLZ4CompressorOutputStream.Parameters(
                FramedLZ4CompressorOutputStream.BlockSize.M4, false, false, false);
        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.max(64, input.length));
        try (FramedLZ4CompressorOutputStream lz4Out = new FramedLZ4CompressorOutputStream(baos, params)) {
            lz4Out.write(input);
        } catch (IOException e) {
            throw new IllegalStateException("LZ4 frame compression failed", e);
        }
        return baos.toByteArray();
    }

    private static byte[] lz4FrameDecompress(byte[] compressed) {
        try (FramedLZ4CompressorInputStream lz4In = new FramedLZ4CompressorInputStream(
                new ByteArrayInputStream(compressed))) {
            return lz4In.readAllBytes();
        } catch (IOException e) {
            throw new IllegalArgumentException("LZ4 frame decompression failed", e);
        }
    }
}
