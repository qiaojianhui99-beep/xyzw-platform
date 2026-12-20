package com.xyzw.helper.integration.game;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 官方 CDN 配置拉取器。
 *
 * 官方配置以 Cocos 2.4 资源包形式发布：
 * 1. 固定清单：https://xxz-xyzw-res.hortorgames.com/remote/config/config.{bundleVersion}.json
 * 2. 从清单解析 config 资源的 uuid 与 import 版本，再按固定路径下载资源：
 *    https://xxz-xyzw-res.hortorgames.com/remote/config/import/{uuid前2位}/{uuid}.{importVersion}.json
 * 3. 只抽取日常任务、积分奖励阈值与挂机间隔字段，不缓存其余内容。
 *
 * 生产路径固定官方域名与 /remote/config/ 前缀，不接受服务端返回的任何下载地址；
 * 只允许使用清单中受校验的资源标识拼接固定路径，并限制超时与响应体大小。
 */
public final class HttpOfficialConfigFetcher implements OfficialConfigFetcher {

    public static final String OFFICIAL_HOST = "xxz-xyzw-res.hortorgames.com";
    public static final URI OFFICIAL_BUNDLE_BASE =
            URI.create("https://" + OFFICIAL_HOST + "/remote/config/");
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
    public static final int DEFAULT_MAX_BYTES = 64 * 1024 * 1024;
    public static final Pattern VALID_VERSION = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

    private static final Pattern COMPRESSED_UUID = Pattern.compile("^[A-Za-z0-9+/]{22}$");
    private static final Pattern DECODED_UUID = Pattern.compile(
            "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
    private static final Pattern IMPORT_KEY = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final Pattern IMPORT_HASH = Pattern.compile("^[A-Za-z0-9_-]{1,32}$");
    private static final Pattern ASSET_INDEX = Pattern.compile("^\\d{1,6}$");

    private static final String BASE64_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    private static final String HEX = "0123456789abcdef";
    private static final int[] BASE64_VALUES = new int[128];
    private static final int[] UUID_HEX_POSITIONS = {
            0, 1, 2, 3, 4, 5, 6, 7, 9, 10, 11, 12, 14, 15, 16, 17,
            19, 20, 21, 22, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35
    };

    static {
        Arrays.fill(BASE64_VALUES, -1);
        for (int i = 0; i < BASE64_ALPHABET.length(); i++) {
            BASE64_VALUES[BASE64_ALPHABET.charAt(i)] = i;
        }
    }

    private static final String CONFIG_ASSET_NAME = "config";
    private static final Set<String> CONFIG_FIELDS =
            Set.of("DailyTaskConf", "DayLimitConf", "WeekLimitConf", "ConstantConf");

    private final ObjectMapper objectMapper;
    private final URI baseUri;
    private final String expectedHost;
    private final HttpClient httpClient;
    private final Duration timeout;
    private final int maxBytes;

    public HttpOfficialConfigFetcher(ObjectMapper objectMapper) {
        this(objectMapper, OFFICIAL_BUNDLE_BASE, OFFICIAL_HOST,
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
                || expectedHost.isBlank() || httpClient == null || timeout == null
                || timeout.isNegative() || timeout.isZero() || maxBytes <= 0) {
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

    public static URI officialBundleConfigUri(String version) {
        validateVersion(version);
        return URI.create(OFFICIAL_BUNDLE_BASE + "config." + version + ".json");
    }

    public static URI officialConfigAssetUri(String decodedUuid, String importVersion) {
        if (decodedUuid == null || !DECODED_UUID.matcher(decodedUuid).matches()
                || importVersion == null || !IMPORT_HASH.matcher(importVersion).matches()) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置资源标识非法");
        }
        return URI.create(OFFICIAL_BUNDLE_BASE + "import/" + decodedUuid.substring(0, 2)
                + "/" + decodedUuid + "." + importVersion + ".json");
    }

    public static void validateVersion(String version) {
        if (version == null || !VALID_VERSION.matcher(version).matches()) {
            throw new OfficialConfigCache.OfficialConfigException("服务器返回的数据包版本非法");
        }
    }

    @Override
    public Object fetch(String version) {
        validateVersion(version);
        String manifestPath = "config." + version + ".json";
        JsonNode manifest = fetchManifest(resolveDataPath(manifestPath));

        ResolvedAsset asset = resolveConfigAsset(manifest);
        String assetPath = "import/" + asset.key().substring(0, 2) + "/" + asset.key()
                + "." + asset.importVersion() + ".json";
        byte[] payload = getBytes(resolveDataPath(assetPath), "官方任务配置资源");
        return extractConfig(payload);
    }

    private URI resolveDataPath(String relativePath) {
        URI uri = baseUri.resolve(relativePath).normalize();
        validateRequestUri(uri, relativePath);
        return uri;
    }

    private JsonNode fetchManifest(URI uri) {
        byte[] bytes = getBytes(uri, "官方任务配置清单");
        try {
            JsonNode root = objectMapper.readTree(bytes);
            if (root == null || root.isNull()) {
                throw new OfficialConfigCache.OfficialConfigException("官方任务配置清单为空");
            }
            return root;
        } catch (OfficialConfigCache.OfficialConfigException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置清单不是合法 JSON");
        }
    }

    private byte[] getBytes(URI uri, String label) {
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(uri)
                    .timeout(timeout)
                    .header("Accept", "application/json")
                    .GET()
                    .build();
        } catch (IllegalArgumentException e) {
            throw new OfficialConfigCache.OfficialConfigException(label + "请求构造失败");
        }

        HttpResponse<InputStream> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OfficialConfigCache.OfficialConfigException("读取" + label + "被中断");
        } catch (IOException | RuntimeException e) {
            throw new OfficialConfigCache.OfficialConfigException(label + "读取失败");
        }

        int status = response.statusCode();
        try (InputStream body = response.body()) {
            if (status < 200 || status >= 300) {
                throw new OfficialConfigCache.OfficialConfigException(label + "读取失败 status=" + status);
            }
            return readCapped(body, label);
        } catch (IOException e) {
            throw new OfficialConfigCache.OfficialConfigException(label + "读取失败");
        }
    }

