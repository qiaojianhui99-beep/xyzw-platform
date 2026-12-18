package com.xyzw.helper.gameprotocol;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 5 P5-2 黄金样本逐字节对拍：
 * 夹具由 scripts/protocol-golden/export-golden.mjs 从旧仓库 xyzw-helper 的
 * src/utils/bonProtocol.js 与 registerDefaultCommands 导出（固定 Math.random / Date.now）。
 */
class GoldenProtocolParityTest {

    private static final HexFormat HEX = HexFormat.of();
    private static JsonNode fixture;

    @BeforeAll
    static void loadFixture() throws Exception {
        try (InputStream in = GoldenProtocolParityTest.class.getResourceAsStream(
                "/golden/golden-vectors.json")) {
            assertNotNull(in, "golden-vectors.json 缺失");
            fixture = new ObjectMapper().readTree(in);
        }
    }

    @Test
    void bonVectorsMatchOldJsByteForByte() {
        for (JsonNode vector : fixture.get("bonVectors")) {
            String name = vector.get("name").asString();
            String expectedHex = vector.get("hex").asString();
            String kind = vector.path("kind").asString("");
            byte[] actual;
            if ("binary".equals(kind)) {
                byte[] bin = Base64.getDecoder().decode(vector.get("base64").asString());
                actual = BonCodec.encode(bin);
            } else if ("datetime".equals(kind)) {
                actual = BonCodec.encode(Instant.ofEpochMilli(vector.get("millis").asLong()));
            } else {
                Object value = fromJson(vector.get("value"));
                actual = BonCodec.encode(value);
            }
            assertEquals(expectedHex, HEX.formatHex(actual), "BON 编码不一致: " + name);
            // 解码原版字节应与 Java 自身编码往返一致
            byte[] goldenBytes = HEX.parseHex(expectedHex);
            if (!"datetime".equals(kind)) {
                Object decoded = BonCodec.decode(goldenBytes);
                if ("binary".equals(kind)) {
                    byte[] expectedBinary = Base64.getDecoder().decode(vector.get("base64").asString());
                    assertArrayEquals(expectedBinary, (byte[]) decoded);
                } else {
                    assertNotNull(decoded, "BON 解码失败: " + name);
                }
            } else {
                assertEquals(Instant.ofEpochMilli(vector.get("millis").asLong()),
                        BonCodec.decode(goldenBytes));
            }
        }
    }

    @Test
    void lxEnvelopesMatchOldJsByteForByteAndDecrypt() {
        for (JsonNode vector : fixture.get("lxVectors")) {
            String name = vector.get("name").asString();
            Object value = fromJson(vector.get("value"));
            byte[] plainBon = BonCodec.encode(value);
            assertEquals(vector.get("plainHex").asString(), HEX.formatHex(plainBon),
                    "lx 明文 BON 不一致: " + name);

            int mask = vector.get("mask").asInt();
            byte[] encrypted = GameEnvelopeCodec.encryptLx(plainBon, mask);
            assertEquals(vector.get("hex").asString(), HEX.formatHex(encrypted),
                    "lx 密文不一致: " + name);

            byte[] oldCipher = HEX.parseHex(vector.get("hex").asString());
            assertArrayEquals(plainBon, GameEnvelopeCodec.decryptLx(oldCipher),
                    "Java 解密旧版 lx 密文失败: " + name);
            assertArrayEquals(plainBon, GameEnvelopeCodec.decryptLx(encrypted));
        }
    }

    @Test
    void xEnvelopesMatchOldJsByteForByteAndDecrypt() {
        byte[] prefix = HEX.parseHex("ffffff3f");
        for (JsonNode vector : fixture.get("xVectors")) {
            String name = vector.get("name").asString();
            GameMessage message = messageFromVector(vector);
            byte[] plainBon = BonCodec.encode(message.raw());
            int mask = vector.get("mask").asInt();

            byte[] encrypted = GameEnvelopeCodec.encryptX(plainBon, prefix, mask);
            assertEquals(vector.get("hex").asString(), HEX.formatHex(encrypted),
                    "x 密文不一致: " + name);

            byte[] oldCipher = HEX.parseHex(vector.get("hex").asString());
            assertArrayEquals(plainBon, GameEnvelopeCodec.decryptX(oldCipher),
                    "Java 解密旧版 x 密文失败: " + name);
            GameMessage parsed = GameEnvelopeCodec.parseMessage(oldCipher);
            assertEquals(message.cmd(), parsed.cmd());
            assertEquals(message.ack(), parsed.ack());
            assertEquals(message.seq(), parsed.seq());
            assertEquals(message.bodyData(), parsed.bodyData());
        }
    }

    @Test
    void commandRegistryMatchesOldJsDefaultsAndDeterministicXPackets() {
        CommandRegistry registry = CommandRegistry.defaults();
        Instant fixed = Instant.ofEpochMilli(fixture.get("fixedTime").asLong());
        for (JsonNode vector : fixture.get("commandVectors")) {
            String cmd = vector.get("cmd").asString();
            Map<String, Object> params = jsonToMap(vector.get("params"));
            GameMessage message = registry.build(cmd, vector.get("ack").asLong(),
                    vector.get("seq").asLong(), params, fixed);

            assertEquals(vector.get("rawCmd").asString(), message.cmd(), "cmd 不一致: " + cmd);
            assertEquals(vector.get("time").asLong(), message.time());
            if ("bon".equals(vector.get("bodyKind").asString())) {
                assertEquals(vector.get("bodyHex").asString(),
                        HEX.formatHex(message.bodyBytes()), "命令 body 不一致: " + cmd);
            } else {
                assertEquals(jsonToJava(vector.get("bodyJson")), message.body(),
                        "命令 raw body 不一致: " + cmd);
            }
            assertEquals(vector.get("messagePlainHex").asString(),
                    HEX.formatHex(BonCodec.encode(message.raw())), "整包 BON 不一致: " + cmd);

            byte[] encrypted = GameEnvelopeCodec.encryptX(BonCodec.encode(message.raw()),
                    HEX.parseHex("ffffff3f"), 126);
            assertEquals(vector.get("xHex").asString(), HEX.formatHex(encrypted),
                    "命令 x 密文不一致: " + cmd);
        }
    }

