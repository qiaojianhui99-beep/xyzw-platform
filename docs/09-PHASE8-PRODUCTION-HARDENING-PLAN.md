# Phase 8 生产上线前加固、真机全动作验证与可观测运维实施计划

| 项目 | 内容 |
|---|---|
| 文档性质 | Phase 8 实施计划、目标契约、测试矩阵与 G8 验收标准 |
| 文档版本 | v1.3（P8-1 / P8-3 / P8-4 CI 已合流落地并通过全量容器门禁；P8-2 B2～B4 与 Stage 0～3 待实跑） |
| 编写日期 | 2026-12-19（2026-12-25 刷新真实状态） |
| 编写基线 | `migrate/integration-20261225`（基于 `origin/main` `d55dc7c` 合流产线 C 与 T01–T08 修复） |
| 主要读者 | 后端开发、前端开发、AI 协作会话、测试与真机联调者、运维与发布负责人、项目维护者 |
| 硬性红线索引 | 第 1.1 节 |
| G8 门禁目标 | 第 6 节；验收记录必须在实跑后生成于 `docs/api/G8-VERIFICATION.md` |
| 前置依赖 | `docs/07-NEXT-STEPS.md`、`docs/08-PHASE7-GAME-EXECUTOR-PLAN.md`、`docs/api/G7-VERIFICATION.md`、`docs/ops/LIVE-GAME-DEBUG-GUIDE.md`、`docs/ops/DEPLOYMENT-AND-BACKUP.md`、`docs/ops/CANARY-AND-ROLLBACK.md`、`docs/migration/EXECUTION-LOG-2026-12-25.md` |
| 当前状态 | **Phase 8 工程门禁已就绪，真机与灰度待实跑：P8-1.1～P8-1.4、P8-3（指标/Webhook 前后端/保留清理+V13 索引/Dashboard 聚合与批量兼容）及 P8-4 CI 契约与 Compose 门禁均已实现并完成 Testcontainers 全量回归；P8-2 B2～B4 真机验证、老用户脱敏快照预演与 Stage 0～3 灰度尚未执行；G8 尚未通过。** |

> **状态边界（2026-12-25）：** 详见 `docs/migration/EXECUTION-LOG-2026-12-25.md` 与 `docs/migration/PR-AND-UAT-CHECKLIST-2026-12-25.md`。P8-1、P8-3 与 P8-4 的自动化与 Testcontainers 容器集成测试已全绿；P8-2 真机 B2～B4、老用户快照预演、P2 顺延项（KeyRing 轮换、安全扫描、Token 探活、管理端用户检索）与 Stage 0～3 放量仍未执行；`docs/api/G8-VERIFICATION.md` 不得提前创建或标为通过。

---

## 1. 背景、目标与红线继承

G7 完成后，项目已经具备真实游戏 WSS 会话、19 个任务预设、服务端状态驱动执行、可取消 Worker 与 Run 观测。但从「测试号功能可用」到「生产无人值守长期运行」仍有四类缺口：

1. **上线前硬缺陷**：容器默认 UTC 与业务期望的 `Asia/Shanghai` 产生 Cron 漂移；生产 `worker` 没有透传游戏连接与节流参数；多 Worker 时 `GameSessionManager` 只有进程内信号量，同账号可能跨进程并发；服务端返回 `200760` 或致命断线后没有把 Token 写回 `EXPIRED`，重扫也会生成新 `tokenId`，导致分组与计划绑定流失。
2. **真机覆盖不足**：19 个预设中只有 `role_sync` 与 `hang_up_claim` 在真实服实测；其余 17 类动作虽有嵌入式 WS 测试，仍可能受线上字段或错误码漂移影响。
3. **无人值守观测不足**：缺少 Prometheus 指标、主动通知、历史 Run/日志/审计清理和工作台异常提醒。
4. **发布前工程收尾不足**：缺少统一 CI 契约/编排门禁、主密钥轮换预案、原生 Windows Redis 停用收尾与多副本灰度准入。

### 1.1 五条硬性红线（继承 G7）

| # | 红线 | 对 Phase 8 的约束 |
|---|---|---|
| 1 | **Token 唯一获取途径是微信扫码** | 扫码原地续期仍是同一微信扫码链路；不得新增手动粘贴、URL、手机号验证码、BIN 文件或 `/api/hortor-ucenter` 入口。 |
| 2 | **凭据零泄露** | 明文只在 `TokenCipher` 与 `GameSessionManager` 内存出现；日志、SSE、异常、审计、Webhook、指标 Tag、前端响应与 URL 不得出现凭据、`?p=`、`combUser` 或完整密钥。 |
| 3 | **副作用结果未知不重发** | `GameCommandUncertainException` 仍转 `UNKNOWN` 并终止 Run；分布式锁、告警、重试、密钥轮换都不得改变这条规则。 |
| 4 | **服务端状态是真相源** | 日常、战斗、领奖、黑市、库存与 BOSS 次数都以本轮服务端快照判定；官方 `config.json` 只缓存不可变定义。 |
| 5 | **不擅自推送** | 实现只在当前分支提交；未经明确要求不 `git push`、不切换发布分支、不部署生产、不改旧仓库。 |

### 1.2 范围与不做的事

- 本阶段做：P8-1 生产硬缺陷修复、P8-2 剩余动作真机分批验证、P8-3 可观测/告警/保留治理/控制台补强、P8-4 发布门禁与灰度衔接。
- 本阶段不做：不恢复 GameFrame 兼容岛（继续按 `docs/adr/0005-gameframe-island-deferral.md` 延后）；不拆微服务；不在浏览器保存单命令接口；不绕过 Worker 由 API 直接连游戏 WSS；不提前创建 `docs/api/G8-VERIFICATION.md`。
- 设计原则：先修 P8-1，再开放多 Worker/灰度；所有外部输入（Webhook URL、二维码会话、调度时区）都按不可信输入校验；所有新增接口先写契约，再改代码和 OpenAPI。

---

## 2. P8-1：上线前 P0 稳定性与并发硬缺陷修复

P8-1 是上线阻断项。未完成本节前，生产 `XYZW_WORKER_REPLICAS` 必须保持 `1`，不得扩大灰度流量。

### 2.1 Cron 显式时区统一（`xyzw.worker.cron-zone`）

**当前代码事实：**

- `TaskWorkerRuntime` 当前以 `OffsetDateTime.now()` 调用 `schedulerService.scheduleDueRuns(...)` 与 `workerService.reclaimExpiredRuns(...)`。
- `TaskSchedulerService` 用 `CronExpression.parse(task.getCron())` 并以数据库返回的 `OffsetDateTime` 计算下一次时间，没有显式业务时区配置。
- `application.yml` 当前没有 `xyzw.worker.cron-zone`；`compose.yaml` 的容器沿用默认 UTC。
- `ScheduledTaskView` 当前只有 `id`、`templateId`、`cron`、`status`、`targetTokenIds`、`createdAt`、`updatedAt`，没有时区与下次触发预览；`SchedulesPage` 当前已有 6 段 Cron 输入与文本示例，但尚无时区标签与未来触发预览。

**目标契约：**

1. 在 `TaskWorkerProperties` 增加 `String cronZone = "Asia/Shanghai"`；启动时用 `ZoneId.of(...)` 校验，空值或非法时区直接阻止 Worker 启动并输出明确错误。
2. `TaskSchedulerService` 用注入的 `Clock` 与配置时区计算：
   - 把 `last` 或 `createdAt` 转成配置时区的 `ZonedDateTime` 作为锚点；
   - `CronExpression.next(anchor)` 在配置时区按挂钟时间推进；
   - 写库前统一转换为同一绝对时刻（`TIMESTAMPTZ` 语义），不能让 UTC+8 与 UTC 混用。
3. `TaskWorkerRuntime` 不再自己拼接无时区 `OffsetDateTime.now()` 传给调度器；调度器暴露可测试的 `scheduleDueRuns()`，内部统一使用配置时区与 `Clock`。租约时间仍按 UTC 绝对时刻记录。
4. 配置映射写入 `backend/app/src/main/resources/application.yml`：

```yaml
xyzw:
  worker:
    cron-zone: ${XYZW_WORKER_CRON_ZONE:Asia/Shanghai}
```

