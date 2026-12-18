# Phase 7（第二批）实施与契约：游戏业务执行器、可视化任务配置与真机联调准备

| 项目 | 内容 |
|---|---|
| 文档性质 | Phase 7 专项实施计划与目标契约（P7-2A、P7-2B、P7-2C 已实现；P7-2D 真机联调待实施；不替代 G7 验收记录） |
| 文档版本 | v1.3（P7-2A、P7-2B、P7-2C 已落地，P7-2D 真机联调与 G7 验收待执行） |
| 编写日期 | 2026-12-18 |
| 编写基线 | `10b8d99`（分支 `kettu/xyzwhelperv2-phase-7`，基于 `main` `0c51d55`；Phase 0～6 / G0～G6 已通过） |
| 主要读者 | 后端开发、前端开发、AI 协作会话、测试联调者、项目评审者 |
| 硬性红线索引 | 第 1.1 节（微信扫码、凭据零泄露、UNKNOWN 不重发、服务端状态、不擅自推送） |
| G7 门禁目标 | 第 6.3 节；代码与全量门禁实跑前不生成 `docs/api/G7-VERIFICATION.md` |
| 使用方法 | 先看第 1～2 节确认边界；实现时按第 3～5 节契约与示例逐项落地；测试与验收按第 6 节执行；安全核对按第 7 节执行 |
| 边界 | P7-2A 核心日常闭环、P7-2B 9 类批量动作与 P7-2C 前端可视化观测已落地；P7-2D 真实游戏服测试号首测尚未执行；`docs/api/G7-VERIFICATION.md` 只能在真机联调完成并实跑全量门禁后生成 |
| 旧版参考（只读） | `src/utils/dailyTaskRunner.js`、`dailyTaskState.js`、`presetTeamInfo.js`、`src/utils/batch/tasksTower.js`、`tasksItem.js`、`tasksStore.js`、`tasksDungeon.js`、`tasksCampChallenge.js`、`tasksLegacy.js`、`blackMarketConfig.js` |

> **重要：** 第 3 节 P7-2A 核心日常闭环、第 4 节 P7-2B 9 类批量动作与第 5 节 P7-2C 前端可视化观测（5.1/5.2；5.3 Token 探活按可选未增 REST 契约）已落地并通过自动化与浏览器核验；G7 仍需完成真实游戏服测试号首测（`role_sync` 与 `hang_up_claim`），未实测前不生成 `docs/api/G7-VERIFICATION.md`。

---

## 1. 背景、目标与 5 条硬性红线

Phase 7 分为两批：

| 批次 | 状态 | 范围 |
|---|---|---|
| 第一批（`10b8d99`） | 已落地 | 真实游戏 WebSocket 会话层、凭据解析与 SSRF 白名单、10 类基础预设、通用 `game`/`game_cmd` 单命令、嵌入式 RFC 6455 测试、模板一键预设入口 |
| 第二批（本文） | P7-2A、P7-2B、P7-2C 已落地；待 P7-2D 真机首测 | 服务端状态驱动的日常闭环、阵容自动切换与恢复、竞技场/军团与每日 BOSS（P7-2A 已完成）；9 类高频批量专项动作（P7-2B 已完成）；模板表单化配置与 Run 日志筛选（P7-2C 已完成）；真机联调与 G7 验证（待执行） |

第二批完成后的用户目标：在 Task 模板中选择业务预设即可按服务器真实快照补差；多账号批量执行可观测、可取消、可排障；凭据只经保险箱在 Worker 内存中使用；任何结果不确定的写命令都不会被自动重发。

### 1.1 五条硬性红线

| # | 红线 | 可核查约束 |
|---|---|---|
| 1 | **Token 唯一获取途径是微信扫码** | 新增用户入口只能走 `POST /api/v1/game-tokens/wechat-qr/sessions` 系列；不得在 `TokensPage` 增加手动粘贴、URL 导入、手机号验证码或 BIN 文件导入；不得增加 `/api/hortor-ucenter`。`docs/migration/README.md` 中的受控迁移接口不是用户新增 Token 的入口 |
| 2 | **凭据零泄露** | 凭据仅由 `TokenCipher` 解密到 `GameSessionManager` 内存；日志、SSE、异常、审计 `detail`、前端响应、前端 URL 中不得出现明文凭据、`?p=...` 或完整密钥。内部游戏 WSS URI 只在 `GameSessionManager` 内存中构造，日志中的连接地址必须是 `maskedEndpoint` |
| 3 | **副作用不盲目重试** | 命令报文写入 WebSocket 后若超时或断连，抛 `GameCommandUncertainException`；Worker 必须落步骤 `UNKNOWN`、Run `FAILED` 并停止，绝不自动重发；只有服务端明确拒绝的非副作用/idempotent 错误码才允许按契约跳过或恢复 |
| 4 | **服务端状态是真相源** | 日常补差、挂机加钟、BOSS 次数、任务领奖、爬塔/黑市/兑换码等都先从 `role_getroleinfo` 或对应查询命令读取当前状态；不得用本地完成缓存或个人设备时间推断写操作；仅缓存不可变官方 `config.json` 配置 |
| 5 | **不擅自推送** | 只在当前分支增量开发与提交；未明确要求前不执行 `git push`、不切换分支、不改旧仓库 |

### 1.2 本批不做的事

- 不部署上线；不把目标生产机流量切到 v2。
- 不恢复 GameFrame 兼容岛；该事项仍按 `docs/adr/0005-gameframe-island-deferral.md` 条件触发。
- 不修改旧仓库 `C:\TSCode\My\Refactoring\xyzw-helper`；它只作为协议语义参考。
- 不在文档阶段修改 `docs/api/openapi-v1.json`；只有实际 REST 契约变更时才重新导出。

---

## 2. 第一批已落地基线（`10b8d99`）

### 2.1 实时会话层

核心文件位于 `backend/app/src/main/java/com/xyzw/helper/integration/game/`：

| 组件 | 当前行为 |
|---|---|
| `GameCredentialParser` | 解析解密后的 JSON（`token`/`gameToken`、可选 `wsUrl`）、Base64/Data URL 包装 JSON 或纯 Token（长度 ≥ 10）；自定义 `wsUrl` 只允许 `ws`/`wss` 且 host 等于默认 base host 或命中 `xyzw.game.allowed-ws-hosts`；`maskedEndpoint` 仅保留 scheme、host、port、path，丢弃查询串 |
| `GameErrorCodes` | 内置常见错误码中文描述；默认幂等跳过集合 `{12000116, 2300190, 3500020, 400190, 1000020, 700020, 12400000}`；`200760` 为会话致命码；关闭原因含 token/expired/kick/replaced/conflict/登录/过期时按致命关闭处理 |
| `JdkWebSocketGameSession` | 基于 JDK 21 `HttpClient.WebSocket`；二进制分片重组；业务 `wireSeq` 从 1 严格递增；服务端 `ack` 单调不回退；心跳 `_sys/ack` `seq=0` 与业务命令共用 `sendLock`；响应按 `resp` 序号或响应命令别名匹配；响应 `time` 更新 `serverTime()`；写后超时/断连抛 `GameCommandUncertainException` |
| `GameSessionManager` | 通过 `GameTokenMapper.findActiveOwnedById` 校验归属，经 `TokenCipher.decrypt` 在内存取得凭据；Worker 进程内 `Semaphore` 限制同时活跃的外部连接数；同一 Run 作用域按 Token 复用连接，`RunSessionScope` 结束时统一关闭并释放槽位 |
| `HangUpSlotCalculator` | 读取 `role.hangUp.checkTime` 与 `role.hangUp.helpFriend[]`，严格使用会话 `serverTime()` 与顺序消耗的 `helpTime` 计算 `active/remaining`；字段缺失、重复 `slot`、越界等直接报不可用，不猜 |
| `GameActionExecutor` / `StepPlanner` | 支持 10 类内置预设、通用 `game`/`game_cmd` 单命令、通用 `steps` 计划；`StepPlanner.MAX_STEPS = 50`、`MAX_REPEAT = 20`；`allowCodes`、`timeoutMs`、`repeat` 已可配置 |

### 2.2 `xyzw.game.*` 配置基线

`GameSessionProperties` 与 `application.yml` 的默认值：

