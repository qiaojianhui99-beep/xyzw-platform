# Phase 4 前端业务页面与后端微信扫码收口实施计划

| 项目 | 内容 |
|---|---|
| 文档版本 | v1.1（T0～T8 全部完成，G4 通过） |
| 编制日期 | 2026-12-17 |
| 依据文档 | `01-REFACTOR-ARCHITECTURE.md`（含 D7）、`03-AUTH-DESIGN.md`、`05-PHASE3-BUSINESS-PLAN.md`、`05a-PHASE3-REVIEW-FIX-PLAN.md`；视觉基线承接原仓库 `design-system/xyzw-console/MASTER.md` v2 |
| 前置状态 | Phase 0～3 及其复审整改 R1～R10 已全部合入 `main`；`user_storage` 已补齐 `DELETE /{key}` 与 `NEVER_SYNC` 拦截；`scripts/migration/` 已对齐原版真实键名 |
| 关键决策 | **方案 A（微信扫码收口后端）**：游戏 Token 仅通过微信扫码登录获取（D7），扫码换取凭据与角色列表全链路收口到 Java 后端，前端零接触游戏明文凭据与 Cocos 运行时 |
| 验收门禁 | **G4**：前端 `lint / typecheck / test / build` 全绿；后端 `verify` 全绿；Playwright 跑通控制面主流程 E2E；无原始 Token 进入 `localStorage` / `IndexedDB` |

---

## 1. 目标与边界

### 1.1 本阶段目标

把 Phase 2～3 已定型的后端控制面能力完整呈现为可用的 React 19 管理控制台，替换当前 `ConsoleHome` 占位页，并把**唯一合法的 Token 获取途径（微信扫码登录）**按方案 A 收口到服务端：

1. **后端补齐微信扫码会话链路**（`/api/v1/game-tokens/wechat-qr/*`）：服务端完成微信二维码生成、扫码状态轮询、Hortor 登录换取 `combUser`、角色列表解析与直接加密入库，前端不接触原始凭据、不依赖 `src/xyzw/` 第三方 Cocos 运行时，也无需向浏览器暴露 `/api/weixin` / `/api/hortor` 代理。
2. **前端完成核心控制面页面与状态管理**：主布局与双主题、Token 保险箱（微信扫码 + 分组 + 角色 + 受限 reveal）、任务模板、定时计划与 Run 时间线/日志轮询、个人设置/改密与云同步（`user_storage`）、管理员审计日志与踢人页。
3. **补齐 G4 自动化门禁**：组件/Hook 单测 + Playwright 主流程 E2E，并产出 `docs/api/G4-VERIFICATION.md`。

### 1.2 明确不纳入本阶段（延后至 Phase 5 / 6）

| 原版功能 | 处理策略 | 原因 |
|---|---|---|
| 手动粘贴 / URL / 手机号验证码 / BIN 文件导入 Token | **永久舍弃（D7）** | 规范为仅允许微信扫码登录获取 |
| `/api/hortor-ucenter` 代理 | **永久舍弃（D7）** | 手机号验证码登录已舍弃 |
| 单角色实时日常、批量连接池实时执行、主线推关、实时盐场/军团战、游戏功能合集（100+ 命令）、WS/消息测试器 | **延后至 Phase 5** | 依赖 Java `game-protocol`（BON 编解码对拍）与 Java Worker |
| SSE `GET /api/v1/task-runs/{id}/events` 实时流 | **延后至 Phase 5** | 本阶段 Run 日志页先接 `GET /logs?afterSeq=` 2 秒轮询，预留 SSE 切换口 |
| 多阶段 Dockerfile / Nginx 生产反代 / 灰度切换 | **延后至 Phase 6** | 本阶段使用 Vite `/api` 代理 + 本地后端联调 |

---

## 2. 方案 A：后端微信扫码获取 Token 架构设计

### 2.1 为什么收口到后端

