# 本地真机联调手册：带 Worker 启动、微信扫码、首测与剩余动作分批放开

| 项目 | 内容 |
|---|---|
| 文档性质 | 本地 / 受控测试环境连接真实游戏服的操作手册 |
| 编写日期 | 2026-12-18（2026-12-19 更新基线） |
| 编写基线 | `97e7421`（Phase 0～7 / G0～G7 已通过，验收见 `docs/api/G7-VERIFICATION.md`；Phase 8 计划见 `docs/09-PHASE8-PRODUCTION-HARDENING-PLAN.md`） |
| 主要读者 | 后端开发、测试联调者、项目维护者 |
| 前置文档 | `docs/07-NEXT-STEPS.md`、`docs/08-PHASE7-GAME-EXECUTOR-PLAN.md`、`docs/09-PHASE8-PRODUCTION-HARDENING-PLAN.md`、`README.md` |
| 安全范围 | 只读/自测用途；仅使用隔离测试号；不部署上线、不切生产流量 |

> **安全警示：** 本手册只用于本地或受控测试环境连接真实游戏服。不要对生产大号执行写操作；不要手工输入、粘贴、导入或打印 Token；不要把 `.env`、日志、数据库导出或任何凭据提交到仓库。游戏 Token 唯一合法入口是微信扫码登录。

---

## 1. 前置条件与依赖启动

### 1.1 工具链与网络

在仓库根目录执行：

```powershell
java -version
node --version
pnpm --version
docker compose version
docker compose -f compose.dev.yaml config --quiet
```

预期：

- JDK 至少 21（构建目标 `release 21`；本机 JDK 25 可编译运行，`docs/02` 已记录该偏差）；
- Node.js 24 LTS、pnpm 10.x、Docker Compose 可用；
- `compose.dev.yaml config --quiet` 退出码为 0；
- 本机可访问微信扫码/Hortor 登录链路、官方配置域名 `xxz-xyzw-res.hortorgames.com` 与默认游戏 WSS `xxz-xyzw.hortorgames.com`。

依赖端口（`compose.dev.yaml`）：

| 服务 | 镜像 | 宿主端口 | 用途 |
|---|---|---|---|
| `postgres` | `postgres:17-alpine` | `5432` | 本地 `xyzw_helper` 库与 Flyway 迁移 |
| `redis` | `redis:8.2-alpine` | `16379` | 本地会话/事件；避免与本机 6379 原生 Redis 冲突 |

启动并等待依赖健康：

```powershell
docker compose -f compose.dev.yaml up -d --wait
```

若本机已有 `xyzw-v2-postgres` / `xyzw-v2-redis`，该命令会复用或重建到健康状态；只应在本地开发环境执行。

---

## 2. 启动带 Worker 的本地后端与前端

### 2.1 构建后端可执行 JAR

```powershell
cd backend
.\mvnw.cmd -pl app -am package -DskipTests -B -ntp
cd ..
```

产物：`backend\app\target\app-0.0.1-SNAPSHOT.jar`（Spring Boot 可执行 JAR）。此步骤跳过测试，只用于联调启动；正式回归仍按第 6 节全量门禁执行。

### 2.2 终端 A：启动 local profile + Worker

从仓库根目录启动一个同时运行 API 和后台 Worker 的本地进程：

```powershell
$env:SPRING_PROFILES_ACTIVE = "local"
$env:XYZW_WORKER_ENABLED = "true"
$env:XYZW_GAME_MAX_SESSIONS = "2"
java -jar .\backend\app\target\app-0.0.1-SNAPSHOT.jar 2>&1 | Tee-Object -FilePath .\local-backend.log
```

说明：