| 配置 | 默认值 | 说明 |
|---|---|---|
| `xyzw.game.ws-base-url` | `wss://xxz-xyzw.hortorgames.com/agent` | 默认游戏接入点；环境变量 `XYZW_GAME_WS_BASE_URL` |
| `xyzw.game.allowed-ws-hosts` | `["xxz-xyzw.hortorgames.com"]` | 凭据自定义 `wsUrl` 的 host 白名单（默认 base host 也自动允许） |
| `xyzw.game.connect-timeout` | `10s` | 建立 WebSocket 超时 |
| `xyzw.game.command-timeout` | `8s` | 单条命令默认等待响应超时；步骤 `timeoutMs` 可覆盖 |
| `xyzw.game.heartbeat-initial-delay` | `3s` | 首次心跳延迟 |
| `xyzw.game.heartbeat-interval` | `5s` | 心跳周期 |
| `xyzw.game.command-delay` | `500ms` | 同一账号命令间隔；等待通过 `StepContext.sleep` 可被取消中断 |
| `xyzw.game.max-concurrent-sessions` | `2` | 全局同时活跃连接数；环境变量 `XYZW_GAME_MAX_SESSIONS` |

### 2.3 `StepPlanner` 与既有 10 类预设

`StepPlanner.plan` 的两种入口：

1. `config.steps` 是非空数组：逐项生成步骤；`type` 可取 `mock` / `sleep` / `protocol` / `game` / `game_cmd` / `game_action`；`action` 存在且未写 `type` 时按 `game_action` 处理；`repeat` 必须为 `1..20`，步骤数最多 `50`。
2. 无 `steps`：若模板 `kind` 命中 `PRESET_GAME_ACTIONS`，自动生成一个同名 `game_action` 步骤，并把整个 config 作为参数；否则继续生成 `mock` 步骤，保持旧模板的离线测试兼容。

当前 `PRESET_GAME_ACTIONS` 共 10 项：

| 预设 `kind` | 当前命令/行为 |
|---|---|
| `role_sync` | `role_getroleinfo`，日志输出脱敏后的角色名/等级/战力摘要 |
| `game_sign_in` | `system_signinreward` → `legion_signin` |
| `club_sign_in` | `legion_signin`（`2300190` / `2300070` 跳过） |
| `hang_up_claim` | `system_claimhangupreward` → 读取服务端槽位 → 按剩余槽位最多 4 次 `system_mysharecallback {isSkipShareCard:true,type:2}` → 再读 `role_getroleinfo` 验证 |
| `open_box` | `item_openbox {itemId: 2001..2004, number: 1..1000}` |
| `daily_routine` | **第一批的有限闭环**：角色同步、分享、好友金币、点金、免费招募、挂机、盐罐、可选开箱、黑市、珍宝阁、俱乐部签到、邮件；尚未读取官方日常配置/进度，也尚未竞技场/BOSS/阵容恢复 |
| `black_market` | `store_purchase`（`1300050` / `3300050` 跳过） |
| `claim_mail` | `mail_claimallattachment`（`3500020` 跳过） |
| `bottle_claim` | `bottlehelper_stop` → `bottlehelper_start` → `bottlehelper_claim` |
| `collection_free` | `collection_claimfreereward`（`12000116` / `3500020` 跳过） |

> `daily_routine` 已在 P7-2A 升级为第 3 节定义的「服务端快照驱动补差」，并保留上述布尔开关的向后兼容；上表的「第一批有限闭环」用于说明 10b8d99 历史基线。

### 2.4 第一批验证与已知漂移

- 基线记录：后端 `173/173`（`game-protocol` + `app`）、前端单测 `40/40`、E2E `15/15`、迁移工具 `3/3`。这些数字来自 `10b8d99` 的执行记录，本文件不把第二批计划扩写成已通过。
- 第一批基线时 `GameSessionAndWorkerIntegrationTest` 有 3 个用例；P7-2A 扩展为 19 个，P7-2B 再扩展为 45 个，新增核心日常闭环、9 类批量动作、阵容恢复（成功/失败/取消/UNKNOWN/恢复失败）、官方配置与领奖、竞技场/BOSS、宝库/营地及日志/审计零泄露覆盖。
- 当前 `GameCredentialParserAndHangUpTest` 3 个用例覆盖：JSON/Base64/纯 Token 解析与脱敏、SSRF 白名单、基于服务端时间的挂机槽位计算。
- 第二批要修复的已登记漂移：
  1. ~~`frontend/src/pages/tasks/RunDetailPage.tsx` 仍硬编码「每 2 秒轮询」，而 `useRunLogs.ts` 已经是 SSE 优先、失败降级轮询~~（P7-2C 已解决）；
  2. ~~`frontend/src/utils/taskHelpers.ts` 的 `GAME_TASK_PRESETS` 只有 7 项，缺少后端已有的 `club_sign_in`、`bottle_claim`、`collection_free`~~（P7-2C 已补齐全部 19 项）；
  3. ~~`daily_routine` 尚未接入 `system_getdatabundlever` / `role.dailyTask` / 阵容 / 竞技场 / BOSS~~（P7-2A 已解决）。

---

## 3. 第二批第一步：核心日常闭环设计（P7-2A 已实现，高优先级）

```mermaid
sequenceDiagram
    participant W as Java Worker
    participant S as GameSessionManager / GameSession
    participant G as 游戏服务器
    participant C as 官方配置 CDN

    W->>S: system_getdatabundlever
    S->>G: 发送查询
    G-->>S: dataBundleVer
    S-->>W: 版本号
    W->>C: GET /data/{version}/config.json
    C-->>W: 不可变配置（仅配置缓存）
    W->>S: role_getroleinfo
    S->>G: 读取最新角色快照
    G-->>S: role（dailyTask/statistics/statisticsTime/hangUp/tower/items）
    S-->>W: 最新快照
    W->>S: presetteam_getinfo
    S->>G: 查询当前阵容
    G-->>S: 阵容结构
    alt 需要切换阵容
        W->>S: presetteam_saveteam(target)
        S->>G: 切换
        Note over W,S: finally 中恢复 originalTeamId（取消/失败也要尝试）
        W->>S: presetteam_saveteam(original)
    end
    W->>S: arena / BOSS / 日常动作
    S->>G: 写命令
    W->>S: role_getroleinfo 刷新完成状态
    W->>S: task_claimdailypoint / task_claimdailyreward / task_claimweekreward
```

### 3.1 阵容解析、切换与安全恢复

#### 3.1.1 `presetteam_getinfo` 归一化

旧仓库 `src/utils/presetTeamInfo.js` 已证明服务端存在多种嵌套形态；Java 实现必须使用同样的宽容解析，不得直接写 `presetTeamInfo.useTeamId`。

已知响应体形态（示例）：

```json
[
  { "presetTeamInfo": { "useTeamId": 1, "presetTeamInfo": { "1": { "teamId": 1 } } } },
  { "presetTeamInfo": { "presetTeamInfo": { "useTeamId": 1, "1": { "teamId": 1 } } } },
  { "useTeamId": 1, "presetTeamInfo": { "1": { "teamId": 1 } } },
  { "presetTeamInfo": { "useTeamId": "2", "presetTeamInfo": { "2": { "teamId": 2 } } } }
]
```

归一化输出：

```json
{
  "useTeamId": 1,
  "teams": { "1": { "teamId": 1 } }
}
```

解析规则：

- 先剥离 ProtoMsg 的 `rawData` / `_rawData` 包装（最多 8 层），再在根对象上做 BFS。
- 当前阵容键名忽略大小写和 `_`、`-`、空格，接受 `useTeamId`、`usedTeamId`、`currentTeamId`、`selectedTeamId` 等可选前缀形式；值只接受正整数数字或纯数字字符串。
- 找不到或值非法时返回 `useTeamId = null`，这是「服务器没给出」而不是致命错误。
- 当前阵容解析不做本地缓存回退：先重试一次 `presetteam_getinfo`；仍为空则记录 WARN 并跳过需要切阵容的子流程，绝不用旧缓存覆盖真实阵容。

#### 3.1.2 切换与 `try / finally` 恢复

适用于需要持久切换阵容的动作：`daily_routine` 的竞技场/BOSS、`climb_tower`、`climb_weird_tower`。营地挑战通过 `club_attack.teamSetParams` 携带本场阵容，不持久切换。

流程：