原版 `WxQrcodeForm.vue` 在浏览器中经代理调用 `/api/weixin` 与 `/api/hortor`，拿到 `combUser` 后通过注入 Cocos 第三方运行时（`window.__require("13")`）生成角色 `.bin` 与 Token 明文。若原样搬到 React：
- 游戏明文凭据与 `combUser` 仍会完整暴露给浏览器与扩展；
- React 工程必须捆绑第三方 `src/xyzw/` 运行时脚本，破坏架构边界；
- 生产 Nginx 与 Vite 需长期维护第三方代理并伪装 Host/UA。

采用**方案 A**后，全部第三方交互与加解密都收敛在后端模块 `com.xyzw.helper.integration.wechat` 内，浏览器只看到二维码图片、扫码状态和脱敏后的角色元数据。

### 2.2 端到端数据流

```mermaid
sequenceDiagram
    autonumber
    participant UI as React 扫码弹窗
    participant API as Spring Boot<br/>WechatQrController
    participant R as Redis (TTL 120~300s)
    participant WX as open.weixin.qq.com
    participant HT as comb-platform.hortorgames.com
    participant PG as PostgreSQL (game_tokens)

    UI->>API: POST /api/v1/game-tokens/wechat-qr/sessions
    API->>WX: GET /connect/app/qrconnect
    WX-->>API: HTML (含 qrcode uuid / 图片地址)
    API->>R: SET wxqr:{sessionId} {userId, wxUuid, status=PENDING} EX 120
    API-->>UI: 200 {sessionId, qrImageDataUrl, expiresInSeconds}

    loop 每 1.5s 轮询（标签页隐藏时暂停）
        UI->>API: GET /api/v1/game-tokens/wechat-qr/sessions/{sessionId}
        API->>R: 校验 userId 归属与状态
        API->>WX: GET /connect/l/qrconnect?uuid=...
        alt 405 扫码确认（含 code）
            API->>HT: POST /comb-login-server/api/v1/login (加密 payload)
            HT-->>API: combUser
            API->>API: 生成角色区服列表（纯 Java 对拍实现）
            API->>R: 更新会话为 CONFIRMED（密文暂存 combUser，EX 300）
            API-->>UI: 200 {status:"CONFIRMED", nickname, roles:[{roleId,serverId,serverName,name,power}]}
        else 等待/过期
            API-->>UI: 200 {status:"PENDING"|"SCANNED"|"EXPIRED"}
        end
    end

    UI->>API: POST /api/v1/game-tokens/wechat-qr/sessions/{sessionId}/confirm<br/>{selections:[{serverId, roleId, accountName}]}
    API->>R: 读取并校验 userId 归属
    API->>API: 为选中角色构建凭据 → TokenCipher 加密（platform="wechat"）
    API->>PG: 写入 game_tokens（去重）+ game_roles + audit_logs(TOKEN_IMPORT)
    API->>R: DEL wxqr:{sessionId}
    API-->>UI: 200 List<TokenSummaryView>（仅掩码摘要）
```

### 2.3 后端接口契约与安全红线

| 端点 | 说明 | 安全与边界 |
|---|---|---|
| `POST /api/v1/game-tokens/wechat-qr/sessions` | 创建扫码会话并获取二维码 | 仅登录态可调用；按用户限流（如 20 次/小时，复用 Redis `rate_limit.lua`）；二维码由后端拉取转为 `data:image/...` 或经后端流式透传，避免前端直接外联微信域名 |
| `GET /api/v1/game-tokens/wechat-qr/sessions/{id}` | 查询扫码状态；确认后返回角色列表 | 必须校验 `session.userId == principal.userId`（不匹配统一 404）；`combUser` 进 Redis 前经 `TokenCipher` 加密，**响应体绝不含 `combUser` / `code` / 明文 Token** |
| `POST /api/v1/game-tokens/wechat-qr/sessions/{id}/confirm` | 勾选角色加密入库并写 `game_roles` | 校验归属与 `status == CONFIRMED`；复用 `TokenVaultService` 指纹判重（含 R2 软删重导语义）；`platform` 固定 `"wechat"`；入库后立即 `DEL` Redis 会话；记 `TOKEN_IMPORT` 审计 |
| `DELETE /api/v1/game-tokens/wechat-qr/sessions/{id}` | 主动取消并销毁扫码会话 | 归属校验后删除 Redis 键，幂等返回 200 |

