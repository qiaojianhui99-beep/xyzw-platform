package com.xyzw.helper.integration.wechat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 真实 HTTP 栈回归测试（不走 Mock 网关）：
 * 锁定 Spring Framework 7.1 JdkClientHttpRequestFactory 默认压缩协商曾导致
 * 微信 qrconnect 返回 deflate 头 + gzip 体时 Spring 解压抛 ZipException、
 * 最终被包装为“获取微信二维码失败”的问题。
 */
class HttpWechatGameGatewayTest {

    private HttpServer server;
    private String baseUrl;
    private final List<String> qrPageAcceptEncodings = new CopyOnWriteArrayList<>();
    private final List<String> qrImageAcceptEncodings = new CopyOnWriteArrayList<>();
    private final List<String> pollQueries = new CopyOnWriteArrayList<>();
    private final byte[] qrImageBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, 0x01, 0x02, 0x03};

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/connect/app/qrconnect", exchange -> {
            List<String> encodings = exchange.getRequestHeaders().get("Accept-Encoding");
            qrPageAcceptEncodings.add(encodings == null ? "" : String.join(",", encodings));
            byte[] html = ("""
                    <!DOCTYPE html><html><body>
                    <img class="auth_qrcode" src="%s/connect/qrcode/081abcXYZ" />
                    </body></html>
                    """).formatted(baseUrl).getBytes(StandardCharsets.UTF_8);
            respond(exchange, "text/html; charset=utf-8", html);
        });
        server.createContext("/connect/qrcode/081abcXYZ", exchange -> {
            List<String> encodings = exchange.getRequestHeaders().get("Accept-Encoding");
            qrImageAcceptEncodings.add(encodings == null ? "" : String.join(",", encodings));
            respond(exchange, "image/jpeg", qrImageBytes);
        });
        server.createContext("/connect/l/qrconnect", exchange -> {
            pollQueries.add(exchange.getRequestURI().getRawQuery());
            byte[] body = "window.wx_errcode=405;window.wx_redirecturl='https://x?code=wx_code_1&state=wx';window.wx_nickname='咸鱼玩家';"
                    .getBytes(StandardCharsets.UTF_8);
            // 模拟微信轮询接口：Content-Type 仅 text/html 不带 charset，体为 UTF-8
            respond(exchange, "text/html", body);
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    /**
     * 模拟微信开放平台对“同时声明 gzip 与 deflate”的异常压缩响应：响应头声明 deflate，
     * 实际响应体为 gzip 流。若客户端仍开启 Spring 自动压缩协商（默认行为），
     * 解压阶段会抛 ZipException；关闭压缩协商后按 identity 正常读取。
     */
    private static void respond(HttpExchange exchange, String contentType, byte[] plainBody) throws IOException {
        List<String> encodings = exchange.getRequestHeaders().get("Accept-Encoding");
        boolean advertisesDeflate = encodings != null
                && encodings.stream().anyMatch(v -> v.toLowerCase().contains("deflate"));
        byte[] body = plainBody;
        exchange.getResponseHeaders().set("Content-Type", contentType);
        if (advertisesDeflate) {
            exchange.getResponseHeaders().set("Content-Encoding", "deflate");
            body = gzip(plainBody);
        }
        exchange.sendResponseHeaders(200, body.length);
        try (var out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static byte[] gzip(byte[] input) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(baos)) {
            gzip.write(input);
        }
        return baos.toByteArray();
    }

    @Test
    void fetchQrCodeWorksAgainstWeChatStyleResponseWithoutDeclaringDeflate() {
        HttpWechatGameGateway gateway = new HttpWechatGameGateway(
                JsonMapper.builder().build(),
                HttpWechatGameGateway.buildRestClient(),
                baseUrl, baseUrl, baseUrl);

        WechatGameGateway.QrFetchResult result = gateway.fetchQrCode();

        assertEquals("081abcXYZ", result.wxUuid());
        assertEquals("data:image/jpeg;base64," + Base64.getEncoder().encodeToString(new byte[]{
                (byte) 0xFF, (byte) 0xD8, 0x01, 0x02, 0x03}), result.qrImageDataUrl());
        List<String> allEncodings = new ArrayList<>();
        allEncodings.addAll(qrPageAcceptEncodings);
        allEncodings.addAll(qrImageAcceptEncodings);
        assertFalse(allEncodings.stream().anyMatch(v -> v.toLowerCase().contains("deflate")),
                "上游请求不应再声明 deflate 压缩协商: " + allEncodings);
    }

    @Test
    void pollQrStatusDecodesUtf8NicknameWhenResponseHasNoCharset() {
        HttpWechatGameGateway gateway = new HttpWechatGameGateway(
                JsonMapper.builder().build(),
                HttpWechatGameGateway.buildRestClient(),
                baseUrl, baseUrl, baseUrl);

        WechatGameGateway.QrPollResult result = gateway.pollQrStatus("081abcXYZ");

        assertEquals(WechatGameGateway.PollStatus.CONFIRMED, result.status());
        assertEquals("wx_code_1", result.code());
        assertEquals("咸鱼玩家", result.nickname(),
                "缺少 charset 的微信响应必须按 UTF-8 解码，不能回退 ISO-8859-1 导致中文昵称乱码");
        assertFalse(pollQueries.getFirst().contains("last="), "首次轮询不应携带 last 参数");

        gateway.pollQrStatus("081abcXYZ", 404);
        assertTrue(pollQueries.get(1).contains("last=404"),
                "SCANNED 后长轮询必须携带 last=404 以挂起等待确认: " + pollQueries.get(1));
    }

    @Test
    void decodeBodyFallsBackToGb18030WhenNotValidUtf8() {
        byte[] gbk = "咸鱼玩家".getBytes(java.nio.charset.Charset.forName("GB18030"));
        assertEquals("咸鱼玩家", HttpWechatGameGateway.decodeBody(gbk, null));
        assertEquals("咸鱼玩家", HttpWechatGameGateway.decodeBody(
                "咸鱼玩家".getBytes(StandardCharsets.UTF_8), null));
    }

    @Test
    void pollQrStatusReturnsPendingOnReadTimeoutInsteadOfThrowing() throws IOException {
        HttpServer slowServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        slowServer.createContext("/connect/l/qrconnect", exchange -> {
            try {
                Thread.sleep(600);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, "text/html", "window.wx_errcode=408;".getBytes(StandardCharsets.UTF_8));
        });
        slowServer.start();
        try {
            String slowBase = "http://127.0.0.1:" + slowServer.getAddress().getPort();
            HttpWechatGameGateway gateway = new HttpWechatGameGateway(
                    JsonMapper.builder().build(),
                    HttpWechatGameGateway.buildRestClient(java.time.Duration.ofMillis(150)),
                    slowBase, slowBase, slowBase);

            WechatGameGateway.QrPollResult result = gateway.pollQrStatus("081abcXYZ");
            assertEquals(WechatGameGateway.PollStatus.PENDING, result.status());
        } finally {
            slowServer.stop(0);
        }
    }
}
