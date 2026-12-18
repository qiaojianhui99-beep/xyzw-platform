# G5 验收记录：Phase 5 game-protocol、Worker 队列与 SSE

日期：2026-12-18

结论：**G5 通过**（协议黄金样本逐字节对拍、多 Worker 并发领取不重复执行、租约回收、取消/检查点/UNKNOWN 保护、SSE `Last-Event-ID` 补齐与前端降级轮询均有自动化证据；边界见 §4）。

## 1. 自动化门禁结果

| 门禁 | 命令 | 结果 |
|---|---|---|
| 后端全量 | `backend> .\mvnw.cmd clean verify -B -ntp` | `BUILD SUCCESS`；`game-protocol` 7/7、`app` 158/158，共 26 个测试类（含新增 `GoldenProtocolParityTest`、`TaskWorkerIntegrationTest`、`TaskRunSseIntegrationTest`），JAR 重打包成功 |
| 前端 lint | `frontend> pnpm lint` | 0 warnings / 0 errors |
| 前端 typecheck | `frontend> pnpm typecheck` | 通过 |
| 前端单测 | `frontend> pnpm test` | 8 个测试文件 **39/39** 通过 |
| 前端构建 | `frontend> pnpm build` | 构建成功；保留既有 chunk 体积与 `INEFFECTIVE_DYNAMIC_IMPORT` 非阻断提示 |
| 主流程 E2E | `frontend> pnpm exec playwright test --repeat-each=3` | 5 用例 × 3 = **15/15** 通过 |
| 迁移工具 | `scripts/migration> node --test` | **3/3** 通过 |
| 契约同步 | `backend` 导出 `/v3/api-docs` → `docs/api/openapi-v1.json`；`frontend> pnpm generate:api` | OpenAPI 3.1.0 **38 path / 65 schema**（新增 `SseEmitter`，`events` 产出 `text/event-stream`）；`api.gen.ts` 已更新 |

## 2. Phase 5 逐项证据

### 2.1 P5-1 `game-protocol` 模块

- 新增 Maven 子模块 `backend/game-protocol/`（不依赖 Spring Web/Spring Context，仅 `commons-compress` 用于 LZ4 Frame 解压），`app` 以模块依赖引用。
- 迁移并收敛 BON 编解码、`lx`/`x`/`xtm` 封装与命令注册表：`BonCodec`、`GameEnvelopeCodec`、`Channel`、`GameMessage`、`CommandRegistry`、`Lz4JsFrameCompressor`、`XtmTransform`。
- 原 `app` 内重复的 `BonCodec`/`GameEnvelopeCodec` 已删除，`HttpWechatGameGateway`、`WechatQrService` 改引用模块；`WechatProtocolCodecTest` 4/4 回归通过。

### 2.2 P5-2 黄金样本逐字节对拍

- 新增导出脚本 `scripts/protocol-golden/export-golden.mjs`，从旧仓库 `src/utils/bonProtocol.js` 与 `registerDefaultCommands` 固定 `Math.random` / `Date.now` 导出夹具 `backend/game-protocol/src/test/resources/golden/golden-vectors.json`。
- 夹具规模：BON 明文 8 组（含字符串回引、Int64/Double、Unicode、二进制、DateTime、`_` 前缀忽略）、`lx` 3 组、`x` 3 组、代表性命令报文 21 组、全量命令注册表 **184** 条默认 body、响应解析 3 组。
- `GoldenProtocolParityTest` 7/7 通过：
  - BON 明文与旧 JS 逐字节一致；
  - `lx` 压缩（lz4js 兼容帧头/块压缩移植）+ 掩码加密与旧 JS 逐字节一致，且能解密旧 JS 密文；
  - `x` 前缀/掩码加密逐字节一致，整条命令密文一致，能解密旧 JS 密文；
  - 184 条命令名称与默认 body 全部一致；
  - 旧 JS 封装的响应可正确解析出 cmd/body；
  - 空帧、截断、未知 tag、非法字符串回引、尾随垃圾、坏信封头全部抛 `ProtocolDecodeException`（不静默返回 null）。

### 2.3 P5-3 SKIP LOCKED Worker

- 调度：`TaskSchedulerService` 扫描 `ENABLED` 计划，以上次 Run 的 `scheduled_for`（无则计划创建时间）为锚点，按 `UNIQUE(task_id, scheduled_for)` 幂等生成 `PENDING` Run，单次每计划补生成上限 100。
- 领取：`ScheduledTaskRunMapper.lockNextClaimable` 使用 `SELECT ... FOR UPDATE SKIP LOCKED LIMIT 1`，事务内 `PENDING → RUNNING`；`finishOwned`/`renewLease` 均校验 `lease_owner`，避免被取消/超时后覆盖终态。
- 执行：`TaskWorkerService` 支持步骤计划、租约每 `leaseDuration/3` 续期、步骤边界取消检查、步骤级 `checkpoint` JSONB（含 stepNo/name/status/finishedAt）、`UNKNOWN` 结果保护（标 UNKNOWN、停止后续步骤、Run FAILED、不重发）、日志 `TaskLogWriter` 行锁追加严格递增 `seq` 并在提交后发布 Redis 事件。
- 回收：`reclaimExpiredRuns` 锁定过期 `RUNNING` Run → `TIMEOUT`，运行中步骤标 `UNKNOWN` 并记录 WARN 日志。
- 迁移 `V9__worker_queue_indexes.sql` 新增租约回收与步骤查询索引。
- `TaskWorkerIntegrationTest` 6/6 通过（真实 PostgreSQL 17 + Redis 8.2）：调度幂等与暂停跳过；步骤检查点/单调日志/协议步骤；两个 Worker 并发领取 6 个 Run 无重复执行；UNKNOWN 不重试、失败终态；取消在步骤边界生效且执行中续租有效；租约过期回收 TIMEOUT + 步骤 UNKNOWN。
- 内置 `BuiltInStepExecutor` 支持 `mock` / `sleep` / `protocol` 步骤；`protocol` 步骤使用 `CommandRegistry` 构造并经 `x` 通道编码报文，只记录命令名与字节数，不输出参数与凭据，不建立真实游戏连接。