5. `ScheduledTaskView` 增加目标字段：`cronZone`（字符串）与 `nextRunTimes`（未来 3 次、ISO-8601 绝对时刻列表）。预览从当前时刻按配置时区计算，仅返回计算值，不创建 Run。若计划为 `PAUSED`，前端要明确标注是「配置预览」，不是即将执行。
6. `SchedulesPage` 在 Cron 表单与计划表格显示当前时区，并展示未来 3 次触发时间；时区文案来自 API，不在前端写死。修改后若新增字段影响 OpenAPI，必须重新导出 `docs/api/openapi-v1.json` 并执行 `pnpm generate:api`。
7. 兼容与边界：
   - 默认值固定为 `Asia/Shanghai`，保证现有用户 `0 0 8 * * *` 表示中国标准时间每天 08:00。
   - 运维显式设 `XYZW_WORKER_CRON_ZONE=UTC` 时，就按 UTC 解释 Cron；不隐式叠加 `TZ` 或主机时区。
   - 亚秒精度与原有唯一约束 `(task_id, scheduled_for)` 保持不变；禁止因时区重复生成同一计划时间。

**排期对照：**

| 场景 | Cron | 实际触发（UTC） | 实际触发（Asia/Shanghai） | 结论 |
|---|---|---|---|---|
| 当前无显式时区、容器为 UTC | `0 0 8 * * *` | 08:00 | 16:00 | 与用户预期相差 8 小时 |
| 目标配置 `Asia/Shanghai` | `0 0 8 * * *` | 00:00 | 08:00 | 正确 |
| 运维显式配置 `UTC` | `0 0 8 * * *` | 08:00 | 16:00 | 明确按 UTC 运行，不视为 Bug |

**测试要求：** 固定 `Clock` 的单测覆盖 `Asia/Shanghai`、`UTC`、跨日与 100 条补生成上限；集成测试在 Testcontainers PostgreSQL 上验证 `scheduled_for` 绝对时刻与唯一约束；非法时区启动测试；前端单测/E2E 验证时区标签、未来 3 次预览与暂停态说明。

### 2.2 生产编排补齐 `XYZW_GAME_*`

**当前代码事实：**

- `GameSessionProperties` 已有 `wsBaseUrl`、`allowedWsHosts`、`connectTimeout`、`commandTimeout`、`heartbeatInitialDelay`、`heartbeatInterval`、`commandDelay`、`maxConcurrentSessions` 字段。
- 当前 `application.yml` 只把 `xyzw.game.ws-base-url` 映射到 `XYZW_GAME_WS_BASE_URL`、把 `xyzw.game.max-concurrent-sessions` 映射到 `XYZW_GAME_MAX_SESSIONS`；`allowed-ws-hosts` 与 `command-delay` 尚未环境变量化。
- 当前 `compose.yaml` 的 `worker` 环境块没有 `XYZW_GAME_*`，也没有 `XYZW_WORKER_CRON_ZONE`；`.env.example` 同样未列出这些键。

**目标契约：**

1. 在 `application.yml` 增补：

```yaml
xyzw:
  worker:
    cron-zone: ${XYZW_WORKER_CRON_ZONE:Asia/Shanghai}
  game:
    ws-base-url: ${XYZW_GAME_WS_BASE_URL:wss://xxz-xyzw.hortorgames.com/agent}
    allowed-ws-hosts: ${XYZW_GAME_ALLOWED_WS_HOSTS:xxz-xyzw.hortorgames.com}
    command-delay: ${XYZW_GAME_COMMAND_DELAY:500ms}
    max-concurrent-sessions: ${XYZW_GAME_MAX_SESSIONS:2}
```

> 上面的 `allowed-ws-hosts` 用逗号分隔主机；默认只能包含受控官方域名。不要把 `*` 或任意用户输入加入白名单。

2. `compose.yaml` 的 `worker.environment` 显式透传：

```yaml
      XYZW_WORKER_CRON_ZONE: ${XYZW_WORKER_CRON_ZONE:-Asia/Shanghai}
      XYZW_GAME_WS_BASE_URL: ${XYZW_GAME_WS_BASE_URL:-wss://xxz-xyzw.hortorgames.com/agent}
      XYZW_GAME_ALLOWED_WS_HOSTS: ${XYZW_GAME_ALLOWED_WS_HOSTS:-xxz-xyzw.hortorgames.com}
      XYZW_GAME_MAX_SESSIONS: ${XYZW_GAME_MAX_SESSIONS:-2}
      XYZW_GAME_COMMAND_DELAY: ${XYZW_GAME_COMMAND_DELAY:-500ms}
```

3. `.env.example` 增补对应的可复制模板与注释：默认 WSS、单主机白名单、`XYZW_GAME_MAX_SESSIONS=2`、`XYZW_GAME_COMMAND_DELAY=500ms` 与 `XYZW_WORKER_CRON_ZONE=Asia/Shanghai`，并标明「多 Worker 前先完成 P8-1.3」。
4. 参数变更无需重打镜像，只需更新 `.env` 并滚动重建 `worker`。`docker compose -f compose.yaml --env-file .env config --quiet` 必须校验通过。
5. 安全边界：`XYZW_GAME_WS_BASE_URL` 与 `XYZW_GAME_ALLOWED_WS_HOSTS` 只由运维配置；凭据中的自定义 `wsUrl` 仍必须通过 `GameCredentialParser` 的协议与白名单校验，不得因新增环境变量放宽为任意 URL。

**测试要求：** 配置绑定单测覆盖 `500ms`/纯数字毫秒解析、逗号分隔主机列表、空列表拒绝或回退默认；Compose 静态检查确认 `worker` 与 `api` 的环境差异不被误写；现有 `GameCredentialParser` 白名单测试继续全绿。

### 2.3 跨 Worker 进程同账号分布式互斥锁

**当前代码事实：**

- `GameSessionManager` 的 `sessionSlots` 是进程内 `Semaphore`；`RunSessionScope` 只在当前 Run 内按 `tokenId` 复用会话。
- `TaskWorkerService` 当前按 `scheduled_task_runs` 使用 `FOR UPDATE SKIP LOCKED` 领取 Run，但同一 `tokenId` 的两条 Run 可被不同 Worker 同时领取；多 Worker 时没有跨进程同账号串行保障。
- 当前 Redis 已用于会话、限流与事件发布，项目已引入 `spring-boot-starter-data-redis`，TLS/密码由生产配置注入。

**目标契约：**

1. 新增按 `tokenId` 的 Redis 分布式锁，键固定为 `xyzw:lock:game-token:{tokenId}`；数据库和日志中不得把锁值或凭据当作显示名。
2. 在 `TaskWorkerService.executeClaimedRun` 开始执行模板前，对本次 Run 的 `targetTokenIds` 去重、按 UUID 字符串升序依次获取锁；全部获取后才创建 `RunSessionScope` 并发送任何游戏命令，避免不同目标顺序造成死锁。
3. 锁语义：
   - 获取：`SET key ownerToken NX PX ttl`；`ownerToken` 由 `workerId + runId + 随机 nonce` 构成；
   - 默认 `ttl=60s`，每 `20s` 看门狗续期（比默认 `command-timeout=8s` 长，允许安全余量）；可通过 `xyzw.worker.account-lock.*` 配置，但必须满足 `ttl > commandTimeout + 2 × renewInterval` 的启动校验；
   - 等待锁采用短间隔与取消检查，默认获取超时 `30s`；超时发生在任何游戏命令之前，步骤记 `FAILED`（错误类型 `ACCOUNT_LOCK_TIMEOUT`），不得标记 `UNKNOWN`，也不自动重排；
   - Run 结束、异常、取消与 `RunSessionScope.close()` 一律在 `finally` 释放已持有的锁；进程崩溃时由 TTL 自动过期；
   - 续期失败时立即停止发起新命令；如果当时已有在途写命令，仍按 `UNKNOWN` 保护，不自动重试。
4. 安全 Lua 释放脚本只删除自己持有的锁，禁止直接 `DEL`：

```lua
-- KEYS[1] = xyzw:lock:game-token:{tokenId}
-- ARGV[1] = ownerToken
if redis.call('GET', KEYS[1]) == ARGV[1] then
  return redis.call('DEL', KEYS[1])
end
return 0
```

5. 锁实现必须 fail-closed：Redis 连接失败、续期异常或无法确认所有权时，不执行任何新游戏写命令；不得退化成仅进程内锁继续跑。
6. 配置目标（待实现）：

```yaml
xyzw:
  worker:
    account-lock:
      enabled: true
      ttl: 60s
      renew-interval: 20s
      acquire-timeout: 30s
      retry-interval: 500ms
```

**测试要求：**

- Testcontainers Redis + 两个 Worker 上下文并发领取同一 `tokenId`：任一时刻只有一个执行者进入 `GameActionExecutor`，第二个等待后顺序执行或按超时得到明确 `FAILED`。
- 两 Worker 目标顺序相反时无死锁；取消等待中的 Run 不留下锁。
- 模拟续期失败/租约丢失：当前在途命令只产生一次 `UNKNOWN`，不发生第二条写命令。
- Lua 释放脚本测试：错误 owner 不能删除，过期后新 owner 可重新获取。
- 现有 G5/G7 的队列、租约、SSE 与 `UNKNOWN` 测试不回退。

