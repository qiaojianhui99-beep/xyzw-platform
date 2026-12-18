package com.xyzw.helper.integration.game;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * 官方 config.json 的版本化不可变缓存：
 * - 仅缓存校验后的纯配置对象；
 * - 同版本并发加载去重；
 * - 版本切换立即淘汰旧版本，失败不保留半成品。
 */
@Component
public class OfficialConfigCache {

    private final OfficialConfigFetcher fetcher;
    private final Object lock = new Object();
    private final Map<String, CompletableFuture<OfficialGameConfig>> inFlight = new HashMap<>();

    private volatile String activeVersion;
    private volatile OfficialGameConfig activeConfig;

    public OfficialConfigCache(OfficialConfigFetcher fetcher) {
        this.fetcher = fetcher;
    }

    public OfficialGameConfig get(String version) {
        HttpOfficialConfigFetcher.validateVersion(version);
        while (true) {
            CompletableFuture<OfficialGameConfig> future;
            boolean loader = false;
            synchronized (lock) {
                if (version.equals(activeVersion) && activeConfig != null) {
                    return activeConfig;
                }
                if (!version.equals(activeVersion)) {
                    activeVersion = version;
                    activeConfig = null;
                }
                future = inFlight.get(version);
                if (future == null) {
                    future = new CompletableFuture<>();
                    inFlight.put(version, future);
                    loader = true;
                }
            }

            if (loader) {
                return load(version, future);
            }
            try {
                return future.join();
            } catch (CompletionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof OfficialConfigException configException) {
                    throw configException;
                }
                throw new OfficialConfigException("官方任务配置加载失败");
            }
        }
    }

    private OfficialGameConfig load(String version, CompletableFuture<OfficialGameConfig> future) {
        OfficialGameConfig loaded;
        try {
            Object raw;
            try {
                raw = fetcher.fetch(version);
            } catch (OfficialConfigException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new OfficialConfigException("官方任务配置读取失败");
            }
            loaded = OfficialGameConfig.fromMap(raw);
            synchronized (lock) {
                if (version.equals(activeVersion)) {
                    activeConfig = loaded;
                }
            }
            future.complete(loaded);
            return loaded;
        } catch (RuntimeException e) {
            OfficialConfigException failure = e instanceof OfficialConfigException configException
                    ? configException
                    : new OfficialConfigException("官方任务配置校验失败: " + e.getMessage());
            future.completeExceptionally(failure);
            throw failure;
        } finally {
            synchronized (lock) {
                inFlight.remove(version, future);
            }
        }
    }

    /** 仅供测试/诊断观察当前缓存的版本，不返回账号状态。 */
    String activeVersion() {
        return activeVersion;
    }

    /** 仅供测试确认版本切换后旧版本已被淘汰。 */
    boolean hasCachedConfig(String version) {
        synchronized (lock) {
            return activeConfig != null && version.equals(activeVersion) && inFlight.isEmpty();
        }
    }

    public static final class OfficialConfigException extends RuntimeException {
        public OfficialConfigException(String message) {
            super(message);
        }
    }
}
