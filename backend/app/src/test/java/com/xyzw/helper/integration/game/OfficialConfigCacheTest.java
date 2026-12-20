package com.xyzw.helper.integration.game;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** 覆盖官方配置清单解析、资源抽取、版本缓存去重、切换淘汰与 HTTP 约束。 */
class OfficialConfigCacheTest {

    private static final String CONFIG_UUID = "7cb951cc-bb1a-4cff-8d57-c26146b9b999";
    private static final String CONFIG_COMPRESSED_UUID = "7cuVHMuxpM/41XwmFGubmZ";
    private static final String MANIFEST_PATH = "/remote/config/config.v1.json";
    private static final String ASSET_PATH =
            "/remote/config/import/7c/" + CONFIG_UUID + ".e426e.json";
    private static final String PACK_PATH = "/remote/config/import/0b/0be0dedd1.1846b.json";

    @Test
    void decodesCompressedUuidAndBuildsFixedOfficialUris() {
        assertEquals(CONFIG_UUID, HttpOfficialConfigFetcher.decodeUuid(CONFIG_COMPRESSED_UUID));
        assertEquals(CONFIG_UUID, HttpOfficialConfigFetcher.decodeUuid(CONFIG_UUID));

        assertEquals("https://xxz-xyzw-res.hortorgames.com/remote/config/config.v-2_a.json",
                HttpOfficialConfigFetcher.officialBundleConfigUri("v-2_a").toString());
        assertEquals("https://xxz-xyzw-res.hortorgames.com/remote/config/import/7c/"
                        + CONFIG_UUID + ".e426e.json",
                HttpOfficialConfigFetcher.officialConfigAssetUri(CONFIG_UUID, "e426e").toString());
        assertThrows(OfficialConfigCache.OfficialConfigException.class,
                () -> HttpOfficialConfigFetcher.officialBundleConfigUri("../escape"));
        assertThrows(OfficialConfigCache.OfficialConfigException.class,
                () -> HttpOfficialConfigFetcher.officialConfigAssetUri("not-a-uuid", "e426e"));
        assertThrows(OfficialConfigCache.OfficialConfigException.class,
                () -> HttpOfficialConfigFetcher.officialConfigAssetUri(CONFIG_UUID, "../e426e"));
    }

    @Test
    void deduplicatesConcurrentLoadsAndEvictsOldVersion() throws Exception {
        Map<String, Object> v1 = rawConfig(101, 2);
        Map<String, Object> v2 = rawConfig(202, 6);
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        OfficialConfigCache cache = new OfficialConfigCache(version -> {
            calls.incrementAndGet();
            if ("v1".equals(version)) {
                entered.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return v1;
            }
            if ("v2".equals(version)) {
                return v2;
            }
            return Map.of("DailyTaskConf", Map.of());
        });

        CompletableFuture<OfficialGameConfig> first = CompletableFuture.supplyAsync(() -> cache.get("v1"));
        assertTrue(entered.await(2, TimeUnit.SECONDS));
        CompletableFuture<OfficialGameConfig> second = CompletableFuture.supplyAsync(() -> cache.get("v1"));
        Thread.sleep(120);
        assertEquals(1, calls.get(), "同版本并发加载必须去重");
        release.countDown();

        assertSame(first.get(2, TimeUnit.SECONDS), second.get(2, TimeUnit.SECONDS));
        assertEquals(1, calls.get());
        assertTrue(cache.hasCachedConfig("v1"));

        OfficialGameConfig switched = cache.get("v2");
        assertEquals(202, switched.tasks().get(0).id());
        assertTrue(cache.hasCachedConfig("v2"));
        assertFalse(cache.hasCachedConfig("v1"), "版本切换必须淘汰旧版本");
        assertEquals(2, calls.get());

        assertThrows(OfficialConfigCache.OfficialConfigException.class, () -> cache.get("bad"));
        assertFalse(cache.hasCachedConfig("bad"), "校验失败不得缓存");
        assertFalse(cache.hasCachedConfig("v2"), "新版本校验失败后不得继续保留旧版本配置");
        assertEquals(3, calls.get());
        assertThrows(OfficialConfigCache.OfficialConfigException.class, () -> cache.get("../escape"));
        assertEquals(3, calls.get(), "非法版本号不得触发请求");
    }