1. 发送 `presetteam_getinfo {}`，归一化得到 `originalTeamId`。
2. 校验目标 `formationId` 为 `1..6`；若 `originalTeamId == target`，不需要切换。
3. 若无法确定 `originalTeamId`，跳过本动作的切阵容子流程并记录 WARN；不要把未知当作 1。
4. 在发送 `presetteam_saveteam {teamId: target}` **之前**把 `formationTouched` 置为 `true`，因为超时不一定代表命令没生效。
5. `try` 中执行竞技场/BOSS/爬塔命令；`finally` 中无论成功、业务失败还是取消，都尝试发送 `presetteam_saveteam {teamId: originalTeamId}` 恢复。
6. 恢复阶段不再调用 `StepContext.checkActive()` 提前退出；它只发送一次恢复命令并记录结果。若恢复命令显式失败，记录 `formationRestore=failed` 的 WARN；若恢复命令写后超时，记录 `UNKNOWN`，禁止重发。
7. 若恢复失败或未知，主步骤不得被标记为 `SUCCEEDED`；如果原操作已失败/取消，保留原终态，并在 checkpoint/日志中保留恢复状态。

> 这是对旧版只依赖浏览器连接、且可能因中断跳过恢复路径的加固。`presetteam_saveteam` 的目标是幂等的「设置到原阵容」，但在结果 `UNKNOWN` 时仍不得自动再次发送。

### 3.2 官方配置缓存与服务端日常补差

#### 3.2.1 `system_getdatabundlever` 与不可变 `config.json`

1. 发送 `system_getdatabundlever {"isAudit": false}`，读取 `dataBundleVer`。
2. 版本号必须满足 `^[\w-]+$`；不合法、缺失或请求失败时停止日常补差，不使用旧版本配置继续写操作。
3. 仅从固定官方域名 `https://xxz-xyzw-res.hortorgames.com/data/{version}/config.json` 拉取；不把响应中的任意 URL 当下载地址。设置 30 秒超时并限制响应体上限，非 2xx 直接失败。
4. 按版本缓存**校验后的纯配置对象**（`DailyTaskConf`、`DayLimitConf`、`WeekLimitConf`、`ConstantConf` 等），同版本并发加载去重；版本切换时淘汰旧版本。**绝不缓存 `role`、任务进度、已领奖状态或账号结果。**
5. 校验失败则不缓存、不进入写操作。

配置字段示意（字段名来自旧仓库校验逻辑；数值以当前 `config.json` 为准）：

```json
{
  "DailyTaskConf": {
    "1": { "id": 101, "completeCondition": 2, "completeValue": 1 },
    "2": { "id": 102, "completeCondition": 6, "completeValue": 3 }
  },
  "DayLimitConf": {
    "1": { "id": 1, "limit": 20 }
  },
  "WeekLimitConf": {
    "1": { "id": 1, "limit": 60 }
  },
  "ConstantConf": {
    "stayRewardTime": 1800
  }
}
```

校验要求：

- `DailyTaskConf` 非空，`id`、`completeCondition`、`completeValue` 均为正整数，并且 `id` 与 `completeCondition` 各自不重复。
- `DayLimitConf` 与 `WeekLimitConf` 非空，`id` 为正整数且各自不重复；`limit` 为有限非负数。
- `ConstantConf.stayRewardTime` 若存在且为正数，转换为毫秒供挂机补领间隔使用；缺失时不自行猜测服务器冷却。

#### 3.2.2 用 `role.dailyTask` 解码剩余次数

必须从本轮新拉取的 `role_getroleinfo` 解码，不允许读取浏览器/本地完成缓存：

- `role.dailyTask.dailyTime` 必须为正数；`role.dailyTask.complete` 必须为对象；缺失或格式错误直接失败，不写任何游戏命令。
- `complete[completeCondition]` 缺失按 `0` 处理；`-1` 表示已领；大于等于 `completeValue` 表示已完成待领；其余整数表示未完成进度。

| `role.dailyTask.complete[条件]` | 状态 | 剩余次数 | 后续动作 |
|---|---|---|---|
| 缺失或 `0` | `pending` | `completeValue` | 按业务处理器补差 |
| `0 < v < completeValue` | `pending` | `completeValue - v` | 补足剩余次数 |
| `v >= completeValue` | `claimable` | `0` | 执行 `task_claimdailypoint`，不重复做已完成任务 |
| `-1` | `claimed` | `0` | 跳过 |
| 非整数或 `< -1` | 无效 | — | 失败并提示服务器状态异常 |

示例：

| 条件 | `completeValue` | 服务端值 | 结果 |
|---|---|---|---|
| 2（分享） | 1 | `0` | 未完成，剩余 1 |
| 6（点金） | 3 | `1` | 未完成，剩余 2 |
| 13（竞技场） | 1 | `1` | 已完成待领积分，`remaining=0` |
| 2（分享） | 1 | `-1` | 已领，跳过 |

旧仓库已使用的条件语义如下，仅用于解释字段，不作为硬编码的唯一来源：`2` 分享、`3` 好友金币、`4` 招募、`5` 挂机领奖、`6` 点金、`7` 开箱、`12` 黑市购买、`13` 竞技场、`14` 盐罐。遇到官方配置新增且没有处理器的条件时记录 WARN，不猜测动作。

#### 3.2.3 积分任务与活跃度宝箱领取

1. 补差完成后重新 `role_getroleinfo`，按每个 `DailyTaskConf` 定义检查 `status == claimable`。
2. 对每个可领定义发送 `task_claimdailypoint {"taskId": definition.id}`；这里的 `taskId` 是官方任务定义 ID，不是 `completeCondition`。
3. 任务积分领取后再次读取 `role_getroleinfo`，再进行宝箱判断（不根据本地已发请求数推算）。
4. 日常宝箱：读取 `dailyTask.dailyPoint` 与 `dailyTask.dailyReward`。对 `DayLimitConf` 中 `dailyPoint >= limit` 且 `dailyReward[reward.id] !== true` 的项发送 `task_claimdailyreward {"rewardId": reward.id}`。
5. 周常宝箱同样处理：读取 `dailyTask.weekPoint` 与 `dailyTask.weekReward`，发送 `task_claimweekreward {"rewardId": reward.id}`。
6. 奖励/积分映射缺失、类型错误或含非布尔 claimed 值时直接失败；已领项必须跳过，重复幂等码按第 4 节规则记录跳过。

#### 3.2.4 第二批 `daily_routine` 配置示例

保持第一批布尔键的兼容；新增的竞技场/BOSS/积分开关只有在服务端快照确认需要时才写命令。若模板存在 `config.steps`，`StepPlanner` 会忽略顶层预设参数，必须把下列字段放入对应 `game_action.params`。

```json
{
  "share": true,
  "friendGold": true,
  "buyGold": true,
  "buyGoldTimes": 3,
  "freeRecruit": true,
  "claimHangUp": true,
  "claimReward": true,
  "fillHelpSlots": true,
  "claimBottle": true,
  "openBox": false,
  "itemId": 2001,
  "number": 10,
  "blackMarket": true,
  "claimCollection": true,
  "clubSignIn": true,
  "claimMail": true,
  "arenaEnable": true,
  "arenaFormation": 2,
  "arenaMaxBattles": 3,
  "bossTimes": 2,
  "bossFormation": 3,
  "dailyBossTimes": 3,
  "claimDailyTaskPoints": true,
  "claimDailyPointRewards": true,
  "claimWeeklyPointRewards": false
}
```

参数约束：

- `buyGoldTimes`: `1..5`，默认 `1`；`number`: `1..1000`；`itemId`: `2001..2004`。
- `arenaFormation` / `bossFormation`: `1..6`，默认 `1`；`arenaMaxBattles`: `0..3`，默认 `3`；`bossTimes`: `0..4`，默认 `2`；`dailyBossTimes`: `0..3`，默认 `3`。
- `bossTimes` 是「当天希望达到的总次数」，不是无条件追加次数；必须用服务端快照计算剩余。

### 3.3 竞技场、军团 BOSS 与每日 BOSS

#### 3.3.1 竞技场时间窗（服务端时钟 UTC+8）

竞技场每日 `06:00` 开放、`22:00` 关闭，即 `[06:00, 22:00)`。旧仓库 `dailyTaskRunner.js` 使用浏览器本机 `new Date().getHours()` 且边界写成 `hour > 22`，本版必须纠正：使用游戏会话响应时间 `serverTime()`（毫秒）换算 UTC+8，不使用本机时钟。