- `local` profile 使用 `localhost:5432` PostgreSQL、`localhost:16379` Redis，并加载 `db/seed-local` 种子迁移。
- `XYZW_WORKER_ENABLED=true` 对应 `xyzw.worker.enabled`，会启动后台 Worker 轮询；只启动 API 而不设置该变量时，Run 会停留在 `PENDING`。
- `XYZW_GAME_MAX_SESSIONS=2` 对应 `xyzw.game.max-concurrent-sessions`，控制本机同一时刻活跃游戏 WSS 会话数。
- `local-backend.log` 属于 `*.log`（已被 `.gitignore` 忽略）；不要用真实生产凭据运行，也不要把日志发给无关人员。

可选排障参数（通过 `application.yml` / 启动参数覆盖；当前默认值来自 `GameSessionProperties`）：

| 配置项 | 默认值 | 何时调整 |
|---|---|---|
| `xyzw.game.command-delay` | `500ms` | 频繁遇到 `200400` 操作太快时增大 |
| `xyzw.game.connect-timeout` | `10s` | 弱网环境可增大，但不要无限等待 |
| `xyzw.game.command-timeout` | `8s` | 服务器响应慢时临时增大；步骤 `timeoutMs` 仍可单独覆盖 |
| `xyzw.game.heartbeat-interval` | `5s` | 仅排障心跳节奏时调整，首选保持默认 |
| `xyzw.worker.lease-duration` | `30s` | 排障租约回收时调整；修改后要同时观察续租日志 |

若 8080 端口被其他实例占用，不要直接杀掉未知进程；先在终端检查：

```powershell
Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue
```

启动成功时，终端应出现 `Task worker started id=...`，Spring Boot 健康探针可访问：

```powershell
Invoke-RestMethod http://localhost:8080/api/v1/meta/health | ConvertTo-Json -Compress
Invoke-RestMethod http://localhost:8080/actuator/health | ConvertTo-Json -Compress
```

预期前者返回统一 `ApiResponse` 且 `data` 为 `UP`（例如 `{"code":"OK","message":"成功","data":"UP","requestId":"..."}`），后者返回 `{"groups":["liveness","readiness"],"status":"UP"}`。PowerShell 7 的 `Invoke-WebRequest -UseBasicParsing` 对 Spring Boot actuator v3 JSON 的 `Content` 可能显示为十进制字节数组，使用 `Invoke-RestMethod` 或 `curl.exe -sS` 可避免误判。若只有前者正常而 Worker 日志缺失，检查 `XYZW_WORKER_ENABLED` 与进程是否读取到了 `application.yml`。

### 2.3 终端 B：启动前端 Vite

首次检出仓库、新建 worktree 或清理依赖后先安装依赖；已有 `node_modules` 时可跳过安装：

```powershell
cd frontend
pnpm install
pnpm dev
```

打开 `http://localhost:5173`。`vite.config.ts` 已将 `/api` 代理到 `http://localhost:8080`；浏览器不要直接打开 8080 的前端路径，也不要把 Access Token 写入 URL。

本地种子管理员（仅 `local` / `test` profile 加载）：

- 用户名：`admin`
- 初始密码：`Admin123456`
- 首次登录后请通过设置页修改密码；生产环境不会自动创建该账号。

先确认工作台能正常加载，再进入 Token 保险箱。

---

## 3. 微信扫码添加测试号（唯一合法途径）

1. 在 `http://localhost:5173/login` 使用本地管理员登录。
2. 进入左侧「Token 保险箱」（路径 `/tokens`）。
3. 点击「微信扫码添加账号」。
4. 用**测试微信**扫描二维码，并在手机端确认登录；二维码创建后约 180 秒有效；进入 `SCANNED` 后至少保留 60 秒，过期时点击「刷新二维码」。
5. 扫码成功后，后端会解析微信下的区服角色并在弹窗中列出；只勾选测试角色，点击「确认加密入库（已选 N 个）」。
6. 入库后回到 Token 列表，确认：
   - 账号状态为活跃；
   - 只显示 `accountName`、`maskedHint` 等摘要，不出现完整凭据；
   - 浏览器 DevTools 的 Network 响应中没有 `token`、`combUser`、`p=` 或 `gameToken` 明文。

