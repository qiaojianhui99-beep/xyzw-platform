package com.xyzw.helper.integration.game;

/** 游戏 WebSocket 会话工厂（生产用 JDK WebSocket，集成测试可替换为本地 Mock 实现或连本地 WS 服务）。 */
public interface GameSessionFactory {

    GameSession open(GameCredentialParser.GameConnectionSpec spec);
}
