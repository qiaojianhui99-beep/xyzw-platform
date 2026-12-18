package com.xyzw.helper.integration.game;

/** 可替换的官方版本化配置拉取器，仅返回原始 JSON 对象，由缓存层统一校验。 */
@FunctionalInterface
public interface OfficialConfigFetcher {

    Object fetch(String version);
}