```java
int hour = OffsetDateTime.ofInstant(
        Instant.ofEpochMilli(serverTime),
        ZoneOffset.ofHours(8)
).getHour();
boolean arenaOpen = hour >= 6 && hour < 22;
```

若 `serverTime <= 0`，先发一次 `role_getroleinfo` 或 `presetteam_getinfo` 获取服务器时间；仍为 0 则记录 WARN 并跳过竞技场，不以本地时间兜底。

竞技场流程：

1. 新读 `role_getroleinfo`，以 `dailyTask.complete[13]` 是否仍为未完成决定是否需要战斗（已领/已完成则跳过）；同时读取 `items["1007"].quantity` 门票数量。
2. 实际战斗上限 = `min(arenaMaxBattles, dailyTask 剩余可补次数, 门票数)`（`arenaMaxBattles` 按 `0..3` 截断，默认 `3`）；若为 0，记录原因并跳过。
3. `presetteam_getinfo` → 切到 `arenaFormation`（若需要）→ `finally` 记录恢复意图。
4. 发送一次 `arena_startarea {}`。
5. 循环（每次循环前 `checkActive` 并等待命令间隔）：
   - 发送 `arena_getareatarget {refresh:false}`；
   - 从 `rankList` / `roleList` / `targets` / `targetList` / `list` 中的首个目标，或直接数组首项，按 `roleId` → `id` → `targetId` 的顺序取目标 ID；
   - 找到则发送 `fight_startareaarena {"targetId": <id>}`，未找到记录 WARN 并停止竞技场子流程；
   - 达到战斗上限后退出。
6. `finally` 中恢复 `originalTeamId`；竞技场结果不让浏览器本地完成状态参与判断。

#### 3.3.2 军团 BOSS 与每日 BOSS

军团 BOSS 次数以服务端快照为准：

- 读取 `statistics["legion:boss"]`（当天已执行次数）和 `statisticsTime["legion:boss"]`。
- 以 `role.dailyTask.dailyTime` 为当日重置线：`statisticsTime["legion:boss"] < dailyTime`（或缺失）时视为今天尚未计数，`todayCount = 0`；否则 `todayCount = statistics["legion:boss"]`（非负整数）。
- 剩余次数 = `max(bossTimes - todayCount, 0)`；`bossTimes` 为 `0..4` 的总目标次数。
- 示例：
  - `dailyTime=1766000000`、`statisticsTime["legion:boss"]=1766000100`、`statistics["legion:boss"]=2`、`bossTimes=2` → 剩余 `0`；
  - `dailyTime=1766000000`、`statisticsTime["legion:boss"]=1765999999`、`statistics["legion:boss"]=2`、`bossTimes=2` → 新的一天，剩余 `2`。

每日 BOSS ID 必须由 `dailyTask.dailyTime` 计算，不用本机星期：

```text
星期日 9904 / 星期一 9905 / 星期二 9901 / 星期三 9902 / 星期四 9903 / 星期五 9904 / 星期六 9905
```

实现等价于 `DAY_BOSS_MAP = [9904,9905,9901,9902,9903,9904,9905]`，索引为 `(dailyTime + 8 * 3600) * 1000` 的 UTC 星期。当前旧版 `dailyTaskRunner.js` 的该映射正确；不要把本机时区作为替代。每日 BOSS 默认最多 `dailyBossTimes=3` 次，每次 `fight_startboss {"bossId": <todayBossId>}`；若服务端返回明确的次数上限错误，记录跳过/停止，不继续发送。

BOSS 流程：

1. 先读取 `role_getroleinfo`，按上述公式算出军团 BOSS 剩余次数与每日 BOSS 配置。
2. 若任一 BOSS 需要执行，读取 `presetteam_getinfo` 并切换到 `bossFormation`；在 `try/finally` 中恢复原始阵容。
3. 军团 BOSS：循环剩余次数发送 `fight_startlegionboss {}`。
4. 每日 BOSS：按 `dailyBossTimes` 循环发送 `fight_startboss {"bossId": todayBossId}`。
5. 每步均调用取消检查与命令间隔等待；写后超时/断连转 `UNKNOWN`，不重发。

---

## 4. 第二批第二步：9 类高频批量专项动作契约（P7-2B 已实现，中优先级）

以下动作均通过 `game_action`（或无 `steps` 时通过模板 `kind`）调用，目标账号由计划任务的 `targetTokenIds` 决定。所有动作遵守：

- 开始前按需要发送查询命令，以服务端返回为真相源；不得从本地缓存推断完成或剩余次数。
- 每个账号在 Run 内复用 `RunSessionScope` 会话；并发由 `GameSessionManager` 的进程内信号量限制，不另起账号级并发。跨 Worker 进程的同账号互斥尚未实现，联调保持单 Worker；若 G7 要求多 Worker 对同账号串行，必须补 PostgreSQL advisory lock 或 Redis 分布式锁。
- 每次命令前和可中断等待前调用 `StepContext.checkActive()`；等待周期由 `xyzw.game.command-delay`（默认 `500ms`）控制。
- 命令写后超时或断连 → `GameCommandUncertainException` → `StepUnknownResultException` → 步骤 `UNKNOWN`，当前 Run 停止；不重发。
- `GameErrorCodes.isIdempotentSkipCode` 或步骤显式 `allowCodes` 命中时记 WARN/INFO 跳过，不把已领/无库存误报为失败；`200760` 等致命码直接失败；`200400`（操作太快）可在明确拒绝后按有界退避重试，期间仍检查取消，绝不对 `UNKNOWN` 重试。
- 每次动作结束输出 `[账号名]` 开头的脱敏摘要；不输出凭据、`?p=`、完整兑换码或原始响应体。

### 4.1 统一动作表

| `kind` | 参数（默认） | 主要命令序列 | 阵容恢复 | 关键跳过/停止 |
|---|---|---|---|---|
| `climb_tower` | `formationId=1`, `maxClimb=100`, `autoClaimRewards=true` | `tower_getinfo` → `role_getroleinfo` → `presetteam_getinfo` → 切阵容 → (`fight_starttower` → 刷新快照)* → `tower_claimreward` → 恢复 | 是 | `1500010` 已通关、`1500020` 能量不足、`1500040` 先领奖、`200400` 有界退避 |
| `climb_weird_tower` | `formationId=1`, `maxClimb=100`, `claimFreeEnergy=true`, `mergeItems=true`, `maxMergeRounds=20`, `autoClaimTasks=true` | `mergebox_getinfo`/`mergebox_claimfreeenergy` → 阵容切换 → `evotower_getinfo` → `evotower_claimreward` → (`evotower_readyfight` → `evotower_fight` → `evotower_getinfo`)* → `evotower_claimtask` → `mergebox_getinfo`/`mergebox_claimmergeprogress`/`mergebox_automergeitem`/`mergebox_mergeitem` → 恢复 | 是 | `12200020` 先补领章节奖励；`200400` 有界退避 |
| `batch_fish` | `fishType=1`, `count=100`, `claimExchange=true` | `role_getroleinfo` → (`artifact_lottery {type,lotteryNumber}`: 10 连 + 余数) → 每 5 轮复查库存 → `artifact_exchange` | 否 | 鱼竿不足停；`400010` 等库存不足跳过；不重发 `UNKNOWN` |
| `batch_recruit` | `recruitType=1`, `count=100` | `hero_recruit {recruitType, recruitNumber}` 10 连 + 余数 → `role_getroleinfo` | 否 | `7900023` 上限、`400010` 不足；不重发 `UNKNOWN` |
| `black_market_sync` | `purchaseItemList`（默认 4 项） | `store_getpurchase` → 如不同 `store_setpurchase` → 等待 → `store_getpurchase` 回读校验 | 否 | 写入后校验不等即失败；不自动重发 `store_setpurchase` |
| `redeem_codes` | `codes=[]`, `platformType="h5"` | `role_getroleinfo` → 逐码 `system_claimcdkreward {key,platformType}` → `role_getroleinfo` | 否 | 已兑换/幂等码跳过；单个码明确拒绝继续下一个；`UNKNOWN`/致命码停止 |
| `boss_tower` | `towerRange="auto"`, `bossCount=2`, `boxCount=9` | `bosstower_getinfo` → `bosstower_startboss`* → 1～3 层再 `bosstower_startbox`* | 否 | 当前 `towerId` 不在范围则跳过；写后未知停止 |
| `camp_challenge` | `formationId=1`, `maxChallenges=3`, `claimTasks=true` | `presetteam_getinfo` + `role_getroleinfo` → `club_getinfo` → `club_gettargetteam` → `club_attack`* → `club_getinfo` → `club_taskclaim`* | 否（阵容随 `club_attack` 携带） | `attackCnt>=10` 或无可挑战目标跳过；`club_getinfo.siege` 领奖字段缺失时按幂等错误码降级或停止 |
| `legacy_claim` | 无必填参数 | `role_getroleinfo` → `legacy_claimhangup` | 否 | `3500020` 无可领跳过；不重发 `UNKNOWN` |

