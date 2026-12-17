# ADR 0005：GameFrame 兼容岛延后至 Phase 5

- 日期：2026-12-17
- 状态：已采纳（Phase 4 T7 决策记录）

## 背景

`01-REFACTOR-ARCHITECTURE.md` 的 D2 约定：旧版 `public/game/**` 中的 Cocos/游戏运行时属于第三方边界，短期保留为隔离的兼容岛，凭据只在 iframe 生命周期内驻留且不进入云同步。Phase 4 同时明确将实时游戏功能、Cocos 运行时与 WebSocket 网关延后至 Phase 5。

当前 `xyzw-helper-v2/frontend/public/` 只有图标资源，尚无 `public/game/**`、`GameFrame` 包装组件或 `/game` 页面；游戏凭据已按方案 A 收口到 Java 后端并以 AES-256-GCM 加密托管，浏览器无法从控制面接口取得游戏明文凭据。此时迁入旧运行时既缺少安全的游玩凭据签发链路，也会把未完成的协议边界重新带回浏览器。

## 决策

1. **Phase 4 不迁入 `public/game/**`，不新增 `/game` 路由、菜单或占位页面。** 避免向用户暴露不可用入口，也避免在控制面 G4 前引入第三方运行时依赖。
2. **T7 以本决策记录关闭，不阻断 G4。** GameFrame 兼容岛保留为 Phase 5 的待评估项，而不是本阶段的实现任务。
3. **Phase 5 的触发条件：**
   - Java `game-protocol` 已通过黄金样本逐字节对拍，Java Worker 可承担服务端任务执行；
   - 若仍需浏览器实时游戏视图，另行评审后实现 `/game` 兼容岛，并优先使用一次性、短时效、最小权限的游玩凭据；
   - iframe 必须与主控制面隔离，凭据仅驻留 iframe 生命周期，不写入 `localStorage` / `sessionStorage` / IndexedDB，不进入 `user_storage` 云同步；
   - 网络层直接连接或改走 WebSocket 网关须基于威胁评估单独决策，不得重新引入已舍弃的 `/api/hortor-ucenter` 或手机号验证码登录。

## 影响

- Phase 4 路由表保持控制面页面集合，不包含 `/game`。
- 游戏 Token 唯一获取途径仍为微信扫码登录（D7），扫码与 Hortor 登录只在后端完成。
- Phase 5 启动时以本 ADR 为输入重新评估兼容岛方案；若决定实施，再补充迁移与安全验收计划。