禁止事项：

- 不点击/不新增任何手动粘贴 Token、URL 导入、手机号验证码、BIN 文件导入入口；
- 不调用 `/api/hortor-ucenter`；
- 不通过控制台、脚本或数据库导出打印解密后的凭据。

---

## 4. 第一步联调：`role_sync` 核对连通性与线上字段

`role_sync` 是当前基线的只读连通性检查：建立游戏 WSS 会话并发送 `role_getroleinfo`。

1. 进入 `/tasks/templates`，点击「新建模板」。
2. 点击预设「角色连通检查」（或手动填入 `kind = role_sync`、`config = {}`）。
3. 保存模板。
4. 进入 `/tasks/schedules`，点击「新建计划」：
   - 选择刚创建的 `role_sync` 模板；
   - cron 填 `0 0 12 * * *`（Spring 6 段表达式，秒 分 时 日 月 周）；
   - 目标 Token 只选择测试账号；
   - 保存计划。
5. 为避免 cron 稍后自动触发，先点击该计划的「暂停」。
6. 点击该计划的「触发」，确认「立即触发生成 Run？」对话框（会按当前时间生成一条 `PENDING` Run），浏览器应自动跳到 `/tasks/runs/{runId}`。

在 Run 详情页观察日志（SSE 优先，SSE 不可用时自动降级 2 秒轮询）。成功时日志应类似：

```text
Run started by worker worker-... (steps=1, targets=1)
[测试号] 游戏会话就绪 (wss://xxz-xyzw.hortorgames.com/agent)
[测试号] 角色同步成功 name=... lv=... power=...
Step 1 (role_sync) succeeded: game_action=role_sync accounts=1/1
Run finished: SUCCEEDED
```

核对点：

- 日志里的连接地址（`maskedEndpoint`）只保留 `wss://host/path`，**不能带 `?p=` 查询串**；
- 步骤终态为 `SUCCEEDED`，Run 终态为 `SUCCEEDED`；
- 日志中只有 `[账号名]` 与角色摘要，不出现游戏凭据；
- 若失败，按第 7 节错误码表定位，不要重发已标 `UNKNOWN` 的写命令。

### 4.1 核对真实服响应字段

当前批次 `role_sync` 的安全摘要只打印 `name` / `level` / `power`；若要在本地确认后续业务依赖的字段，使用调试器断点或单元测试夹具查看 `role_getroleinfo` 响应，不要把完整响应写入 `task_logs`、浏览器控制台或提交文件。重点确认以下字段存在且类型符合预期：

| 字段 | 用途 | 期望形态 |
|---|---|---|
| `role.dailyTask.dailyTime` | 日常重置边界 | 正数（秒级） |
| `role.dailyTask.complete` | 日常任务进度 | 对象，键为 `completeCondition`，值为整数或 `-1` |
| `role.dailyTask.dailyPoint` / `dailyReward` | 日常宝箱 | 点数 + `{rewardId: boolean}` |
| `role.hangUp.checkTime` / `helpFriend` | 挂机槽位 | 秒级时间 + `{slot, helpTime}[]` |
| `role.statistics` / `role.statisticsTime` | BOSS、招募等当日计数 | 键为活动/统计名，值为计数/时间戳 |
| `role.tower.energy` / `id` | 普通爬塔 | 非负整数 |
| `role.items` | 门票、鱼竿、功法残卷等 | 以物品 ID 为键的库存对象 |
| `presetteam_getinfo` 响应 | 当前阵容 | 需经 BFS 归一化后再读取 `useTeamId` |

若线上字段与文档假设不同，先记录脱敏后的字段名/类型差异并更新本文与 `docs/08-PHASE7-GAME-EXECUTOR-PLAN.md`，不要在代码里打印原始响应。

---

## 5. 第二步联调：`hang_up_claim` 核对挂机加钟与回读

> 此动作会真实领取挂机奖励并尝试补加钟，请只用测试号。