### 2.4 凭据过期态写回与微信扫码原地续期

**当前代码事实：**

- `game_tokens.status` 的约束已是 `ACTIVE / REVOKED / EXPIRED`；`TokensPage` 已渲染 `EXPIRED` 标签。
- `GameSessionManager` 只读取 `status = 'ACTIVE'` 的 Token；`GameErrorCodes.isSessionFatalCode` 识别 `200760`，`GameErrorCodes.isFatalCloseReason` 识别 token/expired/other login/kick/replaced/conflict/登录/过期等致命关闭原因。
- 当前 `GameActionExecutor.sendPrepared` / `sendPreparedBusiness` 对 `200760` 走步骤失败，未写回 `game_tokens.status = 'EXPIRED'`；`JdkWebSocketGameSession` 当前对致命关闭把在途命令转 `GameCommandUncertainException`。因此目前数据库没有随真实失效自动过期。
- 当前 `WechatQrConfirmRequest` 只有 `selections`；`confirmSession` 每个勾选角色调用 `confirmImportEntries` 新建 `UUID` Token 并新建角色绑定，没有 `targetTokenId` 原地更新路径。
- 当前 `token_group_members`、`scheduled_task_targets` 都以 `token_id` 绑定 `game_tokens.id`；若重扫生成新 `id`，这些绑定会丢失。

**目标契约：**

1. **过期写回（幂等）**
   - 收到明确业务码 `200760`，或 WebSocket 关闭原因命中 `GameErrorCodes.isFatalCloseReason` 时，对该 Token 执行条件更新：
     `UPDATE game_tokens SET status = 'EXPIRED', updated_at = now() WHERE id = ? AND user_id = ? AND status = 'ACTIVE'`。
   - 只有实际更新 1 行时写审计 `TOKEN_EXPIRED`；连续多次收到 200760 不得重复写多条审计。
   - 审计 `detail` 只能包含 `source`（如 `game_command` / `game_ws_close`）、`command`（固定命令名，如可得）、`errorCode`（如 `200760`），不得包含凭据、完整响应、URL query 或账号凭据。
   - 原步骤语义不变：`200760` 是明确失败（`FAILED`）；若命令已经写出后因致命关闭变成结果不确定，步骤保持 `UNKNOWN`，Run 保持 `FAILED` 且不重发。
   - `REVOKED` Token 不被改写；非本人 Token 不可由 Worker 改写。

2. **原地续期接口**
   - 扩展现有 `POST /api/v1/game-tokens/wechat-qr/sessions/{sessionId}/confirm` 的请求 DTO：增加可选 `targetTokenId`（UUID）。不新增第二个 Token 入口。
   - `targetTokenId` 缺省时保持现有导入行为；提供时必须满足：
     - 当前用户拥有该 Token，且状态为 `EXPIRED`（不以接口续期 `REVOKED` Token）；
     - `selections` 恰好为 1 项，且选中角色的 `roleId`、`serverName` 与现有 `game_roles`（`role_key`、`server`）匹配；
     - 仍使用已 `CONFIRMED` 的微信扫码会话，后端换取新凭据后在同一数据库事务中更新原记录。
   - 更新效果：保留原 `id`、`user_id`、`token_groups` 成员关系、`scheduled_task_targets`、`game_roles` 与计划绑定；只轮换 `credential`、`credential_fingerprint`、`masked_hint`、`status='ACTIVE'`、`updated_at`。新指纹与其他有效 Token 冲突时返回明确业务错误，不覆盖他行。
   - 加密时 AAD 仍使用 `userId:tokenId:credential`，其中 `tokenId` 是原 `id`；不得把新凭据返回给前端或写入日志/SSE。
   - 成功后写审计 `TOKEN_CREDENTIAL_ROTATED`，目标为原 `tokenId`；`detail` 仅含 `source: "wechat_qr"`、`previousStatus`、`newStatus`、`roleKey`、`server`，不含凭据、指纹、`wxUuid`、`combUser`、`p=`。
   - 仅在数据库事务提交后销毁 Redis 扫码会话；并发确认使用数据库条件更新或会话级互斥，只有一次能成功轮换。

**请求示例（Phase 8 目标契约，尚未实现）：**

```text
POST /api/v1/game-tokens/wechat-qr/sessions/{sessionId}/confirm
```

```json
{
  "targetTokenId": "5f0c8d5e-5b55-4c7a-93d3-3fd51f77a001",
  "selections": [
    {
      "roleId": "role-123",
      "serverId": 1001,
      "accountName": "测试小号"
    }
  ]
}
```

**`data` 数组元素示例（保持现有 `TokenSummaryView` 响应形状）：**

```json
{
  "id": "5f0c8d5e-5b55-4c7a-93d3-3fd51f77a001",
  "platform": "wechat",
  "accountName": "测试小号",
  "maskedHint": "abc****xyz",
  "status": "ACTIVE"
}
```

**状态流转：**

| 当前状态 | 事件 | 目标状态 | 数据动作 |
|---|---|---|---|
| `ACTIVE` | 游戏返回 `200760` 或命中致命关闭原因 | `EXPIRED` | 条件更新原行；写 `TOKEN_EXPIRED` 审计；不删分组/计划 |
| `EXPIRED` | 已登录用户通过微信扫码确认并绑定 `targetTokenId` | `ACTIVE` | 原地更新凭据与掩码；保留 `tokenId`、角色、分组、计划；写 `TOKEN_CREDENTIAL_ROTATED` |
| `REVOKED` | 扫码续期请求 | 保持 `REVOKED` | 返回业务错误，不复活 |
| `ACTIVE` / `EXPIRED` | 普通 `targetTokenId` 缺省扫码确认 | 现有逻辑 | 新建 Token（兼容现有行为） |

**前端与审计：**

- `TokensPage` 对 `EXPIRED` 行显示「微信扫码续期」动作，打开现有 `WechatQrModal` 并携带 `targetTokenId`；弹窗仍走同一创建/轮询/确认会话，不提供任何手工 Token 输入。
- 确认成功后刷新 Token 列表；若分组/计划页缓存存在，只需刷新其 Token 摘要，不修改计划的目标 ID。
- 审计日志新增 `TOKEN_EXPIRED`、`TOKEN_CREDENTIAL_ROTATED` 的展示文案；详情仅展示状态、角色、服务器与来源。

**测试要求：**

- `GameErrorCodes` / `GameActionExecutor`：200760 业务错误、致命关闭、网络断开（非致命）三类分流；200760 只把原 ACTIVE 改 EXPIRED 一次；非致命断连只走 UNKNOWN，不误标过期。
- `WechatQrService` + Testcontainers PostgreSQL/Redis：续期后 Token 数不增加、原 ID 不变、分组/计划保留；原角色不匹配被拒绝；他人 Token / REVOKED / 非 CONFIRMED 会话均失败；审计 detail 不含任何敏感串。
- 前端单测/E2E：EXPIRED 标签和续期按钮可见；成功回调刷新列表；普通新增扫码流程不回归。

---
## 3. P8-2：剩余 17 类游戏动作真机分批放开计划

### 3.1 现状与总原则

- 当前 19 个预设定义在 `StepPlanner.PRESET_GAME_ACTIONS` 与 `frontend/src/utils/taskHelpers.ts`；G7 真机只验证了 `role_sync` 与 `hang_up_claim`。
- 剩余 17 个是：`daily_routine`、`game_sign_in`、`club_sign_in`、`claim_mail`、`collection_free`、`legacy_claim`、`bottle_claim`、`climb_tower`、`climb_weird_tower`、`boss_tower`、`camp_challenge`、`open_box`、`black_market`、`batch_fish`、`batch_recruit`、`black_market_sync`、`redeem_codes`。
- 本节是 **实施后的真机验证计划**：代码已存在不等于真机通过；每批必须使用隔离测试小号、单 Worker、低额度配置，并在每批结束执行 `docs/ops/LIVE-GAME-DEBUG-GUIDE.md` 第 6.3 节零泄露核验。
- 出现 `UNKNOWN` 立即停止整批；先在游戏内确认状态，再决定是否开启下一批。不要用同一模板自动补跑。

### 3.2 四批风险顺序