### 2.4 P5-4 SSE 实装与前端切流

- `GET /api/v1/task-runs/{id}/events` 实装为 `text/event-stream`：Bearer 鉴权、归属校验（他人/不存在 404）、`Last-Event-ID` 请求头或 `afterSeq` 起始游标（非法值 422）。
- `TaskRunEventStreamService` 先订阅 Redis Pub/Sub 再按 `Last-Event-ID` 从 PostgreSQL 分批补齐；订阅期间实时事件缓存后按 seq 去重输出；事件 `id = seq`、`event: log`；每 15 秒发送心跳注释；响应头 `X-Accel-Buffering: no`、`Cache-Control: no-cache`。
- 前端 `useRunLogs` 改为流式 `fetch` 订阅（`Authorization: Bearer` 头，Token 不进 URL），`Last-Event-ID` 断线重连补齐，接口失败/非 SSE 自动降级为 2 秒增量轮询并承接已收 seq；页面隐藏时暂停，可见时恢复；仍保留 1000 条上限。
- 新增 `sseLogStream` 纯解析/消费模块与 5 个单测；`logBuffer` 新增 SSE 日志种子降级用例；前端单测 8 文件 39/39。
- `TaskRunSseIntegrationTest` 2/2（随机端口真实 HTTP + PG17 + Redis8.2）：`Last-Event-ID` 补齐、实时事件顺序与去重、断线重连无丢失无重复；匿名 401、他人 404、非法 `Last-Event-ID` 422。
- E2E：`g4-main-flow.e2e.ts` Mock SSE 流并校验日志展示与 Bearer 头；`tasks-settings-admin.e2e.ts` Mock SSE 404 验证自动降级轮询继续收到增量日志。`--repeat-each=3` 15/15 通过。

## 3. 契约与测试数量

- OpenAPI：`docs/api/openapi-v1.json`（OpenAPI 3.1.0，38 path / 65 schema），`events` 响应为 `text/event-stream` → `SseEmitter`。
- 后端：`game-protocol` 7 用例、`app` 158 用例（较 G4 的 150 新增 Worker 6 + SSE 2），共 165 用例。
- 前端：单测 8 文件 39 用例（较 G4 的 32 新增 SSE 解析/消费 5 + 轮询种子 1，另含既有调整）；E2E 5 用例 × 3 轮 15/15。

## 4. 边界与遗留

- **真实游戏连接未启用**：P5-3 的 `protocol` 步骤只完成命令注册表构造与 `x` 通道编码校验，未实现真实 WebSocket 游戏会话连接、登录或命令收发；真实连接与 GameFrame 兼容岛仍按 ADR 0005 条件另行评估。
- **`xtm` 通道**：旧仓库 `bonProtocol.js` 的 `xtm` 依赖外部注入的 `globalThis.XXTEA`，仓库内无该实现与密钥；Java 侧 `XtmTransform` 默认透传（与旧 JS 缺少该全局对象时语义一致）并预留 SPI，未生成 `xtm` 密文黄金样本。
- **SSE 订阅窗口**：`RedisMessageListenerContainer.addMessageListener` 为异步建订，存在极短的“补发查询后但订阅尚未生效”竞态窗口；已支持 `Last-Event-ID` 重连补齐，未做服务端强制同步确认。
- **调度锚点**：以 `max(scheduled_for)` 作为游标；若手工创建了未来时间的 Run，可能推迟该计划后续自动调度（可在 Phase 6 前改为独立调度游标表）。
- **未完成收尾项**（沿用 `07-NEXT-STEPS.md`）：原生 Windows Redis 服务停用待管理员执行；T9 真实后端迁移联调仍为 NOT RUN；G1 执行记录待补；浏览器真实后端 + SSE 联调未在 E2E 中执行（Playwright 为状态化 Mock）。

## 5. 复现

```powershell
# 后端全量（自动拉起 PostgreSQL 17 / Redis 8.2 Testcontainers）
cd backend
.\mvnw.cmd clean verify -B -ntp

# 黄金样本重新导出（可选，需旧仓库只读副本）
cd ..
node scripts/protocol-golden/export-golden.mjs <old-repo-root> backend/game-protocol/src/test/resources/golden/golden-vectors.json

# 前端四件套与 E2E 稳定性复跑
cd frontend
pnpm lint
pnpm typecheck
pnpm test
pnpm build
pnpm exec playwright test --repeat-each=3

# 迁移工具单测
cd ..\scripts\migration
node --test
```