    @Test
    void httpFetcherResolvesBundleManifestAndExtractsOnlyNeededConfigFields() throws Exception {
        try (TestServer server = new TestServer()) {
            server.put(MANIFEST_PATH, manifest(false));
            server.put(ASSET_PATH, assetJson());

            HttpOfficialConfigFetcher fetcher = server.fetcher(4 * 1024 * 1024);
            Object raw = fetcher.fetch("v1");

            assertTrue(raw instanceof Map<?, ?>);
            Map<?, ?> map = (Map<?, ?>) raw;
            assertEquals(List.of("DailyTaskConf", "DayLimitConf", "WeekLimitConf", "ConstantConf"),
                    new ArrayList<>(map.keySet()));
            assertEquals(List.of(MANIFEST_PATH, ASSET_PATH), server.requestedPaths());

            OfficialGameConfig config = OfficialGameConfig.fromMap(raw);
            assertEquals(1, config.tasks().size());
            assertEquals(101, config.tasks().get(0).id());
            assertEquals(2, config.tasks().get(0).completeCondition());
            assertEquals(5000L, config.hangUpClaimIntervalMs());
        }
    }

    @Test
    void httpFetcherReadsPackedConfigAssetUsingManifestPackKey() throws Exception {
        try (TestServer server = new TestServer()) {
            server.put(MANIFEST_PATH, manifest(true));
            server.put(PACK_PATH, assetJson());

            Object raw = server.fetcher(4 * 1024 * 1024).fetch("v1");
            OfficialGameConfig config = OfficialGameConfig.fromMap(raw);
            assertEquals(101, config.tasks().get(0).id());
            assertEquals(List.of(MANIFEST_PATH, PACK_PATH), server.requestedPaths());
        }
    }

    @Test
    void httpFetcherRejectsMissingStatusOversizeAndBadManifest() throws Exception {
        try (TestServer server = new TestServer()) {
            HttpOfficialConfigFetcher fetcher = server.fetcher(64 * 1024);

            server.put(MANIFEST_PATH, manifest(false));
            server.remove(ASSET_PATH);
            OfficialConfigCache.OfficialConfigException missing = assertThrows(
                    OfficialConfigCache.OfficialConfigException.class, () -> fetcher.fetch("v1"));
            assertTrue(missing.getMessage().contains("status=404"));

            server.put(MANIFEST_PATH, manifest(false));
            int limit = manifest(false).length + 32;
            HttpOfficialConfigFetcher small = server.fetcher(limit);
            server.put(ASSET_PATH, "x".repeat(limit + 1).getBytes(StandardCharsets.UTF_8));
            OfficialConfigCache.OfficialConfigException oversize = assertThrows(
                    OfficialConfigCache.OfficialConfigException.class, () -> small.fetch("v1"));
            assertTrue(oversize.getMessage().contains("上限"));

            server.put(MANIFEST_PATH, "{\"paths\":{}}".getBytes(StandardCharsets.UTF_8));
            OfficialConfigCache.OfficialConfigException badManifest = assertThrows(
                    OfficialConfigCache.OfficialConfigException.class, () -> fetcher.fetch("v1"));
            assertTrue(badManifest.getMessage().contains("config"));

            server.put(MANIFEST_PATH, "not-json".getBytes(StandardCharsets.UTF_8));
            assertThrows(OfficialConfigCache.OfficialConfigException.class, () -> fetcher.fetch("v1"));

            URI base = URI.create(server.baseUrl());
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
            assertThrows(IllegalArgumentException.class, () -> new HttpOfficialConfigFetcher(
                    JsonMapper.builder().build(), base, "other.example", client,
                    Duration.ofSeconds(2), 256));
            assertThrows(OfficialConfigCache.OfficialConfigException.class, () -> fetcher.fetch("../escape"));
        }
    }