| 批次 | 风险档位 | 动作 | 核心目的 | 进入下一批条件 |
|---|---|---|---|---|
| B1 | 低副作用只读 | `daily_routine`（全写开关关闭） | 验证官方配置版本、`role.dailyTask`、账号/服务器时间与服务端状态摘要 | 步骤 `SUCCEEDED`；日志无完整响应、无凭据；字段类型可解释 |
| B2 | 基础日常与领奖 | `game_sign_in`、`club_sign_in`、`claim_mail`、`collection_free`、`legacy_claim`、`bottle_claim`；`daily_routine` 基础子集 | 验证签到、邮件、珍宝阁、残卷、盐罐与日常补差；确认已领/无奖励自动跳过 | 每个动作至少一次成功或合法幂等跳过；无未知结果 |
| B3 | 阵容切换与战斗 | `climb_tower`、`climb_weird_tower`、`boss_tower`、`camp_challenge`；`daily_routine` 竞技场/BOSS 低额度子集 | 验证 BFS 读取阵容、切阵容与 `finally` 恢复、战斗次数与领奖字段 | 每场完成后原阵容恢复；服务器返回次数/层数一致；`club_getinfo.siege` 已核对 |
| B4 | 消耗型批量动作 | `open_box`、`black_market`、`batch_fish`、`batch_recruit`、`black_market_sync`、`redeem_codes`；`daily_routine` 消耗子集 | 验证库存/货币/BOSS/黑市/兑换码边界、10 连拆分、写后回读与脱敏 | 小额度全部成功或合法跳过；库存变化与日志一致；零泄露扫描为 0 |

### 3.3 B1：只读日常基线

建议在 `daily_routine` 模板使用以下「全关」配置。它仍会读取官方配置版本和 `role_getroleinfo` 快照，但不触发分享、购买、领取、战斗、开箱或商店写入：

```json
{
  "share": false,
  "friendGold": false,
  "buyGold": false,
  "buyGoldTimes": 1,
  "freeRecruit": false,
  "claimHangUp": false,
  "claimReward": false,
  "fillHelpSlots": false,
  "claimBottle": false,
  "openBox": false,
  "blackMarket": false,
  "claimCollection": false,
  "clubSignIn": false,
  "claimMail": false,
  "arenaEnable": false,
  "arenaFormation": 1,
  "arenaMaxBattles": 0,
  "bossTimes": 0,
  "bossFormation": 1,
  "dailyBossTimes": 0,
  "claimDailyTaskPoints": false,
  "claimDailyPointRewards": false,
  "claimWeeklyPointRewards": false
}
```

验收点：

- 日志出现 `官方任务配置就绪 version=... tasks=...` 与 `服务端日常状态 dailyTime=... tasks=... pending=... claimable=... claimed=...`；
- `dailyTime` 为正数、进度值为预期整数，不出现异常字段错误；
- `unknown`、`credential`、`combUser`、`?p=` 扫描为 0；
- 该 Run 不产生 `system_mysharecallback`、`task_claim*`、战斗或商店写命令。若出现写入，停止并修复配置门控。

### 3.4 B2：基础日常与领奖参数

按以下顺序单独创建模板，每个动作各跑一次：

| 动作 | 建议配置 | 预期日志/服务端结果 |
|---|---|---|
| `game_sign_in` | `{}` | 依次执行 `system_signinreward` 与 `legion_signin`；已签到/未入团显示跳过 |
| `club_sign_in` | `{}` | 仅 `legion_signin`，合法幂等跳过可接受 |
| `claim_mail` | `{}` | `mail_claimallattachment` 成功或无附件可领 |
| `collection_free` | `{}` | `collection_claimfreereward` 成功或已领跳过 |
| `legacy_claim` | `{}` | 有奖励时显示领取成功；无可领时显示跳过 |
| `bottle_claim` | `{}` | 停止、启动、领取盐罐三命令有序完成；无盐罐/无可领时可接受 |

`daily_routine` 基础子集示例（不开战斗和消耗型动作）：

```json
{
  "share": true,
  "friendGold": false,
  "buyGold": false,
  "freeRecruit": false,
  "claimHangUp": true,
  "claimReward": true,
  "fillHelpSlots": false,
  "claimBottle": true,
  "openBox": false,
  "blackMarket": false,
  "claimCollection": true,
  "clubSignIn": true,
  "claimMail": true,
  "arenaEnable": false,
  "bossTimes": 0,
  "dailyBossTimes": 0,
  "claimDailyTaskPoints": true,
  "claimDailyPointRewards": true,
  "claimWeeklyPointRewards": false
}
```

每跑完一个动作，结束 Run 后重新读取 `role_getroleinfo`，确认服务端状态与新 Run 的补差一致；绝不通过重发写命令来“催成功”。

### 3.5 B3：阵容切换与战斗

| 动作 | 低风险配置 | 预期核对点 |
|---|---|---|
| `climb_tower` | `{"formationId":1,"maxClimb":2,"autoClaimRewards":true}` | 初始体力、每次成功、最大 2 次与恢复阵容；遇到 `1500040` 先领奖再继续，最多补偿 5 轮 |
| `climb_weird_tower` | `{"formationId":1,"maxClimb":2,"claimFreeEnergy":false,"mergeItems":false,"maxMergeRounds":1,"autoClaimTasks":false}` | 只验证怪塔战斗与恢复，先不引入免费能量、任务与合成副作用；`12200020` 先补领章节奖励 |
| `boss_tower` | `{"towerRange":"auto","bossCount":1,"boxCount":1}` | 先读取 `bosstower_getinfo` 的 `towerId`；核对 1 次 BOSS、1 次开箱与层数 |
| `camp_challenge` | `{"formationId":1,"maxChallenges":1,"claimTasks":false}` | 先读 `presetteam_getinfo` 与 `club_getinfo`；核对今日次数、目标、挑战结果与阵容恢复 |

`daily_routine` 战斗子集（可直接作为独立模板；其余写入开关全部显式关闭）：

```json
{
  "share": false,
  "friendGold": false,
  "buyGold": false,
  "buyGoldTimes": 1,
  "freeRecruit": false,
  "claimHangUp": false,
  "claimReward": false,
  "fillHelpSlots": false,
  "claimBottle": false,
  "openBox": false,
  "blackMarket": false,
  "claimCollection": false,
  "clubSignIn": false,
  "claimMail": false,
  "arenaEnable": true,
  "arenaFormation": 1,
  "arenaMaxBattles": 1,
  "bossTimes": 1,
  "bossFormation": 1,
  "dailyBossTimes": 1,
  "claimDailyTaskPoints": false,
  "claimDailyPointRewards": false,
  "claimWeeklyPointRewards": false
}
```

注意：`arenaEnable=true` 只有在会话 `serverTime()` 落在 UTC+8 `[06:00, 22:00)` 才应产生竞技场战斗；窗口外应跳过而不是用本机时钟猜测。`bossTimes` 与 `dailyBossTimes` 都是本 Run 的自定义上限，实际以服务端剩余次数/`statistics` 为准。

### 3.6 B4：消耗型批量动作

| 动作 | 低额度配置 | 预期核对点 |
|---|---|---|
| `open_box` | `{"itemId":2001,"number":1}` | 只开 1 个测试箱；库存与剩余数量扣减；`400010/400000` 为可解释拒绝 |
| `black_market` | `{}` | 严格按当前游戏内采购清单执行一次；检查库存/货币与返回业务码 |
| `batch_fish` | `{"fishType":1,"count":1,"claimExchange":false}` | 初始鱼竿库存与成功次数；不触发累计积分兑换 |
| `batch_recruit` | `{"recruitType":1,"count":1}` | 仅 1 次招募；上限/库存不足时合法停止 |
| `black_market_sync` | `{"purchaseItemList":[{"itemId":2002,"discount":10}]}` | 先读 `store_getpurchase`；仅差异时写 `store_setpurchase`，写后回读相等；结果不一致时停止 |
| `redeem_codes` | `{"codes":["TEST-ONLY"],"platformType":"h5"}` | 使用真实测试码时须脱敏；已兑换跳过；不得打印完整兑换码；测试码不可提交到仓库 |

当日 `daily_routine` 消耗子集只能在这些单项稳定后开启，并继续使用小额度（例如 `buyGoldTimes: 1`、`openBox: true` 时 `number: 1`）。每批执行后继续跑完整门禁的零泄露查询。

### 3.7 字段漂移核对清单

真机字段有差异时，只记录字段名、类型、是否存在与影响，不记录完整响应、昵称以外的账号信息或任何凭据：

