package com.xyzw.helper.integration.game;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collection;
import java.util.Locale;

/**
 * 将 Token 保险箱解密后的明文凭据解析为游戏 WebSocket 连接规格。
 * 兼容：
 * 1. WechatQrService / 旧版 transformToken 生成的 JSON 串（含 token / gameToken / 可选 wsUrl）；
 * 2. Base64 包装后的 JSON 或纯 Token；
 * 3. 纯 Token 串（长度 >= 10）。
 *
 * 安全红线：
 * - 自定义 wsUrl 仅允许 ws/wss 协议且 host 命中白名单，防止 SSRF；
 * - 任何异常消息与 maskedEndpoint 均不得包含凭据原文或 URL 查询串。
 */
public final class GameCredentialParser {

    private static final int MIN_TOKEN_LENGTH = 10;

    private GameCredentialParser() {
    }

    public record GameConnectionSpec(String actualToken, URI wsUri, String maskedEndpoint) {
        @Override
        public String toString() {
            return "GameConnectionSpec[maskedEndpoint=" + maskedEndpoint + "]";
        }
    }

    public static GameConnectionSpec parse(String rawCredential,
                                           String defaultWsBaseUrl,
                                           Collection<String> allowedWsHosts,
                                           ObjectMapper objectMapper) {
        if (rawCredential == null || rawCredential.isBlank()) {
            throw new GameCommandFailedException("游戏凭据为空，无法建立会话");
        }

        String cleaned = rawCredential.trim();
        if (cleaned.startsWith("data:") && cleaned.contains("base64,")) {
            cleaned = cleaned.substring(cleaned.indexOf("base64,") + "base64,".length()).trim();
        }
        String decoded = tryDecodeBase64(cleaned);

        String actualToken = decoded;
        String customWsUrl = null;

        if (decoded.startsWith("{") && decoded.endsWith("}")) {
            try {
                JsonNode root = objectMapper.readTree(decoded);
                if (root != null && root.isObject()) {
                    String tokenField = firstText(root, "token", "gameToken");
                    actualToken = tokenField != null ? tokenField : decoded;
                    customWsUrl = firstText(root, "wsUrl");
                }
            } catch (RuntimeException ignored) {
                // 非法 JSON 回退为纯 Token 文本
            }
        }

        if (actualToken == null || actualToken.trim().length() < MIN_TOKEN_LENGTH) {
            throw new GameCommandFailedException("游戏凭据格式无效或长度不足");
        }
        actualToken = actualToken.trim();

        URI wsUri;
        if (customWsUrl != null && !customWsUrl.isBlank()) {
            wsUri = validateCustomWsUri(customWsUrl.trim(), defaultWsBaseUrl, allowedWsHosts);
        } else {
            wsUri = buildDefaultWsUri(defaultWsBaseUrl, actualToken);
        }
        return new GameConnectionSpec(actualToken, wsUri, maskUri(wsUri));
    }

    static URI buildDefaultWsUri(String baseUrl, String actualToken) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new GameCommandFailedException("未配置游戏 WebSocket 基础地址");
        }
        String encoded = URLEncoder.encode(actualToken, StandardCharsets.UTF_8).replace("+", "%20");
        String sep = baseUrl.contains("?") ? "&" : "?";
        URI uri = URI.create(baseUrl + sep + "p=" + encoded + "&e=x&lang=chinese");
        String scheme = uri.getScheme();
        if (!"ws".equalsIgnoreCase(scheme) && !"wss".equalsIgnoreCase(scheme)) {
            throw new GameCommandFailedException("游戏 WebSocket 地址协议非法");
        }
        return uri;
    }

    private static URI validateCustomWsUri(String customWsUrl, String defaultWsBaseUrl,
                                           Collection<String> allowedWsHosts) {
        URI uri;
        try {
            uri = URI.create(customWsUrl);
        } catch (IllegalArgumentException e) {
            throw new GameCommandFailedException("凭据中的自定义 wsUrl 格式非法");
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if ((!"ws".equalsIgnoreCase(scheme) && !"wss".equalsIgnoreCase(scheme)) || host == null || host.isBlank()) {
            throw new GameCommandFailedException("凭据中的自定义 wsUrl 协议或主机非法");
        }
        String lowerHost = host.toLowerCase(Locale.ROOT);
        boolean allowed = false;
        if (defaultWsBaseUrl != null && !defaultWsBaseUrl.isBlank()) {
            try {
                String defaultHost = URI.create(defaultWsBaseUrl).getHost();
                if (defaultHost != null && defaultHost.equalsIgnoreCase(lowerHost)) {
                    allowed = true;
                }
            } catch (IllegalArgumentException ignored) {
                // ignore malformed base url here
            }
        }
        if (!allowed && allowedWsHosts != null) {
            for (String h : allowedWsHosts) {
                if (h != null && h.equalsIgnoreCase(lowerHost)) {
                    allowed = true;
                    break;
                }
            }
        }
        if (!allowed) {
            throw new GameCommandFailedException("凭据中的自定义 wsUrl 主机不在允许白名单内");
        }
        return uri;
    }

    static String maskUri(URI uri) {
        if (uri == null) {
            return "unknown";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(uri.getScheme()).append("://").append(uri.getHost());
        if (uri.getPort() > 0) {
            sb.append(':').append(uri.getPort());
        }
        if (uri.getPath() != null && !uri.getPath().isEmpty()) {
            sb.append(uri.getPath());
        }
        return sb.toString();
    }

    private static String tryDecodeBase64(String input) {
        if (input.startsWith("{") || input.length() < 12) {
            return input;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(input);
            if (decoded.length == 0) {
                return input;
            }
            String text = new String(decoded, StandardCharsets.UTF_8);
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c < 0x20 && c != '\t' && c != '\n' && c != '\r') {
                    return input;
                }
            }
            return text.trim();
        } catch (IllegalArgumentException e) {
            return input;
        }
    }

    private static String firstText(JsonNode root, String... fields) {
        for (String field : fields) {
            JsonNode node = root.get(field);
            if (node != null && node.isString() && !node.asString().isBlank()) {
                return node.asString();
            }
        }
        return null;
    }
}
