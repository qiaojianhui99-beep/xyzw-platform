package com.xyzw.helper.gameprotocol;

import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorInputStream;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Map;

/**
 * 游戏协议外层信封编解码器（对齐旧版 bonProtocol.js 的 lx / x / xtm 与 g_utils.encode / parse）。
 * - lx ("pl"): LZ4 Frame 压缩（lz4js 兼容压缩器）+ 前 100 字节 XOR 掩码 + 前 4 字节魔数替换
 * - x  ("px"): 4 字节随机前缀 + 全文 XOR 掩码 + 前 4 字节魔数替换
 * - xtm("pt"): 交由可插拔 {@link XtmTransform} 处理（默认透传，与旧版缺少 globalThis.XXTEA 时一致）
 */
public final class GameEnvelopeCodec {

    private static final byte HEADER_P = 112; // 'p'
    private static final byte HEADER_L = 108; // 'l'
    private static final byte HEADER_X = 120; // 'x'
    private static final byte HEADER_T = 116; // 't'

    private static final SecureRandom RANDOM = new SecureRandom();

    private static volatile XtmTransform xtmTransform = XtmTransform.IDENTITY;

    private GameEnvelopeCodec() {
    }

    public static void setXtmTransform(XtmTransform transform) {
        xtmTransform = transform == null ? XtmTransform.IDENTITY : transform;
    }

    /** 按通道加密一个 BON 值（旧版 g_utils.encode(obj, encName)）。 */
    public static byte[] encode(Object payload, Channel channel) {
        Channel effective = channel == null ? Channel.AUTO : channel;
        return switch (effective) {
            case LX -> encodeLx(payload);
            case X, AUTO -> encodeX(payload);
            case XTM -> xtmTransform.encrypt(BonCodec.encode(payload));
        };
    }

    /** 按通道解密为 BON 值（旧版 g_utils.parse）。 */
    public static Object decode(byte[] bytes, Channel channel) {
        Channel effective = channel == null ? Channel.AUTO : channel;
        return switch (effective) {
            case LX -> BonCodec.decode(decryptLx(bytes));
            case X, AUTO -> BonCodec.decode(decryptX(bytes));
            case XTM -> BonCodec.decode(decryptXtm(bytes));
        };
    }

    /** 编码为 lx ("pl") 信封（用于 /login/serverlist 与 /login/authuser 请求体）。 */
    public static byte[] encodeLx(Object payload) {
        return encryptLx(BonCodec.encode(payload), randomMask());
    }

    /** 确定性 mask 版本，供黄金样本单测使用。 */
    public static byte[] encryptLx(byte[] plainBon, int mask) {
        byte[] compressed = Lz4JsFrameCompressor.compress(plainBon);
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
        if (input == null || input.length <= 4 || input[0] != HEADER_P || input[1] != HEADER_L) {
            throw new ProtocolDecodeException("Invalid lx envelope");
        }
        byte[] buf = Arrays.copyOf(input, input.length);
        int mask = extractMask(buf);
        int limit = Math.min(100, buf.length);
        for (int i = 2; i < limit; i++) {
            buf[i] = (byte) ((buf[i] & 0xFF) ^ mask);
        }
        // 还原标准 LZ4 Frame 魔数
        buf[0] = 0x04;
        buf[1] = 0x22;
        buf[2] = 0x4D;
        buf[3] = 0x18;
        return decompressFrame(buf);
    }

    /** 编码为 x ("px") 信封。 */
    public static byte[] encodeX(Object payload) {
        byte[] prefix = new byte[4];
        RANDOM.nextBytes(prefix);
        return encryptX(BonCodec.encode(payload), prefix, randomMask());
    }

    /** 确定性 prefix/mask 版本，供黄金样本单测使用。 */
    public static byte[] encryptX(byte[] plainBon, byte[] prefix4, int mask) {
        if (prefix4 == null || prefix4.length != 4) {
            throw new IllegalArgumentException("prefix must be 4 bytes");
        }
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
        if (input == null || input.length <= 4 || input[0] != HEADER_P || input[1] != HEADER_X) {
            throw new ProtocolDecodeException("Invalid x envelope");
        }
        byte[] buf = Arrays.copyOf(input, input.length);
        int mask = extractMask(buf);
        for (int i = 4; i < buf.length; i++) {
            buf[i] = (byte) ((buf[i] & 0xFF) ^ mask);
        }
        return Arrays.copyOfRange(buf, 4, buf.length);
    }

    /** 通过 xtm 通道加密（默认透传）。 */
    public static byte[] encodeXtm(byte[] plainBon) {
        return xtmTransform.encrypt(plainBon);
    }

    /** 通过 xtm 通道解密（默认透传）。 */
    public static byte[] decryptXtm(byte[] input) {
        if (input == null) {
            throw new ProtocolDecodeException("Invalid xtm envelope");
        }
        return xtmTransform.decrypt(input);
    }

    /** 自动识别信封类型（pl / px / pt / 明文 BON）并解码外层结构。 */
    public static Object parseRaw(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new ProtocolDecodeException("Empty game protocol frame");
        }
        byte[] plain = bytes;
        if (bytes.length > 4 && bytes[0] == HEADER_P && bytes[1] == HEADER_L) {
            plain = decryptLx(bytes);
        } else if (bytes.length > 4 && bytes[0] == HEADER_P && bytes[1] == HEADER_X) {
            plain = decryptX(bytes);
        } else if (bytes.length > 3 && bytes[0] == HEADER_P && bytes[1] == HEADER_T) {
            plain = decryptXtm(bytes);
        }
        return BonCodec.decode(plain);
    }

    /** 等价于旧版 g_utils.parse(res.data).getData()：外层含 byte[] body 时进一步 BON 解码 body。 */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseMessageData(byte[] bytes) {
        Object raw = parseRaw(bytes);
        if (!(raw instanceof Map<?, ?> rawMap)) {
            throw new ProtocolDecodeException("Unexpected game response envelope");
        }
        Object body = rawMap.get("body");
        if (body instanceof byte[] bodyBytes) {
            Object decodedBody = BonCodec.decode(bodyBytes);
            if (decodedBody instanceof Map<?, ?> bodyMap) {
                return (Map<String, Object>) bodyMap;
            }
            throw new ProtocolDecodeException("Unexpected game response body type");
        }
        return (Map<String, Object>) rawMap;
    }

    /** 解析为 GameMessage（cmd 小写、body 保留原始字节并惰性解码）。 */
    public static GameMessage parseMessage(byte[] bytes) {
        Object raw = parseRaw(bytes);
        if (!(raw instanceof Map<?, ?> rawMap)) {
            throw new ProtocolDecodeException("Unexpected game response envelope");
        }
        return GameMessage.fromRawMap(rawMap);
    }

    private static int randomMask() {
        return 2 + RANDOM.nextInt(248);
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

    private static byte[] decompressFrame(byte[] compressed) {
        try (FramedLZ4CompressorInputStream lz4In = new FramedLZ4CompressorInputStream(
                new ByteArrayInputStream(compressed))) {
            return lz4In.readAllBytes();
        } catch (IOException | RuntimeException e) {
            throw new ProtocolDecodeException("LZ4 frame decompression failed", e);
        }
    }
}