| 响应/字段 | 用途 | Phase 8 核对方式 | 变异处理 |
|---|---|---|---|
| `role_getroleinfo -> role.dailyTask.dailyTime` | 日常重置边界 | 记录数值与 `serverTime()` 相对关系 | 非正数或缺失：停止补差 |
| `role.dailyTask.complete` | 完成条件进度 | 核对对象键为 `completeCondition`、值为整数/`-1` | 结构变化：只报告漂移，不猜写 |
| `role.dailyTask.dailyPoint` / `dailyReward` | 日常积分与宝箱 | 核对点数与已领映射 | 与官方配置不匹配：停止领奖 |
| `role.hangUp` | 挂机槽位/加钟 | 沿用 G7 已验证路径；核对 `checkTime`/`helpFriend` 结构 | 缺失：跳过加钟 |
| `role.statistics` / `statisticsTime` | BOSS/招募等日计数 | 每次写前读取并记录计数变化 | 缺失：相关动作失败而非猜测 |
| `presetteam_getinfo` | 阵容读取/切换 | BFS 归一化后读取 `useTeamId` | 无法解析：跳过战斗 |
| `evotower_getinfo` | 怪塔能量、章节与任务 | 核对 `towerId`、章节奖励与 `taskClaimMap` | `taskClaimMap` 缺失：跳过任务领奖 |
| `club_getinfo.siege` | 营地挑战与任务领奖 | 必须核对 `taskProgress`、`taskClaimedMap` 字段结构；缺失时当前代码警告并跳过领奖 | 字段漂移：记录并更新实现/文档，不写猜测命令 |
| `bosstower_getinfo` | 宝库层数 | 核对 `towerId` 与允许层范围 | 范围不确定：停止 |
| `store_getpurchase` | 黑市清单回读 | 核对 itemId/折扣/排序规范化后相等 | 不一致：Run 失败且不重写 |

**真机记录模板（每批追加一行）：**

| 日期 | 批次/动作 | 测试账号别名 | Run ID | 结果 | 观察到的业务码/字段 | 零泄露计数 |
|---|---|---|---|---|---|---|
| 2026-12-20 | B1 只读日常基线 | 核桃-0-94087470 | cd1f2967-a1b0-4b44-bf40-48a44f107bc9 | SUCCEEDED | 官方配置 version=2bc549c405 tasks=10（dailyRewards=5/weeklyRewards=5/hangUpMs=5000）；dailyTime=1797696000 tasks=10 pending=1 claimable=0 claimed=9；未处理条件 1 跳过；无写命令；Token 仍 ACTIVE | 0 / 0 |

---

## 4. P8-3：可观测性、主动告警与控制台体验闭环

### 4.1 Micrometer / Prometheus 指标暴露

**当前事实：** 后端已有 `spring-boot-starter-actuator`，但没有 `micrometer-registry-prometheus` 依赖；Nginx 已对 `/actuator(/.*)?` 返回 404。Phase 8 的目标是只在内网暴露 Prometheus 端点，不回退外网屏蔽。

1. 在 `backend/app/pom.xml` 增加 `io.micrometer:micrometer-registry-prometheus`（版本由 Spring Boot BOM 管理）。
2. 仅给 `api` 与 `worker` 增加内部监控读取能力；不把 `actuator` 加入 Nginx 的 `/api/v1/` 或静态代理。示例目标配置（放在相应 profile，且由环境开关控制）：

```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,prometheus
  endpoint:
    health:
      show-details: never
```

3. 定义 6 个核心指标（均为目标契约，数值必须真实采集）：

| 指标名 | 类型 | 低基数 Tag | 含义 / 采集点 |
|---|---|---|---|
| `xyzw_task_queue_pending` | Gauge | 无 | `scheduled_task_runs` 中 `PENDING` 数量；由短周期查询或有界内存快照提供，查询失败时保留上一成功值并告警（无成功值时置 NaN），不把查询失败伪装成 0 |
| `xyzw_game_sessions_active` | Gauge | 无 | 当前 worker 内活跃游戏 WSS 会话数（`GameSessionManager` / `RunSessionScope`） |
| `xyzw_game_command_duration_seconds` | Timer | `command`、`outcome` | 游戏命令耗时；`outcome` 仅允许 `success`、`business_error`、`uncertain`、`transport_error` 等固定值 |
| `xyzw_game_command_errors_total` | Counter | `command`、`error_code` | 命令失败计数；`error_code` 仅允许已知有限集合，未知统一为 `other` |
| `xyzw_task_step_unknown_total` | Counter | `action`（仅 19 个预设或 `other`） | 步骤落 `UNKNOWN` 的累计数 |
| `xyzw_refresh_replay_total` | Counter | `result`（仅 `detected`/`rejected`） | Refresh Token 重放检测计数，复用现有认证异常事件 |

4. **禁止高基数/敏感 Tag**：不得把 `tokenId`、`userId`、`accountName`、`maskedHint`、Webhook URL、原始异常文本、完整命令参数或任意用户输入作为 Tag；不得为每个账号生成独立指标名。
5. 指标命名与单位采用 Micrometer/OpenMetrics 规范；端点目标为内网 `GET /actuator/prometheus`。指标抓取失败时不得影响 API/Worker 主链路，也不得把指标错误写入含凭据的业务日志。
6. Nginx 保持原有 404 规则；需要抓取时，将 Prometheus 容器或运维主机临时接入 `xyzw-internal` 网络，或使用受限本地端口转发，不向公网开放。

**验收示例（目标实施后执行）：**

```powershell
# 仅在内网监控侧或本地端口转发后执行；不是外网入口
curl.exe -sS http://127.0.0.1:8080/actuator/prometheus
```

检查输出包含上述指标名，且不包含 `tokenId=`、`userId=`、`accountName=`、`authorization`、`credential` 等标签。

### 4.2 任务异常与凭据失效 Webhook 通知

**目标范围：** 用户级通知配置，支持企微（WeCom）、钉钉（DingTalk）、Bark、通用 Webhook。通知是主动提醒，不是凭据传输通道。

**数据与 API 目标：**

- 新增 `notification_endpoints` 表（或等价持久化模型）：`id UUID`、`user_id UUID`、`kind`（固定枚举）、`name`、`endpoint_ciphertext BYTEA`、`enabled`、`created_at`、`updated_at`；Webhook URL 视作秘密并用服务端 AES-GCM 加密保存，列表接口只返回脱敏后的类型与主机/尾号，不回显完整 URL。
- 用户只能 CRUD 自己的配置；管理端不可读取明文 URL。接口响应、审计和日志不得打印 URL query、path secret、Token。
- 最小 API 契约：`GET/POST/PUT/DELETE /api/v1/notification-endpoints`（名称、类型、URL 输入、启停）；实际 URL 只在创建/更新请求中一次性进入后端校验与加密。

**SSRF 与安全校验：**

- 仅允许 `https://`（本机联调专用 profile 可显式允许受控本地 HTTP，但生产默认拒绝）。
- 校验 URL 主机必须解析为公网地址；拒绝 `localhost`、回环、私网、链路本地、组播、未指定地址、云元数据地址（如 `169.254.169.254`）、IPv6 等价范围及带凭据的 URL。
- 每次投递重新解析并绑定校验后的地址，禁止不经校验跟随重定向；超时默认 5 秒；禁止把内网/系统文件 URL 作为 Webhook。
- 对企微、钉钉、Bark 只做模板适配；通用 Webhook 使用受控 JSON 模板，不执行用户提供的任意代码。

**事件触发与去重：**

- 触发事件：Run `FAILED`、步骤 `UNKNOWN`、Token `EXPIRED`。
- 采用事务内事件/outbox 或等价可靠队列，保证事务提交后才投递；`event_key` 使用 `runId/stepNo` 或 `tokenId + expiredAt` 等稳定值，按 `(endpoint_id, event_key)` 去重，避免 API 重试或 Worker 重跑造成重复通知。
- 失败退避：首次失败后在 `1m`、`5m`、`15m`、`60m`、`180m` 重试，最多 5 次；`2xx` 成功，`429`/`5xx` 可重试，其他 `4xx` 记录失败并停止该事件的重试；所有重试只影响通知，不影响 Run 状态和 `UNKNOWN` 保护。

**脱敏通知正文（通用 Webhook 示例，目标契约）：**

```json
{
  "event": "TASK_RUN_FAILED",
  "occurredAt": "2026-12-19T08:00:00Z",
  "runId": "c2c63a5c-6dd0-4d9a-b231-67a5f7f7f111",
  "templateKind": "daily_routine",
  "stepNo": 1,
  "stepName": "daily_routine",
  "status": "FAILED",
  "stepStatus": "UNKNOWN",
  "errorCode": "GAME_SESSION_EXPIRED",
  "accountRef": "acct_7f3c9a2d",
  "consolePath": "/tasks/runs/c2c63a5c-6dd0-4d9a-b231-67a5f7f7f111"
}
```

- `accountRef` 只能是不可逆的短引用（例如对内部 ID 做 HMAC 后截断），不是 `tokenId` 明文，也不是账号名、掩码凭据或 `?p=`。
- 企微/钉钉/Bark 适配器只能重组该脱敏字段；不得加入 `accountName`、`maskedHint`、原始响应、异常堆栈或完整 URL。

### 4.3 历史运行记录与日志保留治理

