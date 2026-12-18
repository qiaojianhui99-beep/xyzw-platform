package com.xyzw.helper.integration.wechat;

import com.xyzw.helper.gameprotocol.BonCodec;
import com.xyzw.helper.gameprotocol.GameEnvelopeCodec;
import org.junit.jupiter.api.Test;

import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 黄金样本对拍：验证 Java 编解码与原版 xyzw-helper JS（encodePayload / BonEncoder / lx / x）逐字节一致。 */
class WechatProtocolCodecTest {

    @Test
    void hortorPayloadCodecMatchesOriginalJsGoldenVector() {
        String plain = "{\"gameId\":\"xyzwapp\",\"code\":\"wx_code_123\",\"name\":\"中文测试\"}";
        String expected = "LzBzIw8xW1QRAxpdCy8rXjMaGnQrKgsnP1keKysGTgpqZnxcHTo1VyBxBjo0NDNWCmx4IBlaPREJIQslNyB/QQUTGVNBBgYbAhoxeRhJGzgkZChx";

        String encoded = HortorPayloadCodec.encode(plain);
        assertEquals(expected, encoded, "Hortor 登录载荷编码必须与原版 JS 逐字符一致");
        assertEquals(plain, HortorPayloadCodec.decode(encoded));
    }

    @Test
    void bonCodecMatchesOriginalJsGoldenHexVectorIncludingStringBackRef() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("uid", 1234567890123L);
        info.put("token", "hortor"); // 命中字符串回引（index 1）
        info.put("ok", true);
        info.put("score", 12.5d);
        info.put("items", List.of("mix", 42, "placeholder")); // 替换 null

        List<Object> items = new java.util.ArrayList<>();
        items.add("mix"); // 命中字符串回引（index 3）
        items.add(42);
        items.add(null);
        info.put("items", items);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("platform", "hortor");
        payload.put("platformExt", "mix");
        payload.put("info", info);
        payload.put("serverId", null);
        payload.put("scene", 0);
        payload.put("referrerInfo", "");

        String expectedHex = "08060508706c6174666f726d0506686f72746f72050b706c6174666f726d45787405036d6978"
                + "0504696e666f0805050375696402cb04fb711f0100000505746f6b656e630105026f6b0601"
                + "050573636f726504000000000000294005056974656d7309036303012a00000000"
                + "050873657276657249640005057363656e650100000000050c7265666572726572496e666f0500";

        byte[] actual = BonCodec.encode(payload);
        assertEquals(expectedHex, HexFormat.of().formatHex(actual), "BON 编码必须与原版 JS 逐字节一致");