1. 在 `/tasks/templates` 新建模板，使用预设「挂机领奖+加钟」（`kind = hang_up_claim`），配置：

```json
{
  "claimReward": true,
  "fillHelpSlots": true
}
```

2. 在 `/tasks/schedules` 创建单账号计划（与 `role_sync` 相同的 cron 形式即可），保存后先暂停，再点击「触发」。
3. 在 Run 详情观察日志。典型成功日志（账号名与槽位数以测试号实际值为准）：

```text
Run started by worker worker-... (steps=1, targets=1)
[测试号] 游戏会话就绪 (wss://xxz-xyzw.hortorgames.com/agent)
[测试号] 领取挂机奖励 - 成功
[测试号] 角色同步成功 name=... lv=... power=...
[测试号] 挂机槽位 2/4，精准补加钟 2 次
[测试号] 角色同步成功 name=... lv=... power=...
[测试号] 补加钟后服务器确认槽位 4/4
Step 1 (hang_up_claim) succeeded: game_action=hang_up_claim accounts=1/1
Run finished: SUCCEEDED
```

其他合法结果：

- 挂机奖励今天已领/无可领：`[测试号] 领取挂机奖励 - 已跳过 (code=12400000)` 或 `code=3500020`；
- 槽位已满：`[测试号] 服务器确认挂机助力槽位已满 (4/4)，跳过加钟`；
- 槽位数据不完整：`WARN` 日志后跳过加钟，不猜测次数，不继续写 `system_mysharecallback`。

核对点：

1. 先领取 `system_claimhangupreward`，再读取 `role_getroleinfo` 获取 `hangUp`；
2. 槽位计算使用服务端响应时间 `serverTime()`，不是本机时钟；
3. 仅在 `remaining > 0` 时发送 `system_mysharecallback {isSkipShareCard:true,type:2}`；
4. 补加钟后再次读取 `role_getroleinfo`，能看到 `补加钟后服务器确认槽位 ...`；
5. 没有完整凭据或 `?p=` 进入日志。

若只看到 `领取挂机奖励 - 成功` 而没有槽位日志，检查 `fillHelpSlots` 是否被高级 JSON 覆盖成 `false`，以及是否有其他 Run 正占用该账号的会话槽位。

---

## 6. 进阶验证与安全红线抽查

### 6.1 先小范围试跑 `daily_routine`

> 其余 17 类动作的逐批顺序与低风险参数见 §6.1.1。Phase 8 的 P8-1 未完成前保持单 Worker，不在生产流量上执行这些真实写操作。

建议不要在第一天直接打开所有开关。先创建 `daily_routine` 模板，把高风险写操作关闭，仅启用一个低副作用动作（例如 `share: true`），确认服务端快照、错误码与日志符合预期，再逐项开启。至少保持以下原则：

- `arenaEnable` / `bossTimes` 先设为 `false` / `0`，确认基础任务后再打开；
- `openBox`、`blackMarket`、`claimBottle` 等会消耗资源的动作单独验收；
- 任何一次 Run 出现步骤 `UNKNOWN` 后，先在游戏内手动核对状态，再决定下一次计划，不直接重复提交同一模板；
- 观察 `task_claimdailypoint` 只在服务端 `dailyTask.complete` 表示已完成待领时发送；`task_claimdailyreward` 只对达到阈值且未领的宝箱发送。

### 6.1.1 分批放开其余 17 类动作与字段漂移核对

本节对应的代码与预设已在基线 `97e7421` 存在，但 G7 真机只跑过 `role_sync` 与 `hang_up_claim`；其余 17 类必须按以下 4 批在隔离测试小号上逐批放开。每批开始前确认 `XYZW_WORKER_REPLICAS=1`、Token 状态 ACTIVE；每批结束执行 §6.3 两条 SQL 与日志扫描，结果必须为 0。出现 `UNKNOWN` 立即停止，不在游戏内确认前重跑。