### 2.4 T1 前置协议提取与对拍要求

进入 T1 编码前，先从原仓库提取以下 3 处逻辑并用**黄金输入/输出对拍单测**验证 Java 实现逐字节一致：
1. `WxQrcodeForm.vue` 中的 `encodePayload` / `decodePayload`（Hortor 登录请求体异或置乱 + Base64）；
2. `src/utils/token.ts` + `src/utils/binFile.ts` 中的区服列表获取（`getServerList`）、角色 bin 构造（`buildRoleBin`）与凭据转换（`transformToken`）；
3. 原版 Cocos 模块 `"13"` 的 `lz4XorEncode` / `lz4XorDecode`（`encMsg`），确认 Java 实现与原 JS 输出完全一致后再接入外部 HTTP 客户端（HTTP 客户端使用 `RestClient`，单测与集成测试用 Mock/WireMock，不依赖外网）。

---

## 3. 前端信息架构与视觉基线

### 3.1 视觉规范（承接原版 `MASTER.md` v2）

- **唯一强调色**：Light `#2b54d4`（hover `#1f41ac`）、Dark `#3b63e0`（hover `#4a6fe0`）；禁用靛→紫渐变，状态色仅表达语义。
- **双主题等价**：通过 `frontend/src/styles/tokens.css` 定义 `--color-bg / --color-surface / --color-surface-raised / --color-text-primary / ...` 与 `[data-theme="dark"]`，同时联动 Ant Design 6 `ConfigProvider`（`theme.defaultAlgorithm` / `theme.darkAlgorithm` + `colorPrimary`）。
- **状态多维表达**：运行/成功/排队/警告/失败至少同时具备“颜色 + 图标 + 文本”；数值、时间戳、掩码 Token 统一等宽字体 + `font-variant-numeric: tabular-nums`。
- **交互与性能**：Ant Design 静态提示一律走 `App.useApp()`；图标统一 `@ant-design/icons`（禁 emoji）；卡片 hover 仅变阴影/边框、不做 `translateY` 位移；加载 >300ms 出 skeleton；页面隐藏（`document.hidden`）暂停扫码与日志轮询。

### 3.2 路由规划（`frontend/src/app/router.tsx`）

| 路径 | 页面组件 | 权限 | 对应后端 API |
|---|---|---|---|
| `/login` | `pages/auth/LoginPage.tsx` | 公开 | `/api/v1/auth/login`, `/register`, `/csrf` |
| `/` | `pages/dashboard/DashboardPage.tsx` | 登录 | Token/计划/近期 Run 汇总（聚合查询） |
| `/tokens` | `pages/tokens/TokensPage.tsx` | 登录 | `/api/v1/game-tokens/**`（含微信扫码、分组、角色、reveal） |
| `/tasks/templates` | `pages/tasks/TemplatesPage.tsx` | 登录 | `/api/v1/task-templates/**` |
| `/tasks/schedules` | `pages/tasks/SchedulesPage.tsx` | 登录 | `/api/v1/scheduled-tasks/**` |
| `/tasks/runs` | `pages/tasks/RunsPage.tsx` | 登录 | `/api/v1/task-runs/**` |
| `/tasks/runs/:id` | `pages/tasks/RunDetailPage.tsx` | 登录 | `/api/v1/task-runs/{id}`, `/cancel`, `/logs` |
| `/settings` | `pages/settings/SettingsPage.tsx` | 登录 | `/api/v1/users/me/password`, `/api/v1/user-storage/**` |
| `/admin/audit-logs` | `pages/admin/AuditLogsPage.tsx` | `ROLE_ADMIN` | `/api/v1/admin/audit-logs` |
| `/admin/users` | `pages/admin/AdminUsersPage.tsx` | `ROLE_ADMIN` | `/api/v1/admin/users/{id}/sessions` |
| `/game`（可选，T7 决策） | `pages/game/GameIslandPage.tsx` | 登录 | `GameFrame` 兼容岛（是否本阶段启用见 T7） |

