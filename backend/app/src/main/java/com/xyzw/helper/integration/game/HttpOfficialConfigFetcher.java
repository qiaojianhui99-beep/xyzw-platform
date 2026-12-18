package com.xyzw.helper.integration.game;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 官方 CDN 配置拉取器。生产路径固定为
 * https://xxz-xyzw-res.hortorgames.com/data/{version}/config.json，
 * 不接受服务端返回的任何下载地址，并限制超时与响应体大小。
 */
public final class HttpOfficialConfigFetcher implements OfficialConfigFetcher {

    public static final String OFFICIAL_HOST = "xxz-xyzw-res.hortorgames.com";
    public static final URI OFFICIAL_CONFIG_BASE = URI.create("https://" + OFFICIAL_HOST + "/data/");
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
    public static final int DEFAULT_MAX_BYTES = 5 * 1024 * 1024;
    public static final Pattern VALID_VERSION = Pattern.compile("^[\\w-]+$");

    private final ObjectMapper objectMapper;
    private final URI baseUri;
    private final String expectedHost;
    private final HttpClient httpClient;
    private final Duration timeout;
    private final int maxBytes;

    public HttpOfficialConfigFetcher(ObjectMapper objectMapper) {
        this(objectMapper, OFFICIAL_CONFIG_BASE, OFFICIAL_HOST,
                HttpClient.newBuilder().connectTimeout(DEFAULT_TIMEOUT).build(),
                DEFAULT_TIMEOUT, DEFAULT_MAX_BYTES);
    }

    /** 包内可见构造器仅用于本地 HTTP 测试服务器；生产构造器始终固定官方域名。 */
    HttpOfficialConfigFetcher(ObjectMapper objectMapper,
                              URI baseUri,
                              String expectedHost,
                              HttpClient httpClient,
                              Duration timeout,
                              int maxBytes) {
        if (objectMapper == null || baseUri == null || expectedHost == null
                || expectedHost.isBlank() || httpClient == null || timeout == null || timeout.isNegative() || timeout.isZero()
                || maxBytes <= 0) {
            throw new IllegalArgumentException("官方配置拉取器参数无效");
        }
        if (!baseUri.isAbsolute() || baseUri.getHost() == null
                || !expectedHost.equalsIgnoreCase(baseUri.getHost())) {
            throw new IllegalArgumentException("官方配置拉取器域名白名单不匹配");
        }
        this.objectMapper = objectMapper;
        this.baseUri = normalizeBase(baseUri);
        this.expectedHost = expectedHost;
        this.httpClient = httpClient;
        this.timeout = timeout;
        this.maxBytes = maxBytes;
    }

    public static URI officialConfigUri(String version) {
        validateVersion(version);
        return URI.create(OFFICIAL_CONFIG_BASE + version + "/config.json");
    }

    public static void validateVersion(String version) {
        if (version == null || !VALID_VERSION.matcher(version).matches()) {
            throw new OfficialConfigCache.OfficialConfigException("服务器返回的数据包版本非法");
        }
    }

    @Override
    public Object fetch(String version) {
        validateVersion(version);
        URI uri = baseUri.resolve(version + "/config.json").normalize();
        validateRequestUri(uri);
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(uri)
                    .timeout(timeout)
                    .header("Accept", "application/json")
                    .GET()
                    .build();
        } catch (IllegalArgumentException e) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置请求构造失败");
        }

        HttpResponse<InputStream> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OfficialConfigCache.OfficialConfigException("读取官方任务配置被中断");
        } catch (IOException | RuntimeException e) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置读取失败");
        }

        int status = response.statusCode();
        try (InputStream body = response.body()) {
            if (status < 200 || status >= 300) {
                throw new OfficialConfigCache.OfficialConfigException("官方任务配置读取失败 status=" + status);
            }
            byte[] bytes = readCapped(body);
            JsonNode root;
            try {
                root = objectMapper.readTree(bytes);
            } catch (RuntimeException e) {
                throw new OfficialConfigCache.OfficialConfigException("官方任务配置不是合法 JSON");
            }
            Object converted = toJava(root);
            if (!(converted instanceof Map<?, ?>)) {
                throw new OfficialConfigCache.OfficialConfigException("官方任务配置根节点不是对象");
            }
            return converted;
        } catch (IOException e) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置读取失败");
        }
    }

    private void validateRequestUri(URI uri) {
        if (uri == null || uri.getHost() == null || !expectedHost.equalsIgnoreCase(uri.getHost())
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置地址不在允许白名单内");
        }
        String basePath = baseUri.getPath();
        String path = uri.getPath();
        if (basePath == null || path == null || !path.startsWith(basePath)) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置地址不在固定数据路径内");
        }
    }

    private byte[] readCapped(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new OfficialConfigCache.OfficialConfigException("官方任务配置超过响应体上限");
            }
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    private static URI normalizeBase(URI baseUri) {
        String path = baseUri.getPath();
        if (path == null || !path.endsWith("/")) {
            return URI.create(baseUri + "/");
        }
        return baseUri;
    }

    private static Object toJava(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isIntegralNumber()) {
            long value = node.asLong();
            return value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE ? (int) value : value;
        }
        if (node.isFloatingPointNumber()) {
            return node.asDouble();
        }
        if (node.isString()) {
            return node.asString();
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>(node.size());
            for (JsonNode child : node) {
                list.add(toJava(child));
            }
            return list;
        }
        if (node.isObject()) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                map.put(entry.getKey(), toJava(entry.getValue()));
            }
            return map;
        }
        return null;
    }
}
