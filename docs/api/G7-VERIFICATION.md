# G7 验收记录：Phase 7 真实游戏 WSS 会话、业务执行器、可视化观测与真机首测

日期：2026-12-19

结论：**G7 通过**（Phase 7 第一批与第二批 P7-2A/2B/2C/2D 全部落地；后端 `230/230`、前端单测 `49/49`、Playwright E2E 三轮 `18/18`、迁移工具 `3/3`、`compose.dev.yaml` 校验全绿；已按 `docs/ops/LIVE-GAME-DEBUG-GUIDE.md` 使用测试小号完成真实游戏服微信扫码入库、`role_sync` 只读连通、`hang_up_claim` 挂机领奖加钟与满槽 `4/4` 幂等跳过、Kettu 浏览器 `实时 SSE` 观测与筛选，以及 PostgreSQL/后端日志零凭据泄露核验；边界见 §3）。

---

## 1. 自动化门禁总览

| 门禁 | 命令 | 结果 |
|---|---|---|
| 后端全量（含 Testcontainers PG17 + Redis 8.2） | `backend> .\mvnw.cmd clean verify -B -ntp` | `BUILD SUCCESS`；`game-protocol` **7/7**、`app` **223/223**（含 `GameSessionAndWorkerIntegrationTest` 45/45、`DailyRoutineSupportTest` 6/6、`BatchActionSupportTest` 5/5、`OfficialConfigCacheTest` 2/2、`GameCredentialParserAndHangUpTest` 3/3、`WechatQrApiIntegrationTest` 4/4、`HttpWechatGameGatewayTest` 4/4），共 **230/230** 通过 |
| 前端四件套 | `frontend> pnpm lint && pnpm typecheck && pnpm test && pnpm build` | `oxlint` 0 warnings / 0 errors；`tsc -b` 通过；`vitest` 11 文件 **49/49** 通过；`vite build` 成功 |
| Playwright E2E（3 轮稳定复跑） | `frontend> pnpm exec playwright test --repeat-each=3` | 6 用例 × 3 = **18/18** 通过（含新增 `e2e/phase7-template-and-logs.e2e.ts` 表单/JSON 双向同步、未知键保留、`steps` 提示、SSE 日志多维筛选与 `轮询降级（2 秒）` 标识） |
| 迁移工具回归 | `scripts/migration> node --test` | **3/3** 通过 |
| 本地依赖编排配置 | `docker compose -f compose.dev.yaml config --quiet` | exit 0 |

---

## 2. Phase 7 逐项证据

### 2.1 第一批（P7-1）与第二批后端执行器（P7-2A / P7-2B）

- **实时游戏 WSS 会话层（`integration.game`）**：`GameCredentialParser`（SSRF 主机白名单 + `maskedEndpoint` 去查询串）、`GameErrorCodes`、`JdkWebSocketGameSession`（RFC 6455 二进制分片重组、严格递增 `wireSeq`、单调 `ack`、`_sys/ack` 心跳 `sendLock` 串行化、写后超时/断连转 `GameCommandUncertainException` → `UNKNOWN` 不重发）、`GameSessionManager`（Worker 进程内并发信号量 + `RunSessionScope` 连接复用，仅在内存经 `TokenCipher` 解密）。
- **P7-2A 核心日常闭环**：`PresetTeamInfoNormalizer`（BFS 归一化 + `try/finally` 单次阵容恢复）、`OfficialGameConfig` / `HttpOfficialConfigFetcher` / `OfficialConfigCache`（固定官方 CDN 域名 + 版本校验 + 仅缓存不可变定义）、`DailyRoutineState`（服务端 `role.dailyTask` 三态补差与积分/活跃宝箱领取）、`DailyBossAndArenaSupport`（`serverTime()` UTC+8 `[06:00, 22:00)` 竞技场窗口、军团 BOSS `statisticsTime < dailyTime` 重置、基于 `dailyTime` 的周日～周六 BOSS ID 映射）。
- **P7-2B 9 类高频批量专项动作**：`BatchActionSupport`、`BlackMarketSupport`、`RedeemCodeSupport` 接入 `climb_tower`、`climb_weird_tower`、`batch_fish`、`batch_recruit`、`black_market_sync`（写入后二次 `store_getpurchase` 回读相等校验）、`redeem_codes`（脱敏日志 + 已兑换跳过）、`boss_tower`、`camp_challenge`、`legacy_claim`；`StepPlanner.PRESET_GAME_ACTIONS` 扩展至 19 项。
- **微信扫码联调加固（`4efb053`、`205e27f`）**：真机扫码联调过程中定位并修复了 3 个真实环境问题——将微信长轮询读超时提升至 `35s` 且超时返回 `PENDING`、修正微信 `408` 长轮询超时不再误删会话、前后端按 `sessionId` 串行化轮询防并发误删 `CONFIRMED` 会话；并优化 `SCANNED` 后附带 `&last=404` 挂起长轮询与前端加载蒙层反馈。