### 4.2 `climb_tower`

参数：

```json
{
  "formationId": 2,
  "maxClimb": 50,
  "autoClaimRewards": true
}
```

参数 `maxClimb` 取 `1..100`。

流程契约：

1. 读取 `tower_getinfo`（模块状态）和新 `role_getroleinfo`；从 `role.tower.energy` 决定是否还有体力，不把本地计数当真相。
2. `formationId` 合法时读取并切换阵容；记录 `originalTeamId`，进入 `try/finally`。
3. `while energy > 0 && climbed < maxClimb`：发送 `fight_starttower {}`；不得在本地直接把 `energy--` 后当作服务器状态。每 5 次或遇到体力相关响应时重新 `role_getroleinfo`。
4. `1500040`（上座塔奖励未领取）：若 `autoClaimRewards`，用最新 `role.tower.id` 计算 `rewardFloor = floor(id / 10)`；`rewardFloor > 0` 时发送 `tower_claimreward {"rewardId": rewardFloor}`，等待后重读并继续；否则记录 WARN 停止。
5. `1500010`（已经全部通关）或 `1500020`（能量不足）按结论停止并记录；`200400` 做 1～3 次有界退避；其他明确业务错误失败；`UNKNOWN` 立即停止。
6. `finally` 恢复原阵容（即使取消或失败）。

### 4.3 `climb_weird_tower`

参数：

```json
{
  "formationId": 2,
  "maxClimb": 50,
  "claimFreeEnergy": true,
  "mergeItems": true,
  "maxMergeRounds": 20,
  "autoClaimTasks": true
}
```

参数 `maxClimb` 取 `1..100`、`maxMergeRounds` 取 `1..20`。

流程契约：

1. `claimFreeEnergy` 为真时，先发 `mergebox_getinfo {"actType":1}`；仅当 `mergeBox.freeEnergy > 0` 时发送 `mergebox_claimfreeenergy {"actType":1}`，不盲领。
2. 读取 `evotower_getinfo {}` 的 `evoTower.energy`、`towerId`、`rewardTowerId`、`taskClaimMap`。
3. 开爬前若 `floor(towerId / 10) > rewardTowerId`，循环 `evotower_claimreward {}` 补领章节奖励（每次间隔等待、检查取消）；补领失败时记录并停止爬塔，因为后续 `evotower_readyfight` 会返回 `12200020`。
4. 需要切阵容时读取 `presetteam_getinfo` 并在 `try/finally` 恢复。在 `energy > 0 && climbed < maxClimb` 期间循环：先 `evotower_readyfight {}`，再 `evotower_fight {"battleNum":1,"winNum":1}`；每次后以 `evotower_getinfo` 获取能量与领奖状态，不能只靠本地能量减一。
5. `autoClaimTasks` 为真时，从 `taskClaimMap["yyMMdd"]`（以服务器时间 UTC+8 生成日期键）检查 `taskId` `1..3`，未领时发送 `evotower_claimtask {"taskId": taskId}`，单个领奖失败记 WARN 但不重发 `UNKNOWN`。
6. 每次 `evotower_fight` 后按 `towerId` / `rewardTowerId` 判断新章节奖励并补领；`12200020` 时先补领再重新读取，绝不在结果 `UNKNOWN` 时继续。
7. `mergeItems` 在爬塔循环结束后执行：每轮先 `mergebox_getinfo {"actType":1}`；对 `taskMap` 中非 0 且 `taskClaimMap` 未领的任务发送 `mergebox_claimmergeprogress {"actType":1,"taskId": taskId}`。`gridMap` 中筛选 `gridConfId == 0`、`gridItemId > 0`、`!isLock` 的格子，按 `gridItemId` 两两配对；检测到 `taskMap["251212208"] != 0`（8 级及以上）时使用 `mergebox_automergeitem {"actType":1}`，否则逐对发送 `mergebox_mergeitem {"actType":1,"sourcePos":{"gridX": x,"gridY": y},"targetPos":{"gridX": x2,"gridY": y2}}`。无可合并项或达到 `maxMergeRounds` 停止。
### 4.4 `batch_fish`

参数：

```json
{
  "fishType": 1,
  "count": 100,
  "claimExchange": true
}
```

- `fishType`: `1` = 普通鱼竿（物品 `1011`），`2` = 黄金鱼竿（物品 `1012`）；`count` 为正整数，默认 `100`。
- 新读 `role_getroleinfo`，从 `role.items["1011"|"1012"].quantity` 计算可用数量 `available = min(count, stock)`；库存为 0 时记录 WARN 成功结束，不发 `artifact_lottery`。
- 将 `available` 拆为 10 连批次数与余数；每批发 `artifact_lottery {"type":fishType,"lotteryNumber":10,"newFree":true}`，余数发 `lotteryNumber: remainder`。
- 每 5 个 10 连批（50 次）后重读 `role_getroleinfo`；若当前鱼竿库存 `< 10`，停止后续批次。不要从本地减库存推断。
- `claimExchange` 为真时，在结尾新读 `role_getroleinfo`，`exchangeCount = floor(statistics["artifact:point"] / 20)`；逐次 `artifact_exchange {}`，每次检查取消与间隔，遇到明确不满足条件的业务码停止该领奖循环。
- `UNKNOWN` 不得重发；`400010` / 库存不足为可跳过/结束码。

### 4.5 `batch_recruit`

参数：

```json
{
  "recruitType": 1,
  "count": 100
}
```

- `recruitType` 默认 `1`（旧版批量招募使用付费招募类型；免费招募由 `daily_routine` 的 `freeRecruit` 用 `{recruitType:3, recruitNumber:1}`）。
- 将 `count` 拆为 10 连与余数，分别发送 `hero_recruit {"recruitType":<type>,"recruitNumber":10}` 和 `recruitNumber: remainder`。
- 每批前检查取消与命令间隔；结束后新读 `role_getroleinfo` 记录结果。`7900023`（使用上限）/`400010`（数量不足）停止或跳过，不重发 `UNKNOWN`。

### 4.6 `black_market_sync`

默认清单（旧版 `blackMarketConfig.js`）：

```json
{
  "purchaseItemList": [
    { "itemId": 2002, "discount": 10 },
    { "itemId": 2003, "discount": 10 },
    { "itemId": 2004, "discount": 10 },
    { "itemId": 1012, "discount": 7 }
  ]
}
```

规则：

1. 规范化：`purchaseItemList` 必须为非空数组；`itemId` 必须为正整数；按 `itemId` 去重并升序排序；`discount` 截断到 `1..10`（未提供时用目录默认值：`1012` 默认为 7，其余已知商品默认 10）；发给服务器的字段仅 `{itemId, discount}`，不发送 `note`。
2. 先发 `store_getpurchase {}`，读 `purchaseItemList` 与 `purchaseCnt`；若规范化后的清单已相同，记录「已是目标配置，跳过下发」。
3. 不同则发送一次 `store_setpurchase`：`purchaseItemList` 使用规范化后的目标列表，`purchaseCnt` 使用本次 `store_getpurchase` 返回的当前值并保证 ≥ 1（不另设易误解的本地次数）。
4. 等待命令间隔后再次 `store_getpurchase {}` 回读；规范化后必须与目标完全相等，否则步骤失败（写后校验失败，不自动重复写）。
5. `1300050` / `3300050` 在黑市采购 `store_purchase` 上是既有跳过码；`store_setpurchase` 若被明确拒绝则失败并提示配置值，不把它误当作成功。`UNKNOWN` 一律停止。

---

### 4.7 `redeem_codes`

参数：