| 批次 | 风险 | 动作（共 17 类） | 通过标准 |
|---|---|---|---|
| B1 | 低副作用只读 | `daily_routine`（所有写开关关闭） | 读取官方配置与 `role_getroleinfo`，无写命令，字段可解释 |
| B2 | 基础日常与领奖 | `game_sign_in`、`club_sign_in`、`claim_mail`、`collection_free`、`legacy_claim`、`bottle_claim`、`daily_routine` 基础子集 | 各动作成功或合法幂等跳过；服务端状态一致 |
| B3 | 阵容与战斗 | `climb_tower`、`climb_weird_tower`、`boss_tower`、`camp_challenge`、`daily_routine` 竞技场/BOSS 子集 | 阵容恢复、次数/层数一致、字段无漂移 |
| B4 | 消耗型批量 | `open_box`、`black_market`、`batch_fish`、`batch_recruit`、`black_market_sync`、`redeem_codes`、`daily_routine` 消耗子集 | 小额度成功或合法停止，库存/货币/回读一致 |

**B1 只读 `daily_routine` 模板：**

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

预期日志包含 `官方任务配置就绪 version=... tasks=...` 与 `服务端日常状态 dailyTime=... tasks=... pending=... claimable=... claimed=...`。不得出现商店、领奖、战斗或分享写命令。

**B2 基础动作：**

- `game_sign_in`、`club_sign_in`、`claim_mail`、`collection_free`、`legacy_claim`、`bottle_claim` 先用 `config = {}` 各跑一次；已签到/无奖励/未入团属于合法幂等跳过。
- `daily_routine` 基础子集可从 B1 JSON 只打开：`share:true`、`claimHangUp:true`、`claimReward:true`、`claimBottle:true`、`claimCollection:true`、`clubSignIn:true`、`claimMail:true`、`claimDailyTaskPoints:true`、`claimDailyPointRewards:true`；保持 `arenaEnable:false`、`bossTimes:0`、`dailyBossTimes:0`、`openBox:false`、`blackMarket:false`、`buyGold:false`、`freeRecruit:false`。

**B3 战斗小额度模板（每个代码块可独立复制为对应预设的 config）：**

`climb_tower`：

```json
{"formationId":1,"maxClimb":2,"autoClaimRewards":true}
```

`climb_weird_tower`（先关闭免费能量、合成与任务）：

```json
{"formationId":1,"maxClimb":2,"claimFreeEnergy":false,"mergeItems":false,"maxMergeRounds":1,"autoClaimTasks":false}
```

`boss_tower`：

```json
{"towerRange":"auto","bossCount":1,"boxCount":1}
```

`camp_challenge`：

```json
{"formationId":1,"maxChallenges":1,"claimTasks":false}
```

`daily_routine` 战斗子集在 B2 基础上设置 `arenaEnable:true`、`arenaMaxBattles:1`、`bossTimes:1`、`dailyBossTimes:1`；竞技场仅在会话 `serverTime()` 的 UTC+8 `[06:00, 22:00)` 内执行，窗口外应跳过。战斗结束核对日志中的恢复阵容与 `presetteam_getinfo` 一致。

**B4 消耗型小额度模板（每个代码块可独立复制为对应预设的 config）：**

`open_box`：

```json
{"itemId":2001,"number":1}
```

`batch_fish`：

```json
{"fishType":1,"count":1,"claimExchange":false}
```

`batch_recruit`：

```json
{"recruitType":1,"count":1}
```

`black_market_sync`（只同步一项测试目标，写后必须回读相等）：

```json
{"purchaseItemList":[{"itemId":2002,"discount":10}]}
```

`redeem_codes`（仅使用真实测试码时执行；不得把真实码提交到仓库）：

```json
{"codes":["TEST-ONLY"],"platformType":"h5"}
```

`black_market`：

```json
{}
```