**当前事实：** `scheduled_task_runs` 通过 `ON DELETE CASCADE` 关联 `task_run_steps` 与 `task_logs`（见 `V6__task_domain.sql`）；`audit_logs` 独立保存（见 `V5__audit_logs.sql`）。当前没有自动清理任务。

**目标策略：**

- 默认保留：Run 及其级联 Step/Log `30` 天；AuditLog `180` 天。只删除终态 Run（`SUCCEEDED/FAILED/TIMEOUT/CANCELED` 且 `finished_at < cutoff`），永不删除 `PENDING/RUNNING` 或未完成记录。
- 每次批量删除后短暂间隔，避免长锁表；清理失败只记录告警并重试，不阻塞 Worker 队列执行。
- 多个 Worker 通过 PostgreSQL advisory lock 或同一 Redis leader lock 选出一个清理执行者；不允许每个副本同时扫表。
- 可配置环境变量（目标实现）：

```powershell
XYZW_RETENTION_ENABLED=false
XYZW_RETENTION_RUN_DAYS=30
XYZW_RETENTION_AUDIT_DAYS=180
XYZW_RETENTION_BATCH_SIZE=1000
XYZW_RETENTION_PAUSE_MS=100
```

**分批清理 SQL 示例（目标实现后由后台任务参数化执行，不要直接在生产手改常量）：**

```sql
DELETE FROM scheduled_task_runs
WHERE id IN (
  SELECT id
  FROM scheduled_task_runs
  WHERE status IN ('SUCCEEDED', 'FAILED', 'TIMEOUT', 'CANCELED')
    AND finished_at < now() - interval '30 days'
  ORDER BY finished_at, id
  LIMIT 1000
);

DELETE FROM audit_logs
WHERE id IN (
  SELECT id
  FROM audit_logs
  WHERE created_at < now() - interval '180 days'
  ORDER BY created_at, id
  LIMIT 1000
);
```

- 上述 Run 删除会由外键级联删除 `task_run_steps` 与 `task_logs`；验收要证明确实一并清理，且其他用户/仍在运行的数据不删除。
- 生产大表上线前先评估 `scheduled_task_runs(finished_at, id)` 与 `audit_logs(created_at, id)` 的索引；需要无阻塞建索引时使用 `CREATE INDEX CONCURRENTLY` 的运维窗口，不把长锁建索引塞进应用启动。
- 验收：测试数据跨保留边界并按批处理；`PENDING/RUNNING` 永不被删；清理次数、最老/最新时间与错误可观测；先 dry-run 记录删除候选数量。

### 4.4 控制台工作台、管理端与遗留清理

1. **DashboardPage：**
   - 当前展示 Token 活跃数/总数、账号分组数、任务模板数、启用中定时计划数/总数、快捷入口与安全基线，没有最近 Run 状态、`UNKNOWN` 与 `EXPIRED` 集中提醒。
   - 目标增加聚合 API（如 `GET /api/v1/dashboard/overview`，只返回当前用户）；默认返回：Token 按状态计数、计划启用数、最近 24 小时 Run 状态分布、最近 7 天趋势、最近 8 条 Run 摘要、未解决 `UNKNOWN` 步骤数、`EXPIRED` Token 数。
   - 页面展示「异常/待处理」区：`UNKNOWN` Run 可跳 Run 详情；`EXPIRED` Token 可跳 Token 保险箱并打开微信扫码续期；不得在卡片中显示明文或掩码凭据全文。
   - 为新增聚合 API 同步更新 OpenAPI 与 `pnpm generate:api`。
2. **Token 一键探活（P2 可选）：** 如需落地，复用 `docs/08-PHASE7-GAME-EXECUTOR-PLAN.md` §5.3 方案 B：`POST /api/v1/game-tokens/{id}/connectivity-checks`，仅允许当前用户自己的 `ACTIVE` Token，后端排队仅由 Worker 执行的 `role_sync` Run，并返回 `runId`。必须定义隐藏/一次性 Run 的所有权、清理、OpenAPI 与生成类型，不可由 API 直接连 WSS。
3. **AdminUsersPage（P2）：** 目标增加只读 `GET /api/v1/admin/users?query=&page=&size=`（`ROLE_ADMIN` 保护），返回 `id`、`username`、`displayName`、`status`、`roles`、`createdAt` 等非秘密字段；支持按用户名/显示名过滤并分页，再保留现有按 UUID 踢人动作。禁止返回 password hash、Refresh Token、会话密钥或 Token 保险箱内容。
4. **死代码清理：** `frontend/src/components/common/ModulePlaceholderPage.tsx` 当前无实际路由使用；实施时确认无引用后删除，不得删除实际页面或改变路由。

---
## 5. P8-4：发布安全加固、密钥轮换与灰度放量

### 5.1 CI 门禁补强（契约漂移 + Compose + 安全扫描）

**当前事实：** `.github/workflows/` 已有 `backend-ci.yml`、`frontend-ci.yml`、`migration-tool-ci.yml`；它们尚未检查 OpenAPI 与 `api.gen.ts` 的一致性，也没有把 `compose.yaml` 纳入 CI。

**目标交付：**

1. 新增或扩展契约检查 job：
   - 后端增加契约快照测试（或独立脚本），导出本地 profile 的 `/v3/api-docs` 并与 `docs/api/openapi-v1.json` 比较；比较前做稳定排序，比较失败时输出差异摘要，不打印任何密钥。
   - 前端在契约文件或 `api.gen.ts` 变更时执行 `pnpm generate:api`，然后 `git diff --exit-code -- frontend/src/types/api.gen.ts`；失败说明「OpenAPI 改了但生成类型未提交」。
   - `pnpm generate:api` 当前脚本在临时目录固定 `typescript@5.9.3` 与 `openapi-typescript@7.13.0`，沿用该版本组合。
2. 编排检查 job：
   - `docker compose -f compose.dev.yaml config --quiet`
   - 准备非空占位 `.env` 或等价临时 env 文件后执行 `docker compose -f compose.yaml --env-file .env config --quiet`；CI 只做配置渲染，不启动生产依赖、不输出真实密钥。
3. P2 可选安全扫描：`gitleaks`（提交/PR diff 与历史 secret）、`pnpm audit --prod`（告警可记录，不因上游无修复项阻断发布）、Trivy 镜像扫描（镜像构建后扫描）。扫描结果写入 G8 验收记录，不能把扫描器命令输出中的秘密落盘。
4. CI 失败必须阻断合并；不得通过跳过检查、把已知泄漏写进 allowlist 或删除测试来“变绿”。

### 5.2 `TokenCipher` 主密钥多版本轮换机制（P2）

**当前代码事实：**

- `TokenCipher` 只有单个 `XYZW_TOKEN_MASTER_KEY`（`xyzw.token.master-key`），AES-256-GCM，AAD 固定为 `userId:tokenId:fieldName`。
- 现有 v1 信封：`0x01 || nonce(12B) || ciphertext || tag(16B)`，`FORMAT_VERSION = 0x01`；解密时只接受 v1 和当前单密钥。

**目标信封与配置：**

| 版本 | 信封布局 | 读取 | 写入 |
|---|---|---|---|
| v1（兼容存量） | `0x01 \|\| nonce(12B) \|\| ct \|\| tag(16B)` | 使用 `XYZW_TOKEN_MASTER_KEY` 解密 | 灰度期不再新增 v1，只保留兼容读取 |
| v2（目标） | `0x02 \|\| keyIdLen(1B) \|\| keyId(UTF-8) \|\| nonce(12B) \|\| ct \|\| tag(16B)` | 按 `keyId` 从 Ring 取 32 字节密钥；未知 `keyId` 必须 `TokenDecryptionException` | 新写入始终使用 `activeKeyId` |

目标配置示例（**值仅为占位，不是可直接上线的密钥**）：

```powershell
XYZW_TOKEN_MASTER_KEY=<旧 v1 主密钥，保留用于兼容读取>
XYZW_TOKEN_KEY_RING={"activeKeyId":"k2026-12","keys":{"k2026-12":"<BASE64_32_BYTE_NEW_KEY>","k2026-09":"<BASE64_32_BYTE_OLD_KEY>"}}
```

- v2 的 AAD 仍为 `userId:tokenId:fieldName`；keyId 不进入明文日志或前端响应。
- `TokenCipher` 构造时校验所有 Key Ring 值的 Base64 长度恰好 32 字节、keyId 长度受限且 activeKeyId 存在；配置错误阻止启动。
- 轮换流程分三阶段：
  1. 部署支持 v1+v2 的代码，保留旧 `XYZW_TOKEN_MASTER_KEY`，配置新 activeKeyId+旧密钥；
  2. 运行离线/在线受控重加密（目标实现为受审计的一次性运维任务，先 dry-run、再按页/批次重写；逐行用旧密钥解密、用新密钥重加密并确认可回读；绝不打印明文）；重加密期间 Worker 暂停，或仅在确认原子更新且可回滚时在线运行；
  3. 验证 v1 计数为 0、抽样解密和 `reveal` 正常后，才从 Key Ring 移除旧密钥并下线旧 `XYZW_TOKEN_MASTER_KEY`。旧密钥与备份的销毁需另行记录。