```json
{
  "codes": ["TEST-CODE-ONE", "TEST-CODE-TWO"],
  "platformType": "h5"
}
```

规则：

- `codes` 去除首尾空白、去重并保留顺序；也接受空白、逗号、中文逗号、分号分隔的字符串（兼容旧设置），解析后为空则失败/跳过并不发送命令。
- `platformType` 默认 `"h5"`；命令固定为 `system_claimcdkreward {"key": code, "platformType": platformType}`。
- 先读新 `role_getroleinfo`，若 `role.statistics["cdk:<code>_0"]` 为 truthy，视为已兑换跳过。
- 每个码单独处理：成功记摘要；服务端明确拒绝（含 `7900023` 已达使用次数上限）记 WARN 并继续下一个码；`200760` 或 `GameCommandUncertainException` 立即终止，停止整个步骤并保持 `UNKNOWN` 语义。
- 日志中的码只保留脱敏片段（例如前后各 2 位 + `***`），不得输出完整兑换码；循环后新读 `role_getroleinfo` 并记录成功/跳过/失败计数。

### 4.8 `boss_tower`（咸王宝库）

参数：

```json
{
  "towerRange": "auto",
  "bossCount": 2,
  "boxCount": 9
}
```

- `towerRange`: `"auto"` / `"1-3"` / `"4-5"`；`bossCount`: `1..2`；`boxCount`: `0..9`。
- 先发 `bosstower_getinfo {}`，读取 `bossTower.towerId`；不在允许范围时记录 WARN 并结束。
- `towerId` 在 `1..3` 且 `towerRange` 允许时：发送 `bosstower_startboss {}` 最多 2 次，再发送 `bosstower_startbox {}` 最多 9 次（实际次数受参数上限约束）。
- `towerId` 在 `4..5` 且范围允许时：只执行 `bosstower_startboss {}` 最多 2 次，不发送开箱命令。
- 每次命令间隔等待、检查取消；不根据本地缓存推断宝库层数。

### 4.9 `camp_challenge`

参数：

```json
{
  "formationId": 1,
  "maxChallenges": 3,
  "claimTasks": true
}
```

`formationId` 取 `1..6`，`maxChallenges` 取 `1..3`。

流程契约：

1. 按顺序读取 `presetteam_getinfo` 与 `role_getroleinfo`，取 `lordWeaponId`；从指定 `formationId`（默认 1，兼容旧版 `arenaFormation`）的 `teamInfo` 提取 `pos -> heroId` 组成 `battleTeam`，不能为空。
2. 发 `club_getinfo {}`；以服务端时间 UTC+8 生成 `yyMMdd` 日期键，读取 `siege.attackMap[todayKey].attackCnt`；`attackCnt >= 10` 时记录已满并结束。
3. 从 `club.oppoMap` 中收集 `defenders` 里 `!defeated` 的目标，顺序按 `oppoKey` 数值排序（不要用 Math.random 造成不可复现）；最多执行 `min(maxChallenges, 10 - attackCnt)` 次。
4. 对每个目标先发 `club_gettargetteam {"targetId": defender.roleId}`，再发 `club_attack {"nodeId": Number(nodeId), "targetId": defender.roleId, "challengeCnt": defender.challengeCnt || 0, "failCnt": defender.failCnt || 0, "useItem": false, "teamSetParams": {"lordWeaponId": lordWeaponId, "petUId": "", "battleTeam": battleTeam}}`。
5. 胜利判断沿用旧版：`battleData.result.accept.ext.curHP == 0` 记为胜利；失败也消耗一次挑战，继续遵守上限和取消检查。
6. `claimTasks` 为真时，挑战后刷新 `club_getinfo`，从响应的 `siege` 读取领奖状态。注意：旧仓库 `tasksCampChallenge.js` 第 425 行 JSDoc 写的是 `role_getroleinfo`，但第 451–468 行实际实现以及 `CampChallenge.vue` 的 `rawSiegeData = clubInfoRes?.siege` 均使用 `club_getinfo`；`siege.taskProgress` / `siege.taskClaimedMap` 是否真实存在于当前服 `club_getinfo` 响应必须在真机首测确认，不能假设它们挂在 `role_getroleinfo` 上。若字段存在，按 `confId=1..3` 进度值为 1 可领、`confId=4` 进度 ≥ 3 可领且不在 `taskClaimedMap` 时发送 `club_taskclaim {"confId": confId}`；若字段缺失，记录 WARN 并按 `club_taskclaim` 的幂等错误码跳过或停止领奖子流程，不把失败尝试当成成功。

### 4.10 `legacy_claim`

参数无必填项。先读 `role_getroleinfo`（用于服务端快照与量级摘要），发送一次 `legacy_claimhangup {}`；若响应含 `reward[0].value` 与 `role.items[37007].quantity`，只在日志中输出数值摘要，不输出完整响应。`3500020`（没有可领取的奖励）按 idempotent skip 处理；`UNKNOWN` 停止，不重发。

### 4.11 任务模板 JSON 示例汇总

以下 `kind` + `config` 组合可直接生成任务模板（`config` 放入 `TaskTemplateRequest.config`；`kind` 放入 `TaskTemplateRequest.kind`）：

```json
{
  "climb_tower": {
    "formationId": 2,
    "maxClimb": 50,
    "autoClaimRewards": true
  },
  "climb_weird_tower": {
    "formationId": 2,
    "maxClimb": 50,
    "claimFreeEnergy": true,
    "mergeItems": true,
    "maxMergeRounds": 20,
    "autoClaimTasks": true
  },
  "black_market_sync": {
    "purchaseItemList": [
      { "itemId": 2002, "discount": 10 },
      { "itemId": 2003, "discount": 10 },
      { "itemId": 2004, "discount": 10 },
      { "itemId": 1012, "discount": 7 }
    ]
  },
  "redeem_codes": {
    "codes": ["TEST-CODE-ONE", "TEST-CODE-TWO"],
    "platformType": "h5"
  },
  "batch_fish": {
    "fishType": 1,
    "count": 100,
    "claimExchange": true
  },
  "batch_recruit": {
    "recruitType": 1,
    "count": 100
  },
  "boss_tower": {
    "towerRange": "auto",
    "bossCount": 2,
    "boxCount": 9
  },
  "camp_challenge": {
    "formationId": 1,
    "maxChallenges": 3,
    "claimTasks": true
  },
  "legacy_claim": {}
}
```

多步骤组合编排示例（`game_action` 与通用 `game` 混用，`allowCodes` 和 `timeoutMs` 均在步骤层配置）：

```json
{
  "steps": [
    {
      "name": "同步角色",
      "type": "game_action",
      "action": "role_sync",
      "params": {},
      "timeoutMs": 10000
    },
    {
      "name": "领取挂机与精准加钟",
      "type": "game_action",
      "action": "hang_up_claim",
      "params": { "claimReward": true, "fillHelpSlots": true },
      "timeoutMs": 12000,
      "allowCodes": [3500020]
    },
    {
      "name": "开启木质宝箱",
      "type": "game",
      "cmd": "item_openbox",
      "params": { "itemId": 2001, "number": 10 },
      "repeat": 1,
      "timeoutMs": 5000,
      "allowCodes": [400010, 400000]
    }
  ]
}
```

---

## 5. 第二批第三步：前端可视化配置与运行观测升级（P7-2C 已实现）

### 5.1 `TemplatesPage.tsx`：表单配置与高级 JSON 双向同步

当前基线：`TemplatesPage.tsx` 只有名称、`kind`、JSON 文本域和 7 个快捷预设按钮；`parseTemplateConfig` 已实现「必须是对象 + 序列化后 ≤ 64KB」的前端校验，`configBytes` 使用 `TextEncoder` 按 UTF-8 实时计算。

升级目标：

1. `GAME_TASK_PRESETS` 补齐当前后端 `PRESET_GAME_ACTIONS` 的 3 个遗漏项（`club_sign_in`、`bottle_claim`、`collection_free`），并加入第二批 9 个动作，共覆盖 19 个 `game_action` 预设。
2. 在 JSON 文本域上方提供**表单视图 / 高级 JSON** 切换。表单字段由 `kind` 对应的字段 Schema 生成；常用字段直接使用：
   - 勾选：日常动作开关、`claimReward`、`fillHelpSlots`、`arenaEnable`、`claimTasks` 等；
   - 数字：`maxClimb`、`bossTimes`、`count`、`number` 等；
   - 下拉：`formationId` 1～6、宝箱 `itemId` 2001～2004、鱼竿 `fishType` 1/2；
   - 字符串数组：`codes`；
   - 可编辑列表：`purchaseItemList`（`itemId` + `discount`）；旧版设置键 `blackMarketPurchaseList` 只作为迁移/预设来源，模板保存到统一新键 `purchaseItemList`。