        @SuppressWarnings("unchecked")
        Map<String, Object> decoded = (Map<String, Object>) BonCodec.decode(actual);
        assertEquals("hortor", decoded.get("platform"));
        assertEquals("mix", decoded.get("platformExt"));
        assertNull(decoded.get("serverId"));
        assertEquals(0, decoded.get("scene"));
        assertEquals("", decoded.get("referrerInfo"));
        @SuppressWarnings("unchecked")
        Map<String, Object> decodedInfo = (Map<String, Object>) decoded.get("info");
        assertEquals(1234567890123L, decodedInfo.get("uid"));
        assertEquals("hortor", decodedInfo.get("token"));
        assertEquals(true, decodedInfo.get("ok"));
        assertEquals(12.5d, decodedInfo.get("score"));
        assertEquals(items, decodedInfo.get("items"));
    }

    @Test
    void lxAndXEnvelopesRoundTripAndParseNestedBody() {
        Map<String, Object> roles = new LinkedHashMap<>();
        roles.put("r1", Map.of("roleId", 1001, "serverId", 1000127, "name", "咸鱼一号", "power", 98765));
        byte[] innerBody = BonCodec.encode(Map.of("roles", roles));
        Map<String, Object> protoMsg = new LinkedHashMap<>();
        protoMsg.put("cmd", "login_serverlist");
        protoMsg.put("code", 0);
        protoMsg.put("body", innerBody);

        byte[] lxEnvelope = GameEnvelopeCodec.encodeLx(protoMsg);
        assertEquals((byte) 'p', lxEnvelope[0]);
        assertEquals((byte) 'l', lxEnvelope[1]);
        Map<String, Object> parsedFromLx = GameEnvelopeCodec.parseMessageData(lxEnvelope);
        assertNotNull(parsedFromLx.get("roles"));
        @SuppressWarnings("unchecked")
        Map<String, Object> parsedRoles = (Map<String, Object>) parsedFromLx.get("roles");
        @SuppressWarnings("unchecked")
        Map<String, Object> role1 = (Map<String, Object>) parsedRoles.get("r1");
        assertEquals("咸鱼一号", role1.get("name"));
        assertEquals(1000127, role1.get("serverId"));

        byte[] xEnvelope = GameEnvelopeCodec.encodeX(protoMsg);
        assertEquals((byte) 'p', xEnvelope[0]);
        assertEquals((byte) 'x', xEnvelope[1]);
        Map<String, Object> parsedFromX = GameEnvelopeCodec.parseMessageData(xEnvelope);
        assertEquals(parsedFromLx, parsedFromX);
    }

    @Test
    void httpGatewayParsersExtractQrUrlPollStatusesAndRoleServers() {
        String html = "<div class='box'><img class=\"auth_qrcode\" src=\"/connect/qrcode/081abcXYZ?t=1\" /></div>";
        String qrUrl = HttpWechatGameGateway.extractQrUrl(html);
        assertEquals("https://open.weixin.qq.com/connect/qrcode/081abcXYZ?t=1", qrUrl);
        assertEquals("081abcXYZ", HttpWechatGameGateway.extractUuid(qrUrl));

        var confirmed = HttpWechatGameGateway.parsePollResponse(
                "window.wx_errcode=405;window.wx_redirecturl='https://x?code=abc_123&state=wx';window.wx_nickname='咸鱼玩家';");
        assertEquals(WechatGameGateway.PollStatus.CONFIRMED, confirmed.status());
        assertEquals("abc_123", confirmed.code());
        assertEquals("咸鱼玩家", confirmed.nickname());

        assertEquals(WechatGameGateway.PollStatus.SCANNED,
                HttpWechatGameGateway.parsePollResponse("window.wx_errcode=404;").status());
        assertEquals(WechatGameGateway.PollStatus.PENDING,
                HttpWechatGameGateway.parsePollResponse("window.wx_errcode=408;").status());
        assertEquals(WechatGameGateway.PollStatus.EXPIRED,
                HttpWechatGameGateway.parsePollResponse("window.wx_errcode=402;").status());
        assertEquals(WechatGameGateway.PollStatus.EXPIRED,
                HttpWechatGameGateway.parsePollResponse("window.wx_errcode=403;").status());
        assertEquals(WechatGameGateway.PollStatus.EXPIRED,
                HttpWechatGameGateway.parsePollResponse("window.wx_errcode=500;").status());
        assertEquals(WechatGameGateway.PollStatus.PENDING,
                HttpWechatGameGateway.parsePollResponse("window.wx_errcode=401;").status());

        Map<String, Object> rolesMap = new LinkedHashMap<>();
        rolesMap.put("a", Map.of("roleId", 101, "serverId", 1000127, "name", "一服小号", "power", 500));
        rolesMap.put("b", Map.of("roleId", 202, "serverId", 2000227, "name", "主号", "power", 9000));
        List<WechatGameGateway.WechatGameRole> roles = HttpWechatGameGateway.extractRoles(Map.of("roles", rolesMap));
        assertEquals(2, roles.size());
        assertEquals("202", roles.get(0).roleId());
        assertEquals(2, roles.get(0).roleIndex());
        assertEquals(200L, roles.get(0).serverNum());
        assertEquals("200服", roles.get(0).serverName());
        assertEquals("101", roles.get(1).roleId());
        assertEquals(1, roles.get(1).roleIndex());
        assertEquals(100L, roles.get(1).serverNum());
    }
}