- 任何未知 keyId、损坏信封或解密失败都不能回落为「明文当密文」或静默新建 Token；必须失败并记录固定错误码。

**测试要求：** v1 读取、v2 写入/读取、多 keyId 选择、未知 keyId、短/长密钥拒绝、AAD 篡改、重加密幂等与回滚；测试日志与异常不包含密钥、明文或凭据。

### 5.3 本地环境收尾与生产 Stage 0～3 上线衔接

1. **原生 Windows Redis 收尾：** `compose.dev.yaml` 已把 Redis 容器映射到 `16379`，`application-local.yml` 默认连接 `16379`；本机原生 `Redis` 服务可能仍为 `Running / Automatic`。由管理员按 `docs/ops/2026-12-16-redis-windows-service.md` 执行：

```powershell
Stop-Service -Name Redis -Force
Set-Service -Name Redis -StartupType Manual
Get-Service Redis
```

完成后把 `Status = Stopped`、`StartType = Manual` 输出回填该记录；本地后端继续使用 Docker Redis `16379`。

2. **Stage 0～3 准入：** 先通过 G8 的 P8-1/P8-2/P8-3 必做项与 P8-4 CI 门禁，再按 `docs/ops/CANARY-AND-ROLLBACK.md` 执行：
   - Stage 0：仅运维/测试账号、手动 Run 与少量计划，观察 24 小时；
   - Stage 1：10% 白名单用户，确保旧系统写操作已冻结；
   - Stage 2：50% 用户，分批迁移、核对队列积压与回滚阈值；
   - Stage 3：100% 切换，保留只读回滚窗口 7 天。
3. 多 Worker 副本切换必须满足：P8-1.1 Cron 时区、P8-1.3 同账号锁、P8-1.4 过期续期、P8-3 清理 leader 锁与 P8-4 观测均已上线；否则 `XYZW_WORKER_REPLICAS` 保持 1。
4. 回滚只先停 `worker`、备份现场、再切回旧链路；不得让新旧系统同时调度同一批游戏 Token。

---

## 6. 测试矩阵与 G8 验收门禁

### 6.1 自动化测试矩阵

| 范围 | 必测场景 | 最低证据 |
|---|---|---|
| Cron 时区 | `Asia/Shanghai` / `UTC`、跨日、补生成上限、非法时区、暂停/启用预览 | 后端单测 + Testcontainers 集成 + 前端单测/E2E |
| Compose/配置 | `XYZW_GAME_*`、`XYZW_WORKER_CRON_ZONE` 透传；空值/非法值拒绝；镜像不重打即可调参 | 配置绑定单测、Compose config、文档对照 |
| 同账号锁 | 双 Worker 同 `tokenId`、锁等待取消、TTL 续期、错误 owner 删除、Redis 故障 fail-closed、结果 `UNKNOWN` 不重发 | Testcontainers Redis 集成 + 并发测试 |
| 过期与续期 | 200760/致命关闭写回 EXPIRED、幂等审计、二维码绑定原 Token、分组/计划保留、REVOKED 拒绝、并发确认 | Testcontainers PostgreSQL/Redis + Mock 网关 + 前端 E2E |
| 指标 | 6 个核心指标采集、低基数 Tag、无敏感 Tag、Nginx `/actuator` 仍 404、抓取失败不阻断业务 | 集成测试 + Prometheus 文本断言 |
| Webhook | URL 加密、SSRF 私网/重定向拒绝、超时/退避/去重、企微/钉钉/Bark/通用模板、脱敏正文 | 单测 + Mock HTTP 服务 + 审计/日志扫描 |
| 保留治理 | Run 级联 Step/Log、按期限分批、终态过滤、advisory/leader 锁、dry-run、无跨用户删除 | Testcontainers PostgreSQL 集成 |
| 控制台 | EXPIRED 续期入口、Dashboard `UNKNOWN`/EXPIRED 提醒、计划时区/未来 3 次预览、可选探活/管理端只读列表 | Vitest + Playwright + Kettu 浏览器实际核验 |
| 真机动作 | B1～B4 全部 17 类动作；每批零泄露扫描 0；字段漂移登记 | `docs/ops/LIVE-GAME-DEBUG-GUIDE.md` 记录 + `docs/api/G8-VERIFICATION.md` |

### 6.2 G8 最低通过标准

| 门禁 | 必须满足 | 证据落点 |
|---|---|---|
| **G8-P8-1** | Cron 时区、`XYZW_GAME_*` 编排、跨 Worker 同账号锁、200760 过期写回与扫码原地续期全部实现并测试通过 | 后端/前端测试、Compose 校验、审计与锁测试 |
| **G8-P8-2** | 19 个预设中的剩余 17 类动作完成真机分批验证；所有写命令遵守 `UNKNOWN` 不重发；字段漂移有记录与处理 | 真机记录、批次报告、零泄露扫描 |
| **G8-P8-3** | 至少 6 个核心指标可抓取、Webhook 触发/重试/SSRF/脱敏测试通过、保留清理安全验证通过；Dashboard 展示 `UNKNOWN`/`EXPIRED` | 指标断言、Webhook 测试、清理集成测试、截图/浏览器记录 |
| **G8-P8-4** | OpenAPI 与生成类型同步门禁、Compose 检查通过；P2 项若未实现，须在 G8 记录中明确标为「顺延」且不影响上线阻断项 | CI 运行记录、G8 边界表 |
| **自动化全量** | 后端 `mvnw.cmd clean verify`、前端 `lint/typecheck/test/build`、Playwright E2E、迁移 `node --test`、本地与生产 Compose config 全绿 | 实际命令输出与版本 |
| **零泄露** | `task_logs`、`audit_logs`、SSE、异常、前端响应、Webhook、指标与本地/容器日志无凭据、`?p=`、`combUser`、完整密钥 | 自动化断言 + 第 6.3 节 SQL/日志扫描 |
| **文档与边界** | 所有相关文档同步；`docs/api/G8-VERIFICATION.md` 只在真实跑完后创建；不擅自 push/部署 | 文档 diff、执行记录 |

### 6.3 G8 可复制命令（实际执行后再在验收记录中写结果）

以下命令与仓库当前脚本/配置对应。G8 记录必须写明实际运行日期、环境、版本与结果，不能把计划当通过：

```powershell
# 从仓库根目录开始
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
docker compose -f compose.yaml --env-file .env config --quiet
```

接口或 OpenAPI 变更时，先导出已认证的本地契约，再生成前端类型（仅本地开发使用示例账号，生产不得使用；不要提交认证 Cookie）：

```powershell
# 从仓库根目录执行；需要已启动 local 后端，并已按环境替换本地管理员账号密码
$base = 'http://localhost:8080'
$csrf = Invoke-RestMethod -Uri "$base/api/v1/auth/csrf" -SessionVariable session
$token = ($session.Cookies.GetCookies([uri]$base) | Where-Object Name -eq 'XSRF-TOKEN').Value
$login = Invoke-RestMethod -Method Post -Uri "$base/api/v1/auth/login" -WebSession $session -Headers @{'X-XSRF-TOKEN' = $token} -ContentType 'application/json' -Body '{"username":"admin","password":"Admin123456"}'
Invoke-WebRequest -Uri "$base/v3/api-docs" -Headers @{Authorization = "Bearer $($login.data.accessToken)"} -OutFile '.\docs\api\openapi-v1.json'

cd frontend
pnpm generate:api
cd ..
```

导出后检查 `docs/api/openapi-v1.json` 的 `servers`、排序与 diff；同一提交中带上前端生成类型 `frontend/src/types/api.gen.ts`。

零泄露检查（使用本地测试环境时，按 `docs/ops/LIVE-GAME-DEBUG-GUIDE.md` 第 6.3 节的两条 PostgreSQL 查询与日志扫描执行；所有结果必须为 0 或无输出）。

> **G8 记录规则：** 新建 `docs/api/G8-VERIFICATION.md` 时采用「结论 → 测试证据 → 真机/边界 → 复现命令」结构。只要 P8-1 任一硬缺陷未修、真机 17 动作仍有未解释失败、存在凭据泄露或 `UNKNOWN` 自动重发，就不得写「G8 通过」。

---

## 7. 风险与优先级分层（MVP 上线必做 vs P2 增强）

### 7.1 P0 / P1 / P2 分层