`redeem_codes` 日志只能出现脱敏后的码摘要；如果离线没有真实测试码，保留为「待有测试码验证」，不要用生产码替代。`black_market` 会按当前游戏内采购清单执行，先用低价值测试号核对库存/货币变化；`black_market_sync` 若目标与服务器清单相同应跳过下发。

**真实服字段核对记录表：**

| 响应/字段 | 要核对什么 | 实测（只填脱敏结论） | 缺失/漂移处置 |
|---|---|---|---|
| `role_getroleinfo.role.dailyTask.dailyTime` | 正数秒级时间；与 `serverTime()` 关系 | B1 实测类型匹配：正整数秒（2026-12-20） | 缺失/非正数：停止日常补差 |
| `role.dailyTask.complete` | 键为 `completeCondition`，值为整数/`-1` | B1 实测类型匹配：10 个官方条件均可解码（9 已领/1 未完成，2026-12-20） | 结构异常：停止写操作并记录 |
| `role.dailyTask.dailyPoint` / `dailyReward` | 点数与已领映射 | B1 关闭领奖未读取，待 B2 | 与官方配置不符：停止领奖 |
| `role.hangUp` | `checkTime`、`helpFriend` 与槽位 | 待填 | 缺失：跳过加钟 |
| `role.statistics` / `statisticsTime` | 当日计数与重置时间 | 待填 | 缺失：相关动作失败 |
| `presetteam_getinfo` | BFS 归一化后的 `useTeamId` | 待填 | 无法解析：跳过战斗并尝试恢复 |
| `evotower_getinfo` | 能量、`towerId`、章节奖励、`taskClaimMap` | 待填 | 任务映射缺失：跳过任务领奖 |
| `club_getinfo.siege` | `taskProgress`、`taskClaimedMap` → 可领 `confId` | 待填 | 缺字段：当前实现警告并跳过领奖；记录后修实现/文档 |
| `bosstower_getinfo` | 当前 `towerId` 与允许层范围 | 待填 | 范围异常：停止 |
| `store_getpurchase` | `purchaseItemList` 的 itemId/折扣/排序回读 | 待填 | 回读不一致：Run 失败且不重写 |

记录时只填写字段名、类型是否匹配与影响，不把完整响应、账号凭据、URL query、`combUser` 或兑换码原文写入日志、Run 评论或提交文件。每批结束重新执行 §6.3；发现任何敏感命中立即停止测试。

### 6.2 取消与中断

可在较长动作（爬塔/批量钓鱼）运行中，在 Run 详情点击「取消 Run」并确认。预期：

- Run 变为 `CANCELED`，当前步骤为 `CANCELED`；
- 循环在下一次 `StepContext.checkActive()` 或可中断等待处停止；
- 若此前切换过阵容，`finally` 仍尝试恢复原阵容，并在日志中记录结果；
- 已写出的命令若恰好结果未知，按 `UNKNOWN` 处理，不自动重试。

### 6.3 凭据零泄露核验

先确认本地依赖容器处于运行状态，再执行以下只读 SQL；两条都应输出 `0`：

```powershell
docker compose -f compose.dev.yaml exec -T postgres psql -U xyzw -d xyzw_helper -Atc "SELECT count(*) FROM task_logs WHERE message ~ '(\?p=|&p=|combUser|credential=)' OR message ~ 'wss?://[^ ]+\?';"
docker compose -f compose.dev.yaml exec -T postgres psql -U xyzw -d xyzw_helper -Atc "SELECT count(*) FROM audit_logs WHERE detail::text ~ '(\?p=|&p=|combUser|credential)' OR detail::text ~ 'wss?://[^ ]+\?';"
```

再检查本地后端日志（若启动时使用了第 2.2 节的 `Tee-Object`）：

```powershell
Select-String -Path .\local-backend.log -Pattern '\?p=', 'combUser', '"credential"', 'wsUrl'
```

预期没有输出。若出现匹配，立即停止测试，直到定位并清理日志/代码路径；不要用“只是本地”作为例外。

### 6.4 全量门禁复跑

完成代码实现或修改后，从仓库根目录执行：

