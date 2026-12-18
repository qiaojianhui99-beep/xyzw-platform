package com.xyzw.helper.integration.game;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** 覆盖官方 config.json 版本缓存去重、切换淘汰、校验失败与 HTTP 约束。 */
class OfficialConfigCacheTest {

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
    void httpFetcherUsesOnlyWhitelistedUriAndEnforcesStatusAndBodyLimit() throws Exception {
        URI production = HttpOfficialConfigFetcher.officialConfigUri("v-2_a");
        assertEquals("https://xxz-xyzw-res.hortorgames.com/data/v-2_a/config.json", production.toString());

        AtomicInteger status = new AtomicInteger(200);
        AtomicReference<byte[]> responseBody = new AtomicReference<>(
                "{\"DailyTaskConf\":{}}".getBytes(StandardCharsets.UTF_8));
        AtomicReference<String> requestedPath = new AtomicReference<>("");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/data/", exchange -> {
            requestedPath.set(exchange.getRequestURI().getPath());
            byte[] body = responseBody.get();
            exchange.sendResponseHeaders(status.get(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            URI base = URI.create("http://127.0.0.1:" + port + "/data/");
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
            HttpOfficialConfigFetcher fetcher = new HttpOfficialConfigFetcher(
                    JsonMapper.builder().build(), base, "127.0.0.1", client,
                    Duration.ofSeconds(2), 64);

            Object payload = fetcher.fetch("v1");
            assertTrue(payload instanceof Map<?, ?>);
            assertEquals("/data/v1/config.json", requestedPath.get());

            status.set(404);
            assertThrows(OfficialConfigCache.OfficialConfigException.class, () -> fetcher.fetch("v1"));
            status.set(200);
            responseBody.set("x".repeat(65).getBytes(StandardCharsets.UTF_8));
            assertThrows(OfficialConfigCache.OfficialConfigException.class, () -> fetcher.fetch("v1"));
            assertThrows(IllegalArgumentException.class, () -> new HttpOfficialConfigFetcher(
                    JsonMapper.builder().build(), base, "other.example", client,
                    Duration.ofSeconds(2), 64));
        } finally {
            server.stop(0);
        }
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
}