3. 表单与 JSON 共享同一份 `config` 对象，规则如下：
   - 打开已有模板时，把 `template.config` 解析为对象；表单只写自己认识的字段。
   - 表单修改使用对象合并，不重建整个对象，因此用户在高级 JSON 中添加的未知扩展键（例如 `x_note`）不会被删除。
   - 切到高级 JSON 时用 `JSON.stringify(currentConfig, null, 2)` 输出当前对象；在 JSON 中修改后，只有合法对象且 ≤ 64KB 才更新 `currentConfig`；非法 JSON/数组/超限时保留上一份有效对象并显示错误，禁止保存。
   - 从高级 JSON 切回表单时，合法 JSON 继续按已知字段显示；未知字段原样保留。若已知字段类型不匹配，提示该字段无法表单化，保留高级 JSON 模式而不是丢弃字段。
   - `steps` 存在时，默认提示「检测到高级步骤编排」并推荐留在高级 JSON；表单仍显示预设字段会误导用户，因此不覆盖 `steps`。
   - 点击预设按钮属于显式重置操作：有未保存改动时先确认；无未保存改动时套用预设的 `kind` 与 `config`。
   - 保存前再次执行 `parseTemplateConfig`；体积提示使用当前序列化后的 UTF-8 字节数，超过 `MAX_TEMPLATE_CONFIG_BYTES`（65536）时 `保存` 按钮禁用并显示实时字节数。
4. `open_box` 与 `daily_routine` 的字段映射必须避免键名漂移：`open_box` 使用现有 `itemId`/`number`，`daily_routine` 复用同名键；表单显示「宝箱类型」「开启数量」，保存时仍写 `itemId`/`number`，不新增前端专用键。

双向同步示例：

```json
{
  "arenaEnable": true,
  "arenaFormation": 1,
  "itemId": 2001,
  "number": 10,
  "openBox": false
}
```

表单把 `arenaFormation` 改为 `2`、把 `openBox` 打开并选 `itemId=2003`、`number=25`；随后在高级 JSON 中加入扩展键：

```json
{
  "arenaEnable": true,
  "arenaFormation": 2,
  "itemId": 2003,
  "number": 25,
  "openBox": true,
  "x_note": "keep-me"
}
```

切回表单后，`arenaFormation`、`itemId`、`number`、`openBox` 显示为新值，`x_note` 不显示但继续保留；保存时提交的对象仍包含 `"x_note":"keep-me"`。`open_box` 的同类表单字段只读写 `itemId` 与 `number`。

### 5.2 `RunDetailPage.tsx`：日志模式与级别/关键词/账号筛选

当前基线：`useRunLogs` 已经 SSE 优先、失败时 2 秒轮询降级并在内存保留最多 1000 条，但只返回 `TaskLog[]`；`RunDetailPage.tsx` 日志卡片仍固定显示「每 2 秒轮询」。

升级方案：

1. 让 `useRunLogs` 返回 `{ logs, mode }`，`mode` 至少包含 `stream` / `poll` / `connecting` / `none`；`RunDetailPage` 用标签显示：
   - `stream`：`实时 SSE`；
   - `poll`：`轮询降级（2 秒）`；
   - 尚未连接：`连接中`；
   - 标签页隐藏：`已暂停`。
2. **筛选只作用于已收到的日志缓存，不重新订阅 SSE、不改变 `seq` 合并。** 原始 `logs` 保持完整（最多 1000 条），筛选后渲染 `filteredLogs`；关闭筛选后能立即看到之前被隐藏的日志。
3. 筛选控件：
   - 级别：多选 `INFO` / `WARN` / `ERROR`（兼容大小写；`WARN` 包含 `WARNING`，`ERROR` 包含 `FATAL`）；默认全选。
   - 关键词：输入框对 `message` 做大小写不敏感 contains。
   - 账号：从日志消息开头 `[账号名]` 提取账号名并去重为下拉选项（也可保留手动输入）；匹配按完整账号名或消息包含。
   - 显示 `显示 X / 共 Y 条（内存上限 1000）` 和「清空筛选」按钮；筛选无结果时显示空态。
4. 保留自动滚动语义：用户向上滚动暂停；筛选切换时仍在底部则恢复滚动，新匹配日志到达时自动滚到底。
5. 若后续后端把账号名结构化进 `TaskLogView`，再考虑扩展 OpenAPI；本批不强制为筛选改 REST 契约，避免扩大接口变更面。

### 5.3 Token 保险箱连通性检查（可选增强）

目标：扫码入库后让用户确认凭据在真实游戏服可用，不接触明文。

方案权衡：

| 方案 | 优点 | 代价 | 结论 |
|---|---|---|---|
| A. 前端复用现有 `POST /task-templates`、`POST /scheduled-tasks`、`POST /scheduled-tasks/{id}/runs` 组合一个 `role_sync` 计划 | 不改 OpenAPI；复用现有权限与 Run 记录 | 会污染模板/计划列表，需要隐藏或清理逻辑；并发点击容易生成重复计划；不属于干净的产品动作 | 仅作为临时手工操作手册路径，不推荐做一键按钮 |
| B. 后端新增 `POST /api/v1/game-tokens/{id}/connectivity-checks`，内部创建/排队一个仅由 Worker 执行的 `role_sync` Run，返回 `runId` | 不暴露凭据；API 进程不直连游戏 WSS；复用 Worker、SSE、取消与审计；用户体验清晰 | 需要重新导出 `docs/api/openapi-v1.json` 并执行 `pnpm generate:api`；要定义隐藏任务/一次性 Run 的所有权与清理 | 推荐；作为第二批可选增强，不作为 G7 阻断项 |
| C. API 请求内同步建立 WSS 探活 | 前端简单 | 阻塞 API 线程、绕过 Worker 队列、无法复用 Run 观测与取消，失败原因难审计 | 不采纳 |

若实施 B：Token 行上的按钮只能发送 `tokenId`；后端校验归属和 `ACTIVE` 状态；Run 日志只输出脱敏摘要；前端跳转 `/tasks/runs/{runId}` 观察 SSE。若不实施 B，联调时按 `docs/ops/LIVE-GAME-DEBUG-GUIDE.md` 手工创建 `role_sync` 模板与计划，仍是合法的只读连通性检查。

---

## 6. 第二批第四步：测试矩阵与 G7 验收门禁

### 6.1 后端测试矩阵

嵌入式 RFC 6455 二进制 WS 服务器应继续使用真实 BON + `x` 通道编码/解码；新增场景至少覆盖：

| 场景 | 必须断言 |
|---|---|
| 阵容切换成功与恢复 | 发送 `presetteam_getinfo`，目标不同则收到 `presetteam_saveteam {teamId:target}`；结束后收到恢复 `{teamId:original}` |
| 异常/取消中途恢复 | 在战斗或爬塔循环中注入取消/业务失败，仍在 `finally` 收到一次恢复原阵容；没有恢复成功时不得标记 SUCCEEDED |
| 官方配置与日常补差 | `system_getdatabundlever` 后只拉取版本化配置；`-1` / 达到阈值 / 未达阈值三态分别跳过、领积分、补差；仅对可领的 `task_claimdailypoint` / `task_claimdailyreward` / `task_claimweekreward` 发命令 |
| 竞技场 | 以服务端时间 UTC+8 检查 05:59/06:00/21:59/22:00 边界；目标从 `rankList`/`roleList`/`targets`/`targetList`/`list` 正确提取；`fight_startareaarena` 携带 `targetId` |
| 军团与每日 BOSS | `statistics["legion:boss"]` 与 `statisticsTime["legion:boss"]` 跨 `dailyTime` 时重置；达到目标次数不再发 `fight_startlegionboss`；`getTodayBossId(dailyTime)` 覆盖周日～周六映射；BOSS 阵容恢复 |
| `climb_tower` | 体力循环、`1500040` 触发 `tower_claimreward` 后继续、`1500010`/`1500020` 停止、取消及时生效 |
| `climb_weird_tower` | 免费能量只在 `freeEnergy > 0` 时领取；`12200020` 前先补领 `evotower_claimreward`；章节/每日任务领奖与两两合并命令参数 |
| `batch_fish` / `batch_recruit` | 10 连 + 余数拆分、库存/次数上限停止、每 5 轮刷新鱼竿库存、取消不产生下一批 |
| `black_market_sync` | 相同配置不下发；不同配置下发后二次 `store_getpurchase` 完全相等；回读不等时 FAILED；UNKNOWN 不重发 |
| `redeem_codes` | `statistics["cdk:<code>_0"]` 已兑换跳过；重复码去重；单码失败继续；写后 UNKNOWN 停止；日志不输出完整码 |
| `boss_tower` / `camp_challenge` / `legacy_claim` | 宝库层数范围分支；营地今日次数上限、目标与 `teamSetParams`、`club_getinfo.siege` 进度过滤及字段缺失降级；功法残卷领取与 `3500020` 跳过 |
| 错误分类 | 幂等跳过不是 FAILED；`200760` 为 FAILED；写后超时为 UNKNOWN 且命令只发送一次；日志/SSE/审计零凭据、零 `?p=` |
| 多账号与连接复用 | 同 Run 多命令复用同一连接、跨账号按 `targetTokenIds` 顺序执行；并发 Run 受 Worker 进程内信号量限制；跨 Worker 同账号串行需额外分布式锁 |