### 2.2 P7-2C 前端可视化配置与运行观测

- **19 类预设与表单/JSON 双向同步**：`taskHelpers.ts` 补齐全部 19 项预设；`templateConfigForm.ts`、`TemplateConfigFormPanel.tsx` 与 `TemplatesPage.tsx` 实现表单视图 / 高级 JSON 切换，表单合并保留未知扩展键（如 `x_note`），`config.steps` 或字段类型不匹配时保留高级 JSON 并提示，非法 JSON 或超过 64KB（65536 UTF-8 字节）时实时提示并禁用保存。
- **Run 传输模式标识与多维日志筛选**：`sseLogStream.ts` 增加 `onOpen` 回调、`useRunLogs.ts` 暴露 `{ logs, mode }`、`logFilter.ts` 与 `RunDetailPage.tsx` 实时显示 `实时 SSE` / `轮询降级（2 秒）` / `连接中` / `已暂停`，提供客户端级别多选（`INFO` / `WARN` / `ERROR`，兼容 `WARNING` / `FATAL`）、关键词与 `[账号名]` 下拉筛选且不重连 SSE。
- **OpenAPI 契约**：Token 探活按 `docs/08-PHASE7-GAME-EXECUTOR-PLAN.md` §5.3 保持可选未新增 REST 接口，`docs/api/openapi-v1.json` 保持 38 path / 65 schema 无漂移。

### 2.3 P7-2D 真实游戏服首测与零凭据泄露核验

在本地 `local` profile + 单 Worker（`XYZW_WORKER_ENABLED=true`，`XYZW_GAME_MAX_SESSIONS=2`）环境下，通过浏览器微信扫码入库测试角色并仅使用低战力测试小号（`爱吃小核桃-2-676868577`，未触碰大号）执行真实游戏服首测：

1. **微信扫码入库**：扫码解析 7 个角色并加密入库成功，Token 保险箱仅显示掩码摘要 `{"r****:0}`，未触碰任何手动/URL/手机号/BIN 导入途径。
2. **`role_sync` 只读连通首测**（Run ID `a6da72d1-7407-4eae-aebd-213f6624ec83`）：
   - Worker 领取执行，WSS 握手成功，日志输出脱敏地址 `wss://xxz-xyzw.hortorgames.com/agent`（无 `?p=`）；
   - `role_getroleinfo` 响应解码成功：`[爱吃小核桃-2-676868577] 角色同步成功 name=爱吃小核桃 lv=1300 power=2077307`；
   - 步骤与 Run 终态均为 `SUCCEEDED`。
3. **`hang_up_claim` 挂机领奖加钟与回读首测**：
   - 首轮（Run ID `caa0a7cd-5d41-4949-8726-592d3df8c987`）：`领取挂机奖励 1/1 - 成功` → `挂机槽位 0/4，精准补加钟 4 次` → `补加钟后服务器确认槽位 4/4` → `SUCCEEDED`；
   - 复跑幂等验证（Run ID `4e6ba99c-1278-458d-9888-f3682a8dd644`）：`服务器确认挂机助力槽位已满 (4/4)，跳过加钟` → `SUCCEEDED`，证实严格以服务端快照与 `serverTime()` 为真相源。