### 3.3 前端状态与云同步规范

- **Zustand**：`authStore`（仅内存存 `accessToken` 与用户信息，严禁持久化）、`uiStore`（侧边栏折叠、主题模式，同步写入 `user_storage`）。
- **TanStack Query**：所有服务端列表/详情统一走 Query Key 工厂（`['tokens']`、`['token-groups']`、`['task-templates']`、`['scheduled-tasks']`、`['task-runs', taskId, page]`、`['audit-logs', filter]`），写操作成功后精准 `invalidateQueries`。
- **`user_storage` 键名规范**：前端统一使用不含 `token/password/secret/credential` 子串且不在 `NEVER_SYNC` 黑名单的键名（例如 `theme`、`userPreferences`、`batchSettings`），乐观锁写入携带 `If-Match`，遇到 `409 STORAGE_VERSION_CONFLICT` 展示冲突提示并支持“采用服务端最新版 / 重试覆盖”，重置偏好调用 `DELETE /api/v1/user-storage/{key}`。

---

## 4. 任务拆解（T0～T8）

| 任务 | 端 | 内容 | 验收标准 |
|---|---|---|---|
| **T0** | 契约 | 更新 OpenAPI（含 `DELETE /user-storage/{key}`）并规划 T1 后同步再生成 `frontend/src/types/api.gen.ts` | `pnpm generate:api` 成功且 `pnpm typecheck` 通过 |
| **T1** | 后端 | **方案 A 微信扫码服务**：① 提取原版 `encodePayload` + `binFile`/`lz4XorEncode` 实现纯 Java 工具并过黄金样本对拍单测；② 落地 `WechatQrController` / `WechatQrService`（4 个端点、Redis 加密临时会话、按用户限流、零明文返回、审计 `TOKEN_IMPORT`）；③ 重新导出 `openapi-v1.json` 与 `api.gen.ts` | 后端单测 + Mock 外部 HTTP 的集成测试全绿（含归属 404、过期、重导、审计无明文）；`.\mvnw.cmd clean verify` 全绿 |
| **T2** | 前端 | **应用壳、双主题与 API 客户端层**：`styles/tokens.css`（承接 `MASTER.md`）、`AppLayout`（侧边栏/顶栏/主题切换/改密弹窗/登出/`ROLE_ADMIN` 菜单守卫）、`src/api/{gameTokens,tasks,storage,admin}.ts`（全部接入 `api.gen.ts` 类型）、`DashboardPage` 替换 `ConsoleHome` | `lint/typecheck/test/build` 通过；普通用户看不到管理端菜单，强访 `/admin/*` 重定向或展示 403 提示 |
| **T3** | 前端 | **Token 保险箱页**：掩码列表、**微信扫码登录弹窗**（生成二维码 → 轮询状态 → 命名模板与角色勾选 → 确认入库）、分组 CRUD 与成员增删、角色列表与编辑、受限明文查看弹窗（仅内存，关闭即清、429 展示倒计时）、软删确认 | 单测覆盖扫码状态机与 reveal 内存清理；页面在浅/深主题与 375~1440 宽度正常展示 |
| **T4** | 前端 | **任务模板与定时计划页**：模板列表/新建/编辑/删除（含被引用 409 提示、JSON 64KB 校验）；计划列表/新建/编辑（cron 校验、按分组快捷勾选目标 Token）/pause/resume/手动触发 Run/删除 | 模板与计划 CRUD、409/422 错误提示均经组件测试或联调验证 |
| **T5** | 前端 | **Run 时间线与日志页**：按计划筛选 Run 分页列表、Run 详情与步骤状态卡片、取消按钮（仅 PENDING/RUNNING 可用）、日志面板（`GET /logs?afterSeq=` 2 秒轮询、隐藏标签页暂停、手动上滚暂停自动滚底、上限 1000 条） | 单测验证增量 `afterSeq` 去重、环形截断与隐藏页签停止轮询 |
| **T6** | 前端 | **个人设置/云同步 + 管理端页**：个人资料与改密表单（改密后保持当前会话可用）、`user_storage` 偏好同步（主题/布局偏好、409 冲突处理、`DELETE` 重置）；管理员审计日志页（按 `action`/`userId`/时间范围过滤与分页）与踢人操作 | 单测验证 `If-Match` 409 冲突恢复流程；非管理员无入口且接口 403 正确处理 |
| **T7** | 决策/可选 | **`GameFrame` 兼容岛评估**：确认本阶段是否迁入 `public/game/**` 包装 `/game` 单开兼容岛，或待 Phase 5 协议就绪后再决定（默认先落决策记录，不阻断控制面 G4） | 明确结论写入本计划 §7 执行记录 |
| **T8** | 全栈 | **G4 验收与 E2E**：编写 Playwright 主流程 E2E（登录 → 刷新静默恢复 → 微信扫码 Mock 入库/分组/软删 → 模板/计划/Run → 云同步/改密 → 管理员审计 → 登出），并检查 `localStorage`/`IndexedDB` 零敏感凭据；产出 `docs/api/G4-VERIFICATION.md` | 后端 `clean verify` 全绿；前端 `lint/typecheck/test/build` + Playwright E2E 全部通过（`--repeat-each=3` 稳定） |