```powershell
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
```

如果后端新增/变更 REST 接口（例如 Token 连通性探活端点），还需启动 local 后端并认证后重新导出 `GET /v3/api-docs` 到 `docs/api/openapi-v1.json`，然后执行：

```powershell
cd frontend
pnpm generate:api
cd ..
```

确认 OpenAPI 与 `frontend/src/types/api.gen.ts` 的 diff 一起提交。

---

## 7. 常见故障与错误码速查表

| 症状 / 错误 | 可能原因 | 检查与处置 |
|---|---|---|
| Run 一直 `PENDING`，没有 Worker 日志 | 启动后端时未设置 `XYZW_WORKER_ENABLED=true`，或 Worker 进程未启动 | 确认终端出现 `Task worker started`；重启带 Worker 的进程；不要重复触发同计划时间造成 `TASK_RUN_DUPLICATE` |
| WSS 连接失败，日志提示 `主机不在允许白名单内` | 凭据中的 `wsUrl` 指向非白名单主机，或本地覆盖了 `xyzw.game.ws-base-url` | 不改动安全白名单；核对 `xyzw.game.ws-base-url` 与 `xyzw.game.allowed-ws-hosts`；测试环境只能显式加入受控主机 |
| `200760` / 会话失效 | 微信登录失效、异地登录或会话被踢 | 在 Token 保险箱用微信扫码重新获取测试号；不要复制旧 Token 手工导入；检查是否被其他客户端顶号 |
| `200400` 操作太快 | 命令间隔过短或短时间批量过密 | 增大 `xyzw.game.command-delay`（例如 1000ms）；等待后重新按服务端快照补差，不盲目重发未知结果 |
| `1500040` 上座塔奖励未领取 | 有层奖励未领取，服务端拒绝继续 `fight_starttower` | 先执行 `tower_claimreward`（rewardId 由当前层数推导）；刷新 `role_getroleinfo` 后再继续 |
| `12200020` 怪异塔章节奖励未领 | `evoTower.towerId` 已过章节但 `rewardTowerId` 未追上 | 先 `evotower_claimreward` 补领到当前章节，再重读 `evotower_getinfo`；补领失败则停止 |
| 日志显示 `Step ... UNKNOWN; not retrying` | 命令已写入 WebSocket 后超时/断连，结果不确定 | 不再点触发重试；游戏内人工核对（或等待下一轮服务端快照）；把该 Run 作为人工核查记录 |
| 黑市清单回读不一致 | `store_setpurchase` 未生效，或配置去重/折扣规范化不一致 | 检查 `store_getpurchase` 返回与目标 `purchaseItemList` 的排序、`itemId`、`discount`；同步动作只允许一次写入后回读校验，不自动重写 |
| Token 保险箱提示扫码过期 | 二维码创建后 180 秒有效（扫码后保底 60 秒），且标签页隐藏时暂停轮询 | 回到弹窗点击「刷新二维码」或重新打开弹窗；不要手工输入 Token |
| `401/403` 或 SSE 无日志 | 登录态/权限/代理问题 | 重新登录；确认 Vite `/api` 代理指向 `localhost:8080`；看 Network 与后端 `local-backend.log`，不要把 Access Token 放进 URL |
| `UNKNOWN` 后想“再跑一次” | 误把写命令当作可重试 | 禁止自动重试；先确认游戏内真实状态，再由用户决定新 Run |

---

## 附：安全完成标准

一次真机联调完成，不以“页面有日志”作为唯一标准，而是同时满足：

1. 测试号通过微信扫码入库，浏览器未接触明文凭据；
2. `role_sync` 成功，日志连接地址已脱敏且无 `?p=`；
3. `hang_up_claim` 以服务端槽位与回读为准；
4. 取消/失败场景不产生自动重发；
5. 第 6.3 节 SQL 与本地日志扫描均无命中；
6. 没有 `git push`、没有部署上线、没有修改旧仓库。