| 优先级 | 范围 | 是否阻断上线/G8 |
|---|---|---|
| **P0** | P8-1 全部四项：Cron 时区、生产 `XYZW_GAME_*`、跨 Worker 同账号锁、过期写回与扫码原地续期 | 阻断；未完成前不扩 Worker、不扩流量 |
| **P1** | P8-2 全部 17 类动作真机分批验证；P8-3 基础指标、Webhook、保留清理、Dashboard 异常提醒与无引用占位组件清理；P8-4 OpenAPI/Compose CI 门禁 | 阻断 G8 与生产上线 |
| **P2** | `TokenCipher` KeyRing 轮换与重加密、Trivy/ArchUnit/gitleaks 等增强扫描、Token 一键探活、管理端用户只读列表 | 可按上线窗口顺延；必须在 G8 记录明确边界与后续负责人，不能悄悄删掉 |

### 7.2 主要风险与缓解

| 风险 | 影响 | 缓解 |
|---|---|---|
| 时区改错导致补生成/重复 Run | 计划漂移、重复执行 | `Clock`+显式 `ZoneId` 单测；唯一约束不变；定时验证 3 次预览 |
| 分布式锁续期/释放错误 | 同账号并发或误删锁 | 60s TTL + 20s 续期 + Lua compare-del + fail-closed + 双 Worker 测试 |
| 过期判断过宽 | 网络抖动误标 EXPIRED | 只在 200760 或命中致命原因时写回；非致命断连仍 UNKNOWN |
| 扫码续期破坏绑定 | 分组/计划丢失 | 只更新原 `tokenId` 行；测试保留分组/计划/角色；禁止 REVOKED 复活 |
| Webhook SSRF/泄密 | 内网探测、敏感信息外发 | URL 加密、公网解析、重定向禁止、超时、脱敏模板、审计掩码 |
| 历史清理误删 | 现场证据丢失/长锁 | 仅终态+到期、批次上限、leader 锁、dry-run、级联验证 |
| 真机字段漂移 | 误操作或重复领奖 | B1 只读先行；低额度；每批零泄露与字段表；`UNKNOWN` 立即停 |
| KeyRing 轮换失败 | 存量 Token 无法解密 | v1 兼容读取、先双读后切写、离线重加密、备份/回滚演练 |
| CI 漏检 | 契约/配置上线才发现漂移 | 契约快照、`pnpm generate:api` diff、Compose config 阻断合并 |

---

## 8. 文档维护约定

- 新增实现完成后，在 `docs/api/G8-VERIFICATION.md` 回填实际命令/数量/日期/边界；同步更新 `docs/07-NEXT-STEPS.md` 附录 A、`docs/00-README.md` 索引与有关运维手册。
- 文档中的「当前事实」以代码与 Git 基线为准；修改行为或默认值时，同一提交更新契约、示例与测试断言。
- 严禁提前把目标契约写成已完成；严禁在文档示例或测试夹具中放入真实 Token、真实 `combUser`、真实 Webhook URL 或生产密钥。

---

## 9. P8-1 执行记录（2026-12-20）

| 子项 | 实现与验证证据 | 当前边界 |
|---|---|---|
| P8-1.1 Cron 时区 | `TaskWorkerProperties.cronZone` / `Clock` 调度、`ScheduledTaskView.cronZone/nextRunTimes`、前端时区与未来 3 次/暂停配置预览；`TaskSchedulerTimeZoneTest` 4/4，前端四件套 + Playwright 7/7；ego lite 实际计划页显示 `Asia/Shanghai` 与 3 次预览 | Testcontainers PostgreSQL 时区集成用例已加入，当前机器无 Docker，待 CI/容器环境复跑 |
| P8-1.2 生产 `XYZW_GAME_*` | `application.yml`、`compose.yaml`、`.env.example` 透传；`GameSessionPropertiesTest` 4/4；两份 Compose config 通过；以 `XYZW_WORKER_CRON_ZONE=UTC` 启动后 ego lite 页面真实显示 `UTC` | 仍需在目标生产编排环境执行 `docker compose config` 与滚动重建验证 |
| P8-1.3 跨 Worker 同账号锁 | `RedisAccountLockService` + renew/release Lua + owner compare + TTL/续期/取消/fail-closed；单元测试 3/3；ego lite 实际创建 `role_sync` 计划并触发 Run，日志 `Run finished: SUCCEEDED` | 双 Worker Testcontainers 并发用例已加入，待容器环境实跑；多 Worker 仍保持 `1` |
| P8-1.4 过期写回与原地续期 | `TokenExpiryService`、200760/致命关闭写回、幂等 `TOKEN_EXPIRED` 审计、`targetTokenId` 续期保留绑定、审计 `TOKEN_CREDENTIAL_ROTATED`、前端过期行续期弹窗；后端定向单测 6/6，前端四件套 + Playwright 7/7；ego lite 实际在 `/tokens` 打开续期弹窗并显示真实二维码 | 真实微信扫码轮换需人工扫码；200760 与致命关闭的 PostgreSQL/Redis 集成用例已加入，普通超时/断连 UNKNOWN 回归保留，待容器环境复跑 |

**G8 状态：未通过，未创建 `docs/api/G8-VERIFICATION.md`。** P8-2 真机 17 动作、P8-3 可观测/Webhook/保留治理、P8-4 CI/KeyRing 仍按本计划后续推进。

---

## 10. P8-2 执行记录（2026-12-20）

### 10.1 B1 只读日常基线

**官方配置地址纠正（真实页面发现）：**
- 原实现请求 `https://xxz-xyzw-res.hortorgames.com/data/{version}/config.json`，真实返回 `404`（HTML），日志停在 `官方任务配置读取失败 status=404，停止日常补差`，未产生任何游戏写命令。
- 核对官方客户端资源加载逻辑后确认真实发布形态为 Cocos 2.4 资源包：
  1. 固定清单 `https://xxz-xyzw-res.hortorgames.com/remote/config/config.{bundleVersion}.json`；
  2. 从清单 `paths`/`uuids`/`versions.import` 解析 `config` 资源（压缩 uuid 按 Cocos 字母表还原为 36 位 uuid，读取 import 版本；兼容 `packs` 打包形态）；
  3. 固定前缀下载 `https://xxz-xyzw-res.hortorgames.com/remote/config/import/{uuid前2位}/{uuid}.{importVersion}.json`；
  4. 流式抽取 `DailyTaskConf`/`DayLimitConf`/`WeekLimitConf`/`ConstantConf`，不把 11MB 级资源整体缓存或输出到日志。
- 实现仍固定官方域名与 `/remote/config/` 前缀，只接受受校验的资源标识拼接路径，不接受响应中的任意下载地址；默认响应体上限 64MB、超时 30s。

**实现与测试：**
- `HttpOfficialConfigFetcher` 清单 + 资源两段式拉取、uuid 解码、import 版本校验、pack 支持与流式字段抽取；`OfficialConfigCacheTest` 6/6（包含重定向路径校验、404、超限、非法清单/非法资源标识、pack 路径）。
- 真实 CDN 冒烟抓取：`version=2bc549c405`，解析 `tasks=10 dailyRewards=5 weeklyRewards=5 hangUpMs=5000`，耗时约 1.1s。

**ego lite 真实页面验证：**
- 计划 `bcbc365d-d6e7-424c-8994-79f841dde7c9`（模板 `P8-B1-只读日常基线`，`daily_routine` 全写开关关闭，目标 Token `核桃-0-94087470`），在 `/tasks/schedules` 手动触发生成 Run `cd1f2967-a1b0-4b44-bf40-48a44f107bc9`。
- 页面结果：Run `成功`，步骤 `daily_routine` `SUCCEEDED`，9 条日志：
  - `官方任务配置版本 version=2bc549c405`
  - `官方任务配置就绪 version=2bc549c405 tasks=10`
  - `角色同步成功 name=核桃 lv=6000 power=9719857190`
  - `服务端日常状态 dailyTime=1797696000 tasks=10 pending=1 claimable=0 claimed=9`
  - `WARN ... 官方配置包含未处理的日常条件 1，跳过该条件且不猜测动作`
  - `Step 1 (daily_routine) succeeded: game_action=daily_routine accounts=1/1`
  - `Run finished: SUCCEEDED`
- 写入核验：`task_logs` 中该 Run 没有 `system_mysharecallback`/`task_claim*`/`system_buygold`/`black_market`/`open_box`/战斗/签到类日志；`game_tokens` 目标 Token 仍为 `ACTIVE`。
- 零泄露核验：`task_logs` 与 `audit_logs` 敏感模式计数均为 `0`；仅有的 `wss://` 日志不带 query。

**边界：** B2～B4 会写入真实游戏数据，需用户明确同意后再执行；本轮未执行 B2～B4。G8 仍未通过，未创建 `docs/api/G8-VERIFICATION.md`。