4. **Kettu 浏览器实际核验**：
   - `/tasks/templates`：核验全部 19 项分组预设、点击预设进入表单视图、开关实时更新字节数，Console 0 报错；
   - `/tasks/runs/caa0a7cd-5d41-4949-8726-592d3df8c987`：页面实时展示绿色 `实时 SSE` 标签与 7 条真实日志，输入关键词 `槽位` 即时过滤为 `显示 2 / 共 7 条（内存上限 1000）` 且不重连 SSE，Console 0 报错。
5. **§6.3 凭据零泄露核验**：
   - `task_logs` 敏感模式匹配数：**`0`**；
   - `audit_logs` 敏感模式匹配数：**`0`**；
   - `local-backend.log` 敏感模式匹配数：**`0`**。

---

## 3. 边界与遗留

- **真机覆盖范围**：本次真机首测按 `docs/ops/LIVE-GAME-DEBUG-GUIDE.md` 规范在测试小号上实测了微信扫码入库、`role_sync` 与 `hang_up_claim`（含满槽幂等）；完整 `daily_routine`（竞技场/BOSS/开箱）与 9 类批量专项动作（爬塔/怪塔/钓鱼/招募/黑市同步/兑换码/宝库/营地/残卷）均已由嵌入式 RFC 6455 二进制 WS 集成测试（45 个场景）及单元测试完整覆盖，真机按需逐项放开时需留意线上个别字段漂移（例如 `club_getinfo.siege` 领奖字段）。
- **跨 Worker 进程同账号互斥**：当前 `GameSessionManager` 使用 Worker 进程内并发信号量与 Run 作用域复用；单 Worker 联调无并发冲突，生产多 Worker 若需对同一游戏账号强串行，后续可补充 PostgreSQL advisory lock 或 Redis 分布式锁。
- **可选增强与延后项**：Token 一键连通探活接口（§5.3 方案 B）保持可选未启用；GameFrame 兼容岛仍按 `docs/adr/0005-gameframe-island-deferral.md` 延后；本机原生 Windows Redis 服务停用仍待管理员终端执行。
- **发布边界**：本次未执行 `git push`、未部署生产主机、未修改旧仓库。

---

## 4. 复现

```powershell
# 1. 全量自动化门禁（从 xyzw-helper-v2 根目录执行）
cd backend
.\mvnw.cmd clean verify -B -ntp
cd ..

cd frontend
pnpm lint
pnpm typecheck
pnpm test
pnpm build
pnpm exec playwright test --repeat-each=3
cd ..

cd scripts\migration
node --test
cd ..\..

docker compose -f compose.dev.yaml config --quiet

# 2. 本地真机联调启动与零泄露扫描（详见 docs/ops/LIVE-GAME-DEBUG-GUIDE.md）
docker compose -f compose.dev.yaml up -d --wait
$env:SPRING_PROFILES_ACTIVE = "local"
$env:XYZW_WORKER_ENABLED = "true"
$env:XYZW_GAME_MAX_SESSIONS = "2"
java -jar .\backend\app\target\app-0.0.1-SNAPSHOT.jar 2>&1 | Tee-Object -FilePath .\local-backend.log

# 另一个终端启动前端：cd frontend; pnpm dev
# 浏览器打开 http://localhost:5173/tokens 微信扫码添加测试号后，按手册跑 role_sync 与 hang_up_claim

# 零凭据泄露扫描（结果均须为 0 / 无输出）
docker compose -f compose.dev.yaml exec -T postgres psql -U xyzw -d xyzw_helper -Atc "SELECT count(*) FROM task_logs WHERE message ~ '(\?p=|&p=|combUser|credential=)' OR message ~ 'wss?://[^ ]+\?';"
docker compose -f compose.dev.yaml exec -T postgres psql -U xyzw -d xyzw_helper -Atc "SELECT count(*) FROM audit_logs WHERE detail::text ~ '(\?p=|&p=|combUser|credential)' OR detail::text ~ 'wss?://[^ ]+\?';"
Select-String -Path .\local-backend.log -Pattern '\?p=', 'combUser', '"credential"', 'wsUrl'
```