---

## 5. 验证门禁（G4）

```powershell
# 后端全量
cd backend
.\mvnw.cmd clean verify -B -ntp

# 前端四件套 + E2E
cd ..\frontend
pnpm lint && pnpm typecheck && pnpm test && pnpm build && pnpm test:e2e

# 迁移工具单测
cd ..\scripts\migration
node --test
```

G4 通过标准：
1. 后端全量测试通过且无明文凭据出现在日志、列表接口、扫码响应或审计 detail 中；
2. 前端四件套 0 error / 0 warning，Playwright 覆盖登录、刷新恢复、Token 微信扫码获取、任务管理、设置同步与登出主链路；
3. 浏览器 `localStorage` 与 `IndexedDB` 中不含 `accessToken` 与任何游戏凭证明文；
4. 所有新增页面均在浅色/深色主题下核对可读性与状态表达。

---

## 6. 主要风险与缓解

| 风险 | 影响 | 缓解措施 |
|---|---|---|
| 原版 Cocos 模块 `"13"`（`lz4XorEncode` / `encMsg`）逆向提取有细微字节差异 | T1 后端无法生成有效的游戏角色凭据 | T1 拆出独立前置 Spike：先用原版 JS 跑出黄金输入/输出样本，Java 实现逐字节对拍通过后再接接口 |
| 微信开放平台 `qrconnect` HTML 结构或轮询响应变更 | 扫码二维码解析失败 | 解析器收敛在独立 Adapter 类，保留正则兜底与清晰错误码（`WECHAT_QR_FETCH_FAILED`），单测覆盖典型响应 |
| 扫码成功后用户长时间不点确认 | Redis 临时会话积压 | Redis 强制 TTL（扫码中 120s、已确认 300s），入库完成立即 `DEL`，且按用户限制创建频率 |
| OpenAPI 契约与前端类型漂移 | 前后端联调类型报错 | 每次新增/改动后端接口（T0/T1）后立即重导 `openapi-v1.json` 并运行 `pnpm generate:api` |

---

## 7. 执行记录（实施时回填）