    @Test
    void httpFetcherRejectsMissingTaskFieldsAndInvalidAssetIdentifier() throws Exception {
        try (TestServer server = new TestServer()) {
            server.put(MANIFEST_PATH, manifest(false));
            server.put(ASSET_PATH, "[1,0,0,[],[[0,0,1,3]],[[0,\"config\",{\"ignored\":1}]]]"
                    .getBytes(StandardCharsets.UTF_8));
            assertThrows(OfficialConfigCache.OfficialConfigException.class,
                    () -> server.fetcher(4096).fetch("v1"));

            String invalidManifest = "{\"paths\":{\"0\":[\"config\",0]},"
                    + "\"uuids\":[\"../../etc/passwd\"],"
                    + "\"versions\":{\"import\":[0,\"e426e\"]}}";
            server.put(MANIFEST_PATH, invalidManifest.getBytes(StandardCharsets.UTF_8));
            assertThrows(OfficialConfigCache.OfficialConfigException.class,
                    () -> server.fetcher(4096).fetch("v1"));
        }
    }

    private static byte[] manifest(boolean packed) {
        String packs = packed ? "{\"0be0dedd1\":[0]}" : "{}";
        String versions = packed ? "[\"0be0dedd1\",\"1846b\"]" : "[0,\"e426e\"]";
        String json = "{"
                + "\"paths\":{\"0\":[\"config\",0]},"
                + "\"types\":[\"cc.JsonAsset\"],"
                + "\"uuids\":[\"" + CONFIG_COMPRESSED_UUID + "\"],"
                + "\"scenes\":{},\"redirect\":[],\"deps\":[],"
                + "\"packs\":" + packs + ","
                + "\"name\":\"config\",\"importBase\":\"import\",\"nativeBase\":\"native\","
                + "\"debug\":false,\"isZip\":false,\"encrypted\":false,"
                + "\"versions\":{\"import\":" + versions + ",\"native\":[]}"
                + "}";
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] assetJson() {
        String json = "[1,0,0,[[\"cc.JsonAsset\",[\"_name\",\"json\"],1]],[[0,0,1,3]],"
                + "[[0,\"config\",{"
                + "\"COMMIT_ID\":\"2bc549c405\","
                + "\"DailyTaskConf\":{\"1\":{\"id\":101,\"completeCondition\":2,\"completeValue\":1}},"
                + "\"DayLimitConf\":{\"1\":{\"id\":1,\"limit\":20}},"
                + "\"WeekLimitConf\":{\"1\":{\"id\":1,\"limit\":60}},"
                + "\"ConstantConf\":{\"stayRewardTime\":5},"
                + "\"LargeIgnoredSection\":{\"payload\":\"ignored\"}"
                + "}]]]";
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, Object> rawConfig(int taskId, int condition) {
        Map<String, Object> task = new LinkedHashMap<>();
        task.put("id", taskId);
        task.put("completeCondition", condition);
        task.put("completeValue", 1);
        Map<String, Object> dailyTaskConf = new LinkedHashMap<>();
        dailyTaskConf.put("1", task);
        Map<String, Object> dayLimit = Map.of("id", 1, "limit", 20);
        Map<String, Object> weekLimit = Map.of("id", 1, "limit", 60);
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("DailyTaskConf", dailyTaskConf);
        config.put("DayLimitConf", Map.of("1", dayLimit));
        config.put("WeekLimitConf", Map.of("1", weekLimit));
        config.put("role", Map.of("mustNotBeCached", true));
        return config;
    }

    /** 本地 HTTP 测试服务器：只响应预置路径，并记录真实请求顺序。 */
    private static final class TestServer implements AutoCloseable {
        private final HttpServer server;
        private final Map<String, byte[]> responses = Collections.synchronizedMap(new LinkedHashMap<>());
        private final List<String> requests = Collections.synchronizedList(new ArrayList<>());

        TestServer() throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/remote/config/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                requests.add(path);
                byte[] body = responses.get(path);
                if (body == null) {
                    byte[] missing = "not found".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(404, missing.length);
                    exchange.getResponseBody().write(missing);
                } else {
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
                exchange.close();
            });
            server.start();
        }

        void put(String path, byte[] body) {
            responses.put(path, body);
        }

        void remove(String path) {
            responses.remove(path);
        }

        List<String> requestedPaths() {
            return new ArrayList<>(requests);
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/remote/config/";
        }

        HttpOfficialConfigFetcher fetcher(int maxBytes) {
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
            return new HttpOfficialConfigFetcher(JsonMapper.builder().build(), URI.create(baseUrl()),
                    "127.0.0.1", client, Duration.ofSeconds(2), maxBytes);
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