    @Test
    void fullCommandRegistryMappingMatchesOldJs() {
        CommandRegistry registry = CommandRegistry.defaults();
        Instant fixed = Instant.ofEpochMilli(fixture.get("fixedTime").asLong());
        List<String> expectedNames = new ArrayList<>();
        for (JsonNode vector : fixture.get("allCommands")) {
            String cmd = vector.get("cmd").asString();
            expectedNames.add(cmd);
            Map<String, Object> params = "fight_startareaarena".equals(cmd)
                    ? Map.of("targetId", 0) : Map.of();
            GameMessage message = registry.build(cmd, 0, 0, params, fixed);
            assertEquals(vector.get("rawCmd").asString(), message.cmd());
            if ("bon".equals(vector.get("bodyKind").asString())) {
                assertEquals(vector.get("bodyHex").asString(),
                        HEX.formatHex(message.bodyBytes()), "默认 body 不一致: " + cmd);
            } else {
                assertEquals(jsonToJava(vector.get("bodyJson")), message.body(),
                        "默认 raw body 不一致: " + cmd);
            }
        }
        assertEquals(expectedNames.size(), registry.commandNames().size(),
                "命令注册表数量与旧版不一致");
        assertTrue(registry.commandNames().containsAll(expectedNames));
    }

    @Test
    void responseVectorsParseAndRejectBadFrames() {
        for (JsonNode vector : fixture.get("responseVectors")) {
            String name = vector.get("name").asString();
            byte[] bytes = HEX.parseHex(vector.get("messageHex").asString());
            GameMessage message = GameEnvelopeCodec.parseMessage(bytes);
            assertEquals(vector.get("cmd").asString(), message.cmd(), "响应 cmd 不一致: " + name);
            assertEquals(jsonToJava(vector.get("bodyData")), message.bodyData(),
                    "响应 body 不一致: " + name);
            byte[] bodyBytes = HEX.parseHex(vector.get("bodyHex").asString());
            assertArrayEquals(bodyBytes, message.bodyBytes());
        }

        // 坏帧拒绝：未知标签、截断、非法字符串回引、尾随垃圾、坏信封头
        assertThrows(ProtocolDecodeException.class, () -> BonCodec.decode(new byte[0]));
        assertThrows(ProtocolDecodeException.class, () -> BonCodec.decode(new byte[]{0x7f}));
        assertThrows(ProtocolDecodeException.class, () -> BonCodec.decode(new byte[]{0x01, 0x00}));
        assertThrows(ProtocolDecodeException.class, () -> BonCodec.decode(new byte[]{0x63, 0x00}));
        assertThrows(ProtocolDecodeException.class, () -> BonCodec.decode(new byte[]{0x00, 0x00}));
        assertThrows(ProtocolDecodeException.class, () -> GameEnvelopeCodec.parseMessage(new byte[]{0x00}));
        assertThrows(ProtocolDecodeException.class,
                () -> GameEnvelopeCodec.decryptLx(new byte[]{'p', 'l', 0, 0}));
        assertThrows(ProtocolDecodeException.class,
                () -> GameEnvelopeCodec.decryptX(new byte[]{'p', 'x', 0, 0}));
    }

    @Test
    void specialCommandsValidateRequiredParams() {
        CommandRegistry registry = CommandRegistry.defaults();
        assertThrows(IllegalArgumentException.class,
                () -> registry.build("fight_startareaarena", 0, 1, Map.of(), Instant.EPOCH));
        assertThrows(IllegalArgumentException.class,
                () -> registry.build("no_such_cmd", 0, 1, Map.of(), Instant.EPOCH));
        GameMessage beat = registry.build("heart_beat", 11, 0, Map.of(), Instant.EPOCH);
        assertEquals("_sys/ack", beat.cmd());
        assertEquals(11, beat.ack());
        assertEquals(Map.of(), beat.body());
    }

    private static GameMessage messageFromVector(JsonNode vector) {
        Object body;
        if ("bon".equals(vector.get("bodyKind").asString())) {
            body = HEX.parseHex(vector.get("bodyHex").asString());
        } else {
            body = jsonToJava(vector.get("bodyJson"));
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("cmd", vector.get("cmd").asString());
        raw.put("ack", vector.get("ack").asLong());
        raw.put("seq", vector.get("seq").asLong());
        raw.put("time", vector.get("time").asLong());
        raw.put("body", body);
        return GameMessage.fromRawMap(raw);
    }

    private static Object fromJson(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isIntegralNumber()) {
            long value = node.asLong();
            if (value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE) {
                return (int) value;
            }
            return value;
        }
        if (node.isFloatingPointNumber()) {
            return node.asDouble();
        }
        if (node.isString()) {
            return node.asString();
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>(node.size());
            for (int i = 0; i < node.size(); i++) {
                list.add(fromJson(node.get(i)));
            }
            return list;
        }
        if (node.isObject()) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                map.put(entry.getKey(), fromJson(entry.getValue()));
            }
            return map;
        }
        throw new IllegalArgumentException("Unsupported JSON node: " + node);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> jsonToMap(JsonNode node) {
        return (Map<String, Object>) jsonToJava(node);
    }

    private static Object jsonToJava(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        return fromJson(node);
    }
}