| 任务 | 日期 | 完成内容 | 踩坑 | 验收结果 |
|---|---|---|---|---|
| 准备项 | 2026-12-17 | 补齐 `DELETE /api/v1/user-storage/{key}`（支持可选 `If-Match` 乐观锁与 409 冲突返回）及 `NEVER_SYNC` 本机键拦截；对齐 `scripts/migration/` 原版真实键名（`gameTokens`、`task-templates`、`tokenGroups`、平铺设置键提取与 33 键映射表）；起草本计划文档 | 原版旧 UI 键 `tokenViewMode`/`tokenSortConfig` 命中 `token` 敏感子串拦截，Phase 4 统一改存于 `userPreferences` 避开敏感键规则 | 已合入 `main@d0877e5` 并推送远端；后端 140/140、迁移脚本 3/3、前端四件套全绿 |
| T0 + T1 | 2026-12-17 | 落地**方案 A 后端微信扫码会话全链路**：引入纯 Java `commons-compress` 1.28.0 实现 LZ4 Frame；编写 `HortorPayloadCodec`、`BonCodec`、`GameEnvelopeCodec` 并通过原版 JS 黄金样本逐字节对拍；实现 `WechatGameGateway` / `HttpWechatGameGateway`、`WechatQrRateLimiter`（20 次/小时/用户）、`WechatQrService` / `WechatQrController`（4 端点，Redis 临时会话经 `TokenCipher` 加密 `combUser`，确认后同事务写入 `game_tokens(platform=wechat)` + `game_roles` + `audit_logs(TOKEN_IMPORT)` 并立即销毁会话）；重新导出 `docs/api/openapi-v1.json`（38 path / 64 schema）并生成 `frontend/src/types/api.gen.ts` | 本机 IDE 在 8080 端口已有运行实例，导出 OpenAPI 改用临时隔离端口 `--server.port=18080` 获取完整最新契约后规整 `servers[0].url` | `.\mvnw.cmd clean verify -B -ntp` 22 类 147/147 全绿且 JAR 重打包成功（含 `WechatProtocolCodecTest` 4/4 与 `WechatQrApiIntegrationTest` 3/3）；`pnpm generate:api` 与前端四件套全绿 |
| T2 + T3 | 2026-12-17 | 落地 React 应用壳、双主题、API 客户端层与 Token 保险箱完整套件：`styles/tokens.css`（承接原版 `MASTER.md` v2 单一强调色与浅/深主题）、`uiStore`、`AppLayout`（侧边栏折叠、主题切换、`ChangePasswordModal`、`ROLE_ADMIN` 菜单与 `AdminRoute` 守卫）、`src/api/{gameTokens,tasks,storage,admin,queryKeys}.ts`（全量接入 `api.gen.ts`）、`DashboardPage`（替换 `ConsoleHome`）、`TokensPage`（搜索/分组筛选/重命名/软删）、`WechatQrModal`（方案 A 唯一扫码获取入口：二维码展示、1.5s 轮询+隐藏页签暂停、角色命名模板预览与多选入库、关闭自动取消服务端会话）、`TokenGroupsDrawer`、`TokenRolesDrawer`、`TokenRevealModal`（仅局部内存持有、关闭即清、429 限流提示） | `cross-tab-refresh.e2e.ts` 需补充概览页统计接口的 mock，避免未 mock 请求穿透到本机后端触发 401；`playwright.config.ts` 对齐 `localhost:5173` 以复用本地 Vite；消除全部 4 条 `oxlint` warning 达成 0 warning 门禁 | `pnpm lint`（0 warning）/ `pnpm typecheck` / `pnpm test`（4 文件 15/15）/ `pnpm build` / `pnpm test:e2e`（2/2，含新增 `tokens-wechat-qr.e2e.ts`）全绿 |
| T4 | 2026-12-17 | 落地任务模板与定时计划页：`pages/tasks/TemplatesPage.tsx`（列表/新建/编辑/删除、config JSON 对象与 64KB 字节上限校验、被引用 409 提示）、`pages/tasks/SchedulesPage.tsx`（模板选择、6 段 cron 前端校验、目标 Token 多选与按分组快捷勾选/反选、启停、手动触发 Run 后跳转详情、删除）；`utils/taskHelpers.ts` 提取纯校验/合并逻辑 | antd v6 中 `Modal` 的 `destroyOnHidden` 会卸载未连接的 `Form`，改为 `forceRender` 保持表单实例连接；`Alert` 改用 v6 的 `title` 属性 | `utils/taskHelpers.test.ts` 覆盖；`pnpm lint`/`typecheck`/`test`/`build` 通过 |
| T5 | 2026-12-17 | 落地 Run 时间线与日志页：`pages/tasks/RunsPage.tsx`（按定时计划筛选 + 服务端分页 + 跳转详情）、`pages/tasks/RunDetailPage.tsx`（Run 状态/基础信息/步骤与 checkpoint/仅 PENDING·RUNNING 可取消）、`pages/tasks/useRunLogs.ts`（2 秒轮询、`afterSeq` 增量、隐藏标签页暂停、手动上滚暂停自动滚底与恢复按钮、上限 1000 条）；`utils/logBuffer.ts` 提供去重/环形截断/轮询器纯逻辑 | TanStack Query 默认后台不轮询，Run 详情 `refetchInterval` 仅在 PENDING/RUNNING 生效；移除已弃用的 antd `List` 组件改用普通列表 | `utils/logBuffer.test.ts` 验证 afterSeq 增量/去重/环形截断/隐藏跳过/防并发重入；四件套通过 |
| T6 | 2026-12-17 | 落地设置云同步与管理端页：`pages/settings/SettingsPage.tsx`（个人资料、内嵌改密表单保持当前会话、`userPreferences` 主题/侧边栏偏好同步与恢复、通用 `user_storage` 键查看/编辑/新增/重置、409 冲突弹窗支持“采用服务端最新版 / 重试覆盖”）、`utils/storageSync.ts` 封装乐观锁读写与冲突重试；`pages/admin/AuditLogsPage.tsx`（action/userId/时间范围过滤 + 服务端分页 + detail 展开）、`pages/admin/AdminUsersPage.tsx`（UUID 校验 + 确认后踢人）；`app/router.tsx` 用真实页面替换全部占位并新增 `/tasks/runs/:id` | Antd `AutoComplete` 下拉会遮挡相邻查询按钮，E2E 中先 Esc 关闭；`RangePicker` 不直接引入 dayjs 类型，用 `dateStrings` 转 ISO | `utils/storageSync.test.ts` 验证 409 冲突恢复/删除重置/敏感键拦截；E2E 覆盖模板/计划/触发 Run/日志增量/取消、改密/冲突覆盖/重置/审计过滤/踢人；`pnpm lint`（0 warning）/`typecheck`/`test`（7 文件 32/32）/`build`/`test:e2e`（4/4，含新增 `tasks-settings-admin.e2e.ts`）全绿 |
| T7 | 2026-12-17 | 完成 `GameFrame` 兼容岛评估并新增 `docs/adr/0005-gameframe-island-deferral.md`：Phase 4 不迁入 `public/game/**`、不新增 `/game` 路由/菜单/占位页；保留 D2 兼容岛方向，待 Phase 5 Java `game-protocol` 与 Worker 就绪后再按独立 ADR 评估一次性短时效游玩凭据与 iframe 隔离边界 | 当前 v2 仓库无旧游戏运行时资产，且控制面零明文设计下尚无可下发给 iframe 的安全凭据链路；强行迁入会提前引入未完成的第三方边界 | 决策已写入 ADR 与本计划 §7，不阻断 G4；T8 继续执行 |
| T8 | 2026-12-17 | 新增 `frontend/e2e/g4-main-flow.e2e.ts` 状态化 API Mock 主链路（登录 → 刷新静默恢复 → 微信扫码入库/分组/软删/受限查看 → 模板/计划/Run 日志 → 改密/云同步 409 → 管理端审计 → 登出），并逐项检查 `localStorage` / `sessionStorage` / IndexedDB 零 Token 与零游戏明文，覆盖深色/浅色主题切换；产出 `docs/api/G4-VERIFICATION.md`；同步加固 `HttpWechatGameGateway`（关闭自动压缩协商、UTF-8/GB18030 响应解码）与前端扫码超时/错误清理 | Antd 两字中文按钮会自动插入空格，E2E 登录按钮需用 `/登\s*录/`；全链路用例约 15s，低于 30s 单测超时；IndexedDB 审计通过 `indexedDB.databases()` 遍历库与对象仓库 | 后端 `.\mvnw.cmd clean verify -B -ntp`：23 类 **150/150** 全绿且 JAR 重打包成功；前端 `lint`（0 warning）/ `typecheck` / `test`（7 文件 **32/32**）/ `build` 通过；`pnpm exec playwright test --repeat-each=3`：5 用例 × 3 = **15/15** 通过（1.9 min）；迁移工具 `node --test`：3/3 通过 |