单元测试应独立覆盖纯函数：`presetteam_getinfo` BFS 归一化、日常进度/宝箱阈值、BOSS 日期映射、竞技场目标提取、黑市清单规范化与比较、兑换码规范化、服务端时间窗口边界。CDN 拉取通过可替换的测试 fetcher/本地 HTTP 测试服务器验证，不绕过生产域名白名单。

### 6.2 前端单测与 E2E

| 层 | 新增/更新覆盖 |
|---|---|
| 纯函数单测 | 表单-JSON 合并、未知键保留、64KB 边界、预设列表包含全部 19 项；`filterRunLogs`（级别/关键词/账号/组合条件）、`extractLogAccountNames`；`useRunLogs` 模式状态（SSE / poll / connecting / hidden） |
| 组件/页面单测 | `TemplatesPage` 预设切换、表单编辑写回 JSON、JSON 非法时禁止保存、`steps` 高级模式提示；`RunDetailPage` 筛选、清空筛选、保留自动滚动；如实施 Token 探活，按钮 loading/错误/跳转 Run 详情 |
| Playwright E2E | 创建/编辑 `daily_routine` 表单并核对请求体；切换高级 JSON 添加未知键后保存仍保留；Mock SSE 多账号 INFO/WARN/ERROR 日志后按级别、关键词、账号筛选；构造降级轮询时显示「轮询降级（2 秒）」；如做 Token 探活则 Mock 创建 Run 并跳转 |
| Kettu 浏览器实际验证 | 本地 Vite + 真实页面打开 `TemplatesPage`、`RunDetailPage`（以及可选的 `TokensPage`），完成主要交互，检查 DevTools console 无错误 |

真实页面核验必须在实现后的 Kettu 浏览器执行；不能用单元测试或静态构建替代最终确认。

### 6.3 G7 验收标准与命令

`G7` 只有在第二批代码和所有门禁实际完成后才能判定通过，验收记录落在 `docs/api/G7-VERIFICATION.md`，结构沿用：**结论 → 证据 → 边界与遗留 → 复现**。

全量门禁命令（从仓库根目录执行）：

```powershell
# 后端全量（含 Testcontainers PostgreSQL/Redis 集成测试）
cd backend
.\mvnw.cmd clean verify -B -ntp
cd ..

# 前端四件套 + E2E 三轮稳定复跑
cd frontend
pnpm lint
pnpm typecheck
pnpm test
pnpm build
pnpm exec playwright test --repeat-each=3
cd ..

# 迁移工具回归
cd scripts\migration
node --test
cd ..\..

# 本地依赖编排配置校验
docker compose -f compose.dev.yaml config --quiet
```

若第二批实现新增或改变 REST 接口：

1. 启动 local 后端并认证后导出 `GET /v3/api-docs` 到 `docs/api/openapi-v1.json`（接口受 Security 保护，匿名 401）。
2. 执行 `cd frontend; pnpm generate:api; cd ..`，同步 `frontend/src/types/api.gen.ts`。
3. 把契约 diff 一起提交；不要仅改生成文件而漏改 OpenAPI。

G7 通过的最低条件：

- 第 3 节核心日常、阵容安全恢复、竞技场/军团与每日 BOSS 均有后端集成测试与真实服务器联调准备记录；
- 第 4 节 9 类批量动作按统一契约实现，所有写命令遵守 UNKNOWN 不重发、幂等跳过、取消与命令间隔；
- 前端表单/JSON 双向同步与 Run 日志筛选有单测、E2E、Kettu 浏览器实际验证；
- 后端正向/负向测试、前端四件套、E2E 三轮、迁移工具与 compose 配置全绿；
- `docs/ops/LIVE-GAME-DEBUG-GUIDE.md` 的 `role_sync`、`hang_up_claim` 步骤和凭据零泄露核验可复现，日志/SSE/审计无凭据泄露。

---

## 7. 风险、旧版差异纠正与安全核对表

| 风险 / 旧版差异 | 影响 | 本批处理 |
|---|---|---|
| 旧版使用浏览器本地时间判断竞技场，且 `hour > 22` 边界不清 | 非 UTC+8 设备会误判，22 点边界可能多打一场 | 改为 `serverTime()` + `ZoneOffset.ofHours(8)`，窗口 `[06:00,22:00)` |
| 旧版依赖事件缓存/本地进度推断日常、挂机、BOSS | 多端登录或断线后重复写、漏写 | 每次关键动作前读 `role_getroleinfo`/对应查询，只缓存官方不可变配置 |
| `presetteam_getinfo` 返回嵌套/字符串/包装值 | 直接读 `presetTeamInfo.useTeamId` 会取空或抛错 | BFS 归一化；为空跳过切换；原阵容恢复放 `finally` |
| 浏览器集群各自维护 WebSocket 与连接队列 | 多 worker 并发重复操作同账号、限流 | `GameSessionManager` 进程内信号量 + Run 作用域复用；批量步骤顺序执行；跨 Worker 同账号互斥待补分布式锁 |
| 结果未知时按“再试一次”处理 | 可能重复领奖/重复战斗 | `GameCommandUncertainException` → `UNKNOWN` → Run 停止；只对明确拒绝的业务码做有界处理 |
| CDN `config.json` 累积缓存或缓存角色状态 | 配置陈旧、隐私/一致性问题 | 按版本缓存不可变配置，版本变化淘汰旧版本；角色快照每次新读 |
| 日志输出完整请求/URL/兑换码 | 泄露凭据或隐私 | 统一 `maskedEndpoint`；兑换码脱敏；日志只写账号名、命令名、摘要和错误码 |
| `steps` 存在时仍修改顶层预设字段 | 用户以为改了参数，实际被忽略 | 编辑器提示高级步骤模式；或在实现前明确校验并提供迁移提示 |
| Token 探活新增接口忘记同步 OpenAPI | 前端类型漂移或 CI 失败 | 只有新增接口才改 `openapi-v1.json`，随后执行 `pnpm generate:api` 并检查 diff |
| 表单合并覆盖未知 JSON 键 | 用户扩展配置丢失 | 表单按已知键合并，未知键原样保留；非法 JSON 不提交 |

安全核对清单（每个相关实现会话结束前逐项核对）：

- [ ] 没有新增手动粘贴 Token、URL 导入、手机号验证码、BIN 文件导入或 `/api/hortor-ucenter` 入口。
- [ ] 凭据只在 `TokenCipher`/`GameSessionManager` 内存解密；日志、SSE、异常、审计 `detail`、前端响应不含明文或 `?p=`。
- [ ] 每个写命令都有取消检查与命令间隔；`UNKNOWN` 不会自动重发。
- [ ] 每个日常/挂机/BOSS/领奖判断都有本轮服务端快照依据。
- [ ] 需要换阵容的动作在 `try/finally` 中恢复原阵容，取消/失败也尝试恢复且不掩盖原终态。
- [ ] 没有执行 `git push` 或修改旧仓库。