    private ResolvedAsset resolveConfigAsset(JsonNode manifest) {
        if (!manifest.isObject()) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置清单根节点不是对象");
        }
        JsonNode paths = manifest.get("paths");
        if (paths == null || !paths.isObject()) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置清单缺少 paths");
        }
        String assetKey = null;
        for (Map.Entry<String, JsonNode> entry : paths.properties()) {
            JsonNode value = entry.getValue();
            if (value != null && value.isArray() && value.size() >= 1
                    && value.get(0).isString()
                    && CONFIG_ASSET_NAME.equals(value.get(0).asString())) {
                if (assetKey != null) {
                    throw new OfficialConfigCache.OfficialConfigException("官方任务配置清单存在重复 config 资源");
                }
                assetKey = entry.getKey();
            }
        }
        if (assetKey == null) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置清单不含 config 资源");
        }

        int assetIndex = -1;
        String compressedUuid;
        if (ASSET_INDEX.matcher(assetKey).matches()) {
            assetIndex = Integer.parseInt(assetKey);
            JsonNode uuids = manifest.get("uuids");
            if (uuids == null || !uuids.isArray() || assetIndex < 0 || assetIndex >= uuids.size()) {
                throw new OfficialConfigCache.OfficialConfigException("官方任务配置清单 uuids 越界");
            }
            JsonNode uuidNode = uuids.get(assetIndex);
            if (uuidNode == null || !uuidNode.isString()) {
                throw new OfficialConfigCache.OfficialConfigException("官方任务配置清单 uuid 非法");
            }
            compressedUuid = uuidNode.asString();
        } else {
            compressedUuid = assetKey;
        }
        String decodedUuid = decodeUuid(compressedUuid);
        if (decodedUuid == null || !DECODED_UUID.matcher(decodedUuid).matches()) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置清单资源 uuid 非法");
        }

        String packKey = findPackKey(manifest, assetKey, assetIndex, compressedUuid, decodedUuid);
        String importVersion = findImportVersion(manifest, packKey, assetKey, assetIndex, compressedUuid, decodedUuid);
        if (importVersion == null) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置清单缺少 import 版本");
        }
        if (!IMPORT_HASH.matcher(importVersion).matches()) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置清单 import 版本非法");
        }
        if (packKey != null) {
            if (!IMPORT_KEY.matcher(packKey).matches()) {
                throw new OfficialConfigCache.OfficialConfigException("官方任务配置清单 pack 标识非法");
            }
            return new ResolvedAsset(packKey, importVersion);
        }
        return new ResolvedAsset(decodedUuid, importVersion);
    }

    private static String findPackKey(JsonNode manifest, String assetKey, int assetIndex,
                                      String compressedUuid, String decodedUuid) {
        JsonNode packs = manifest.get("packs");
        if (packs == null || !packs.isObject()) {
            return null;
        }
        String found = null;
        for (Map.Entry<String, JsonNode> entry : packs.properties()) {
            JsonNode list = entry.getValue();
            if (list == null || !list.isArray()) {
                continue;
            }
            for (JsonNode item : list) {
                if (matchesAsset(item, assetKey, assetIndex, compressedUuid, decodedUuid)) {
                    if (found != null) {
                        throw new OfficialConfigCache.OfficialConfigException("官方任务配置清单资源被打包多次");
                    }
                    found = entry.getKey();
                    break;
                }
            }
        }
        return found;
    }

    private static boolean matchesAsset(JsonNode item, String assetKey, int assetIndex,
                                        String compressedUuid, String decodedUuid) {
        if (item == null) {
            return false;
        }
        if (item.isNumber()) {
            return assetIndex >= 0 && item.asInt() == assetIndex;
        }
        if (item.isString()) {
            String value = item.asString();
            return value.equals(assetKey) || value.equals(compressedUuid) || value.equals(decodedUuid)
                    || (assetIndex >= 0 && value.equals(String.valueOf(assetIndex)));
        }
        return false;
    }

    private static String findImportVersion(JsonNode manifest, String packKey, String assetKey,
                                            int assetIndex, String compressedUuid, String decodedUuid) {
        JsonNode versions = manifest.get("versions");
        if (versions == null || !versions.isObject()) {
            return null;
        }
        JsonNode importVersions = versions.get("import");
        if (importVersions == null || !importVersions.isArray() || importVersions.size() % 2 != 0) {
            return null;
        }
        for (int i = 0; i < importVersions.size(); i += 2) {
            JsonNode key = importVersions.get(i);
            JsonNode value = importVersions.get(i + 1);
            if (key == null || value == null || !value.isString()) {
                continue;
            }
            boolean matched;
            if (packKey != null) {
                matched = key.isString() && packKey.equals(key.asString());
            } else if (key.isNumber()) {
                matched = assetIndex >= 0 && key.asInt() == assetIndex;
            } else if (key.isString()) {
                String valueText = key.asString();
                matched = valueText.equals(assetKey) || valueText.equals(compressedUuid)
                        || valueText.equals(decodedUuid)
                        || (assetIndex >= 0 && valueText.equals(String.valueOf(assetIndex)));
            } else {
                matched = false;
            }
            if (matched) {
                return value.asString();
            }
        }
        return null;
    }

    /**
     * Cocos Creator 压缩 uuid（22 字符 base64）还原为标准 36 字符 uuid。
     * 非压缩输入原样返回，由调用方统一校验格式。
     */
    static String decodeUuid(String compressed) {
        if (compressed == null || !COMPRESSED_UUID.matcher(compressed).matches()) {
            return compressed;
        }
        char[] out = "00000000-0000-0000-0000-000000000000".toCharArray();
        out[0] = compressed.charAt(0);
        out[1] = compressed.charAt(1);
        int position = 2;
        for (int i = 2; i < 22; i += 2) {
            int high = BASE64_VALUES[compressed.charAt(i)];
            int low = BASE64_VALUES[compressed.charAt(i + 1)];
            if (high < 0 || low < 0 || position + 3 > UUID_HEX_POSITIONS.length) {
                return null;
            }
            out[UUID_HEX_POSITIONS[position++]] = HEX.charAt(high >> 2);
            out[UUID_HEX_POSITIONS[position++]] = HEX.charAt(((high & 3) << 2) | (low >> 4));
            out[UUID_HEX_POSITIONS[position++]] = HEX.charAt(low & 15);
        }
        return new String(out);
    }

    private Map<String, Object> extractConfig(byte[] payload) {
        Map<String, Object> found = new LinkedHashMap<>();
        try (JsonParser parser = objectMapper.createParser(payload)) {
            while (parser.nextToken() != null) {
                if (parser.currentToken() != JsonToken.PROPERTY_NAME) {
                    continue;
                }
                String name = parser.currentName();
                if (!CONFIG_FIELDS.contains(name) || found.containsKey(name)) {
                    continue;
                }
                if (parser.nextToken() == null) {
                    break;
                }
                found.put(name, readValue(parser));
            }
        } catch (OfficialConfigCache.OfficialConfigException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置资源不是合法 JSON");
        }
        if (!found.containsKey("DailyTaskConf") || !found.containsKey("DayLimitConf")
                || !found.containsKey("WeekLimitConf")) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置资源缺少日常任务或奖励阈值字段");
        }
        return found;
    }

    private static Object readValue(JsonParser parser) {
        JsonToken token = parser.currentToken();
        if (token == null) {
            return null;
        }
        return switch (token) {
            case START_OBJECT -> {
                Map<String, Object> map = new LinkedHashMap<>();
                while (true) {
                    JsonToken next = parser.nextToken();
                    if (next == null) {
                        throw new OfficialConfigCache.OfficialConfigException("官方任务配置资源 JSON 不完整");
                    }
                    if (next == JsonToken.END_OBJECT) {
                        break;
                    }
                    if (next != JsonToken.PROPERTY_NAME) {
                        throw new OfficialConfigCache.OfficialConfigException("官方任务配置资源 JSON 结构非法");
                    }
                    String name = parser.currentName();
                    if (parser.nextToken() == null) {
                        throw new OfficialConfigCache.OfficialConfigException("官方任务配置资源 JSON 不完整");
                    }
                    map.put(name, readValue(parser));
                }
                yield map;
            }
            case START_ARRAY -> {
                List<Object> list = new ArrayList<>();
                while (true) {
                    JsonToken next = parser.nextToken();
                    if (next == null) {
                        throw new OfficialConfigCache.OfficialConfigException("官方任务配置资源 JSON 不完整");
                    }
                    if (next == JsonToken.END_ARRAY) {
                        break;
                    }
                    list.add(readValue(parser));
                }
                yield list;
            }
            case VALUE_STRING -> parser.getString();
            case VALUE_NUMBER_INT -> {
                long value = parser.getLongValue();
                yield value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE ? (int) value : value;
            }
            case VALUE_NUMBER_FLOAT -> parser.getDoubleValue();
            case VALUE_TRUE -> Boolean.TRUE;
            case VALUE_FALSE -> Boolean.FALSE;
            case VALUE_NULL -> null;
            default -> throw new OfficialConfigCache.OfficialConfigException(
                    "官方任务配置资源 JSON 类型不受支持");
        };
    }

    private void validateRequestUri(URI uri, String expectedRelativePath) {
        if (uri == null || uri.getHost() == null || !expectedHost.equalsIgnoreCase(uri.getHost())
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置地址不在允许白名单内");
        }
        String basePath = baseUri.getPath();
        String path = uri.getPath();
        if (basePath == null || path == null || !path.equals(basePath + expectedRelativePath)) {
            throw new OfficialConfigCache.OfficialConfigException("官方任务配置地址不在固定数据路径内");
        }
    }

    private byte[] readCapped(InputStream input, String label) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new OfficialConfigCache.OfficialConfigException(label + "超过响应体上限");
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

    private record ResolvedAsset(String key, String importVersion) {
    }
}
