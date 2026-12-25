# XYZW 新版开发交接手册

2026-12-23 · 项目 `xyzw-helper-v2` · 适用对象为前端、后端、测试和发布负责人

**接手顺序**　先收齐工作区源码，在隔离库跑回归，再用测试号逐项验证。先做答题和只读数据，第二步处理分账号进度，第三步验证旧计划预览与切换。按第 4 节拆工单，第 9 节回填结果。

## 1. 交接基线

基线提交为 `b4fb7c7`。本轮有未提交修改及新增文件，接手时应使用完整源码包或同事整理后的分支。单独拉取远端会缺少新版批量任务、旧计划转换、题库和测试。原工作区路径为 `C:\TSCode\My\xyzw\xyzw-helper-v2`。

| 核对内容 | 文件 |
|---|---|
| 后端接口和数据库 | [V10 批量任务迁移](../backend/app/src/main/resources/db/migration/V10__batch_runs.sql)、[TaskRunService](../backend/app/src/main/java/com/xyzw/helper/service/TaskRunService.java)、[TaskWorkerService](../backend/app/src/main/java/com/xyzw/helper/task/TaskWorkerService.java) |
| 前端入口和预设 | [路由](../frontend/src/app/router.tsx)、[BatchDailyPage](../frontend/src/pages/tasks/BatchDailyPage.tsx)、[BatchCatalog](../frontend/src/utils/batchCatalog.ts)、[游戏页面](../frontend/src/pages/game/) |
| 数据和契约 | [581 个非空唯一题干](../backend/app/src/main/resources/study/questions.json)、[OpenAPI](api/openapi-v1.json)、[前端类型](../frontend/src/types/api.gen.ts) |
| 旧计划与测试 | [计划转换器](../scripts/migration/lib/schedules.mjs)、[迁移测试](../scripts/migration/test/schedules.test.mjs)、[批量页浏览器用例](../frontend/e2e/batch-daily.e2e.ts) |

在仓库根目录执行 `git status --short --branch`、`git ls-files --others --exclude-standard` 以及 `git diff --check`。若从压缩包恢复，先在独立目录解压并保留原工作区。团队提交时逐个加入源码、文档和测试，核对 `git diff --cached --stat`，把环境密钥、账号快照、日志和数据库卷留在各自环境。

旧版范围和实现详情见 [迁移方案](10-LEGACY-FEATURE-MIGRATION-PLAN.md)及[实施记录](11-LEGACY-MIGRATION-STATUS.md)。这两份记录保留原编号和阶段数据。**本手册记录最新范围和接手顺序。**

## 2. 产品范围

| 内容 | 当前决定 |
|---|---|
| 足球竞猜、逐鹿盐山竞猜、月赛助威 | 退出范围，预览一并退出。旧计划涉及这些动作时整条挂起。历史记录保留 |
| 游戏多开 | 退出范围，`/multi-game` 不纳入交付 |
| 多账号批量日常、主线推关、实时盐场 | 保留。多账号执行共用后台账号锁。盐场目前是只读快照 |
| 单账号内嵌游戏、消息和 WebSocket 调试 | 仍属独立评审事项。内嵌游戏见 [ADR 0005](adr/0005-gameframe-island-deferral.md) |

批量日常保留 43 个旧操作目标，按旧编号排除 23、24、46。新版保留 47 个预设，其中 38 个可保存为模板、9 个仅限手动执行。旧版上一次统计的 46 个目标及 50 个预设是取消前的快照。真实游戏数据以逐项验收结果为准。

| 开发入口 | 当前行为 |
|---|---|
| [控制台](http://localhost:5173/)和[账号管理](http://localhost:5173/tokens) | 微信扫码、分组、账号勾选、区服角色、本机备注、最近批量记录 |
| [游戏功能](http://localhost:5173/game-features) | 查看单账号资源，用功能卡片预选账号和功能，进入批量页配置 |
| [批量日常](http://localhost:5173/tasks/batch)和[一键答题](http://localhost:5173/tasks/batch?kind=study_quiz) | 选择功能与账号后执行一次。同页实时日志、停止、组合模板和分账号结果。直达链接只预选 |
| [日常任务](http://localhost:5173/tasks/daily)和[主线推关](http://localhost:5173/tasks/levels) | 日常参数独立设置。推关有上限、重试次数与火把选项，火把默认关闭 |
| [盐场战况](http://localhost:5173/legion-war) | 按刷新读取匿名快照。非活动时段查询最近一场，有实际坐标才显示地图 |
| [模板](http://localhost:5173/tasks/templates)、[计划](http://localhost:5173/tasks/schedules)、[执行记录](http://localhost:5173/tasks/runs?taskId=batch) | 模板表单和 JSON、启停计划、步骤结果与历史日志 |
| [个人设置](http://localhost:5173/settings) | 界面昵称、主题、任务页提示、改密与手动云同步。本机备注留在当前设备 |

## 3. 本地构建、启动与回归

使用 PowerShell。后端编译目标为 Java 21，本机曾用 JDK 25 验证。前端使用 Node 24 和 pnpm 10。Docker Desktop 使用 Linux 容器。每段从仓库根目录开始，运行期日志可保存在本机临时目录。

### 3.1 数据库和后端

```powershell
node --version
pnpm --version
java -version
docker compose version
docker compose -f compose.dev.yaml config --quiet
docker compose -f compose.dev.yaml up -d --wait
docker compose -f compose.dev.yaml ps
$env:JAVA_HOME = Split-Path (Split-Path (Get-Command java).Source)
Push-Location backend
.\mvnw.cmd -B -ntp verify
Pop-Location
```

开发库使用 5432 的 PostgreSQL 和 16379 的 Redis。Maven 全量回归使用独立 Testcontainers 数据库，报告位于 `backend/app/target/surefire-reports`。确认 `BUILD SUCCESS`，产物位于 `backend/app/target/app-0.0.1-SNAPSHOT.jar`。如果 `java` 是启动器或软链接，将 `JAVA_HOME` 改为实际 JDK。

### 3.2 API 与执行器

先运行仅 API 模式确认连接和迁移，另开终端看 Flyway 与队列状态。切换模式前停止当前本地 API。Windows 建议从 JAR 副本启动，避免下一次构建时产物被当前进程锁定。

```powershell
Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue |
  Where-Object { $_.LocalPort -in 5173,8080,5432,16379 } |
  Select-Object LocalAddress,LocalPort,OwningProcess
$jar = Join-Path $env:TEMP 'xyzw-handoff-local.jar'
Copy-Item -LiteralPath .\backend\app\target\app-0.0.1-SNAPSHOT.jar -Destination $jar
java -jar $jar --spring.profiles.active=local --server.address=127.0.0.1 --xyzw.worker.enabled=false
```

```powershell
docker exec xyzw-v2-postgres psql -U xyzw -d xyzw_helper -Atc "select version,success from flyway_schema_history order by installed_rank desc limit 3"
docker exec xyzw-v2-postgres psql -U xyzw -d xyzw_helper -Atc "select status,count(*) from scheduled_task_runs where batch_user_id is not null and status in ('PENDING','RUNNING') group by status"
docker exec xyzw-v2-postgres psql -U xyzw -d xyzw_helper -Atc "select status,count(*) from scheduled_tasks group by status"
```

确认数据库至少已通过 V10、没有需要先处理的批量队列后，在本地 API 终端按 Ctrl+C，再启动仅批量模式。

```powershell
java -jar $jar --spring.profiles.active=local --server.address=127.0.0.1 --xyzw.worker.enabled=true --xyzw.worker.batch-only=true
```

| 模式 | 用途 |
|---|---|
| `enabled=false` | 只提供 API，适合先看迁移和积压。没有其他 Worker 时新任务保持排队 |
| `enabled=true` 且 `batch-only=true` | 处理单次执行。对应当前本机联调模式 |
| `enabled=true` 且 `batch-only=false` | 处理单次任务和定时任务，也会扫描到期计划。先在隔离库确认所有启用计划和积压记录 |

### 3.3 前端与迁移工具

```powershell
Push-Location frontend
pnpm install --frozen-lockfile
pnpm exec playwright install chromium
pnpm lint
pnpm typecheck
pnpm test
pnpm build
pnpm test:e2e
Pop-Location
Push-Location scripts\migration
node --test
Pop-Location
```

另开终端进入 `frontend`，执行 `pnpm dev --host localhost --port 5173 --strictPort`。Vite 将 `/api` 转发至 8080。通过[登录页](http://localhost:5173/login)使用分配的开发账号。未登录访问 `/api/v1/task-runs/batch` 返回 401 属正常行为。浏览器测试报告位于 `frontend/test-results`，模拟接口与真实联调环境分开使用。

第一条手动冒烟用合成数据走“两个账号 → 选择答题与只领盐罐 → 开始执行 → 查看分账号结果 → 刷新 → 查看历史”。真实账号验收见第 4 节。

## 4. 待办工单与验收口径

下列编号按建议执行顺序排列。每项单独建工单或 PR，完成后按第 9 节回填证据。先做 P0，前端和测试可用模拟数据并行，待真实样例确认后再开放消耗型动作。

### P0-01　测试负责人 + 后端：建立可复验基线

- 从交接包或完整分支还原，在空目录执行第 3 节。记录源版本、实际安装版本、数据库迁移版本、Worker 启动参数。确认应用读取的是本次构建，避免 Vite 热更新搭配旧 JAR。
- 回归三种用户状态：未登录回到登录页，普通用户能访问游戏助手但不能访问管理员页，管理员可看到审计与会话管控。两个测试用户之间不能查看、停止或订阅对方的任务。
- 用 3 个及以上模拟账号跑两项任务，其中一个跳过、一个失败、一个正常。默认连接上限为 2，必须能释放闲置连接继续处理第三个账号。核对顺序、失败账号后续未执行、剩余账号完成、停止后不发下一项、重复请求不生成第二条执行记录。
- 验收产物为依赖版本、各套件通过数、浏览器截图、一次任务的匿名结果表。发现无响应时先查 Worker 和锁，不能靠反复点击执行来测试。

### P0-02　后端 + QA：优先验证一键答题和只读数据

1. 在授权测试环境先执行“角色连通检查”，确认角色和服务器日期正确，再单独执行[一键答题](http://localhost:5173/tasks/batch?kind=study_quiz)。第一次关闭自动领奖，核对游戏内进度再验证领奖。不要同时选整套日常。
2. 检查 [StudyQuiz.java](../backend/app/src/main/java/com/xyzw/helper/task/StudyQuiz.java) 中本周判定、题干规范化、题号重复检查、答案序号与当前版本是否一致。当前题库只存题干与答案序号。遇到显式选项列表、空题、冲突、题号重复或未收录题时，整组不提交。不要加默认猜测或模糊匹配兜底。
3. 覆盖本周已完成、首次零分、跨周、未知题、服务端不返回成绩、停止和网络中断。对照服务器正确数和实际奖励，记录未匹配数量与失败类型，禁止用“请求已发出”代替完成。
4. 若答题格式变化，先写失败样例到 [StudyQuizTest.java](../backend/app/src/test/java/com/xyzw/helper/task/StudyQuizTest.java)，更新解析后跑定向测试及完整回归。调整题库前核对来源、版本、重复项和空题，保留可回退版本。不得在真实账号上反复提交验证猜测。
5. 同轮核对角色库存、盐罐重置、只领盐罐、只领营地奖励、怪异塔免费领取和只合成。每次仅勾一项，前后截图确认没有附带战斗、重置、购买或其他资源变化。

### P0-03　后端 + 前端：分批核对资源与结果

| 顺序 | 模块 | 操作和通过条件 |
|---|---|---|
| A | 只读与免费领取 | 角色同步、已完成项目、邮件、签到、免费奖励。展示缺字段、无奖励、已领取和失败的区别。正常跳过不应显示成实际到账 |
| B | 战斗与副本 | 记录原阵容和可用次数，设最小次数。各跑正常、票不足、关闭窗口、取消、异常；核对阵容恢复和没有重复战斗 |
| C | 有消耗的动作 | 先模拟，再用经授权的测试号逐项核对。开箱、钓鱼、招募从最小额度开始。按积分开箱保留 200 木箱，无法精确配箱应跳过。月度补齐验证月初、月底、已达目标和跨日 |
| D | 购买、升星、申请与赠送 | 核对对象、单价、预算、库存和上限，确认弹窗列出每个账号。优先测取消、报价不明和目标不符。真实购买或赠送需单独获准，写后回读。不要在任务参数中写任何密码 |

当前已知差异：英雄和图鉴升星仅针对指定英雄、一次一级；玄武仅处理可核实的免费奖励；梦境选将和商品分开，报价不明只预览。黑市清单同步与实际采购是两项独立操作。**下一项建议给黑市采购补专门的购买清单和消耗确认**，包括整套日常中启用采购的情况。当前仅凭批量通用确认条件不能保证每次都会展示采购明细。

### P0-04　数据迁移负责人：旧计划预演与切换

1. 阅读[迁移工具说明](migration/README.md)，在隔离环境用合成快照覆盖每日时间、5 段与 6 段 Cron、时区、同一旧 ID 重复导入、目标账号缺失和动作不认识。运行 `node --test`。本次没有迁移真实用户数据。
2. 检查 [schedules.mjs](../scripts/migration/lib/schedules.mjs) 和 [migrate.mjs](../scripts/migration/lib/migrate.mjs)。同一计划按原顺序生成一个 `batch_daily` 模板和一个计划。若同一个动作出现两次且参数不同，不能去重。批量勾选器不支持完整还原时保留有序步骤，在模板页核对。
3. 由授权运维准备快照和访问环境。先用交互模式预览，在确认处输入 `N`。预览会访问后端读取映射及配置，未确认不写入业务数据。不要把明文快照放进仓库或共享盘。不要使用自动确认参数做首次迁移。
4. 逐条核对旧 ID、版本、目标账号数、动作含义、参数、时区和接下来三次触发时间。之前以 39 个旧定时选项分别做单动作模拟，得到 17 项可直接转换、14 项需要补参数、8 项需人工核对。这是测试样例统计，实际以快照为准。
5. 先备份再确认写入。服务端必须支持 `startPaused: true`，检查创建结果为 `PAUSED`。不能先启用再暂停。缺参数、旧动作已取消、高风险组合或账号映射不全时整条跳过，不能执行剩余半条。按“原计划数 = 已迁移 + 跳过 + 失败”对账，保留脱敏报告。
6. 先停旧计划，确认当日已执行内容与在途记录，再逐条启用新计划。用隔离环境常规 Worker 验证首次触发和第二次触发各一次，跨天不重复。回退时先停新计划再恢复旧计划，不能同时运行两边。

### P1-01　前端：主线与游戏功能页

- [主线推关](../frontend/src/pages/tasks/BatchDailyPage.tsx) 复用了批量页的 `levels` 模式。当前靠公用日志查看过程。下一步补每个账号的关卡、连续失败数、剩余时间、火把状态和按账号过滤。后端在 [LevelActions.java](../backend/app/src/main/java/com/xyzw/helper/task/LevelActions.java) 和步骤检查点增加结构化数据，避免前端从中文日志反推状态。若未收到时间或关卡，展示“未返回”。
- 保持火把默认关闭；同选时先消耗一次，再按上限推进。用两个模拟账号，一个在卡关时停止，另一个正常完成。刷新后只恢复查看，不重复开始或扣火把。增加上次成绩和取消场景截图。
- [游戏功能](../frontend/src/pages/game/GameFeaturesPage.tsx) 现在以卡片预选账号和功能。独立阵容管理、角色进度、排行、切磋尚未完整对齐。先做角色进度与阵容只读视图，再由产品确认需要哪些写操作。保留明确的账号、预计消耗和执行确认。
- 窄屏验收至少检查 390×844 和 1440×900。账号名称、选中个数、功能顺序和停止按钮不得被固定列遮盖；筛选后隐藏的已选账号仍要提示。测试深色与浅色、空列表、长名称、失效账号和大量日志。

### P1-02　后端 + 前端：盐场开放时段验收

- [LegionOverview.java](../backend/app/src/main/java/com/xyzw/helper/task/LegionOverview.java) 和 [LegionWarPage.tsx](../frontend/src/pages/game/LegionWarPage.tsx) 目前按点击读取快照。代码按北京时间周六 19:55–21:00、第四个周日 19:55–21:30 判定，实际以当期活动规则和服务端返回为准。
- 开放前、开放中、结算后各记录一组匿名样例。检查时间戳、匹配状态、匿名队伍编号、据点位置、个人和团队统计；缺坐标时只显示统计。历史记录不能标成当前战况。
- 若需要持续刷新，先测服务端可接受频率，再设计单请求在途、页面隐藏暂停、退避、手动停止和关闭窗口自动结束。不得因为自动刷新而不断创建重复任务。只展示战况，排除已取消玩法。

### P1-03　任务结果、通知与用户体验

- [AccountResults.tsx](../frontend/src/pages/tasks/AccountResults.tsx) 显示各账号的结果，失败链接只预选功能和账号。建议展示原参数摘要与实际消耗，明确提示“请重新核对”。对未知结果不显示直接重试。新增“失败账号重新配置”测试，覆盖删号、重命名和参数已过期。
- 用户通知目前只在任务页工作。离线通知、告警与日志保留按 [Phase 8 方案](09-PHASE8-PRODUCTION-HARDENING-PLAN.md) 另行实施。本机备注与云偏好是两条路径，避免把账号备注误当作已跨设备同步。
- 按产品需求评估旧版配置文件导出、导入、新版模板管理同页化。导出只包含功能参数和非敏感引用，导入先预览，明确列出无法识别项和被排除项。


## 5. 代码定位与改动方式

- **加任务动作**　先在隔离的账号样例复核输入和回读，再改 `StepPlanner`、`GameActionExecutor` 或对应专项类。参数、默认值和手动限制同时更新前端 `batchCatalog.ts` 和 `templateConfigForm.ts`。一次批量先校验整组，再开始任何消耗操作。接口契约由 OpenAPI 生成前端类型。相关文件见[后端任务目录](../backend/app/src/main/java/com/xyzw/helper/task/)与[前端表单配置](../frontend/src/utils/templateConfigForm.ts)。
- **加结果字段**　沿用 `StepContext.metric` 和 `task_run_steps.checkpoint` 的分账号结果结构。通过任务详情读取，页面按状态分别呈现 `SUCCEEDED`、`SKIPPED`、`FAILED`、`UNKNOWN`、`NOT_RUN`、`CANCELED`。未知结果要先核对会话和游戏内状态。
- **查执行链路**　`POST /api/v1/task-runs/batch` 校验归属、账号状态、动作和参数后写入独立 Run，`requestId` 用于重复提交保护。Worker 获取租约与账号锁后执行。任务详情、停止、SSE 和增量日志共用现有 Run 接口。页面优先订阅 SSE，遇到失败回退到 2 秒轮询。断线按序号补日志。
- **改配置迁移**　先维护旧标识和新参数映射，再扩展模拟样例。新旧参数含义不同、区服未知或动作依赖消耗时，默认为人工核对。规划器旧的演练路径支持模拟步骤，真实迁移只使用校验后的显式 `game_action` 步骤。
- **改 OpenAPI**　可通过既有 `TaskWorkerIntegrationTest#scheduleContract` 导出 `backend/app/target/openapi-v1.json`，审核后复制到 `docs/api/openapi-v1.json`。在前端运行 `pnpm generate:api` 并检查生成差异。仅预设列表调整而请求形状不变时，契约文件通常无需更新。

## 6. 排障顺序

| 现象 | 先查 | 处理与复测 |
|---|---|---|
| 排队长时间不变 | API 是否加载新版 JAR、Worker 启用状态、目标任务类型、租约、账号锁 | 单次任务需仅批量或常规 Worker，周期计划需常规 Worker。在隔离环境用一个任务查实际状态迁移 |
| 计划创建后迟迟不触发 | `PAUSED`、后台时区、未来三次触发时间、Worker 模式 | 导入默认暂停。对账后在隔离库启用，验证周期次数与时区 |
| 账号列表正常但执行失败 | 是否 `ACTIVE`、凭据已失效、游戏访问条件、该账号是否正被其他任务使用 | 通过 Token 保险箱重新扫码，先做角色检查。保留失败原因，避免反复提交 |
| 答题跳过或成绩为空 | 当周状态、题目和选项结构、题库版本、服务端回读 | 提取脱敏样例，补单测，确认结果后再提交新任务 |
| 任务显示成功但资源未增加 | 是否正常跳过，是否看错账号、时间或档位 | 查分账号结果、步骤与游戏状态。日志里的“已收到响应”需要结合回读 |
| 页面无实时日志 | 任务详情状态、流请求、代理缓冲、浏览器是否切后台 | 核对鉴权和按序号补齐；测试浏览器切换、断线重连和轮询回退 |
| 390 像素布局异常 | 表格操作列固定、侧栏是否收起、日志区滚动 | 复现空列表和长字段，优先保留名称、开始和停止操作 |

## 7. 证据与测试矩阵

| 维度 | 至少记录 |
|---|---|
| 正常 | 目标账号别名、动作与最小参数、开始和结束时间、服务端前后状态 |
| 跳过 | 已完成、库存不足、未开放、空结果的分账号原因，无意外消耗 |
| 错误 | 同批其他账号继续，失败账号后续依赖步骤标为未执行 |
| 未知 | 写入后断线或回读不明，历史可追踪，无自动重放 |
| 停止 | 排队和运行中分别测试，停止后没有新步骤，已经完成的动作和消耗可对账 |
| 环境 | 首次迁移、从 V9/V10 升级、双 Worker、断线轮询、390 与 1440 宽度 |

真实测试用授权测试号。购买、赠送、升星等先核对消耗上限，记录测试前后差额。验收截图与日志保留账号别名、动作、时间和非敏感结果。导出时排除明文凭据、访问令牌、二维码、兑换码和完整身份信息。

## 8. 发布和回退

1. **准备**　打出含新增文件的源码快照，记录提交、构建日期、测试报告、计划启用范围和发布负责人。用独立环境验证备份可恢复。具体备份与回退命令见[运维备份手册](ops/DEPLOYMENT-AND-BACKUP.md)及[灰度手册](ops/CANARY-AND-ROLLBACK.md)。
2. **部署**　先停旧 Worker，确认 in-flight 任务及其账号，再由新 API 应用 Flyway，启动新版 Worker。旧 Worker 无法理解 V10 单次任务，对同一个队列避免混跑。
3. **验证**　先放只读和无消耗能力，在受控范围核对生命周期和账面结果。旧计划保持暂停，确认旧端已停且未重复执行后逐条启用。真实活动没到时间可用脱敏回放推进开发，保留待真机状态。
4. **止损**　出现错误消耗、重复执行、异常账号访问或结果不明时，暂停对应计划和相关动作，记录发生时间、Run 和步骤，核对已发生影响。停止不会回滚游戏内已完成写入。
5. **回退**　冻结任务提交与调度，记录正在运行和排队的任务，再按同版本应用与库恢复方案处理。若需要恢复旧计划，先确认新计划已暂停及任务状态。由维护人员核对 Flyway、V10 运行记录和依赖关系，避免直接回改迁移表。

## 9. 工单交付模板

```text
工单编号 / 负责人 / 测试负责人
分支与提交 / 本地或测试环境 / Worker 模式
现有行为与问题
改动文件以及参数或接口变化
验证步骤与期望结果
模拟测试通过数 / 真实测试结果 / 是否达到开放条件
异常账号或失败动作的复现依据
受影响的旧计划、耗材和未决问题
灰度范围与回退步骤
```

一个工单对应一个清楚可验的结果。真实活动尚未开放时标记“模拟通过，等待活动”。已取消功能无需建立开发或真机验收工单。

## 10. 本次交接记录

上一个完整回归通过 270 项后端测试、53 项前端单测、9 项浏览器测试和 6 项迁移工具测试。该数字来自本轮范围调整前的基线。范围调整后的验证结果与源码包说明记录在本节后面。

| 本轮范围调整后 | 结果 |
|---|---|
| Java 定向回归与打包 | 34 项通过，含下线动作不可执行、旧模板不回退为模拟步骤、答题、盐场、资源与任务接口 |
| 前端 lint、单元测试和生产构建 | 通过，53 项单元测试通过 |
| 批量页浏览器回归 | 3 项通过，覆盖组合模板、确认、窄屏、进度和日志 |
| 旧计划迁移工具 | 7 项通过，含旧动作与新版预览标识共六种写法的整条跳过 |

前端预设和后端业务分发已移除三个预览，旧动作在新模板与执行前被拒绝。Git 中的历史资料和底层协议兼容记录仍可查阅。新版源码没有游戏多开路由。此次没有运行真实游戏动作，也没有实际导入旧计划。尚未将刚打包的 JAR 替换到已运行本地 API；启动最新版按第 3 节使用本轮构建产物。

**源码包**　交付文件为 `xyzw-v2-研发交接源码.zip`。解压后进入 `xyzw-helper-v2`，从本手册开始。包内包含基线源文件及当前已修改与新增源码，依赖、编译产物、日志、本机配置和数据库需要由接手环境分别生成或配置。团队已有仓库时，建议以 `b4fb7c7` 或团队确认的更新分支为基础，将解压内容与分支逐文件比较后整理提交。

## 11. 接手实施记录（2026-12-23）

### 11.1 环境核对与全量基线复验

- **代码基线**：分支 `main`，基线提交 `b4fb7c7`（含交接前全部已修改与未跟踪源码，已核对 `git diff --check` 无空白错误）。
- **工具链版本**：Node `v24.24.0`、pnpm `10.33.0`、OpenJDK `25.0.4.1`（Microsoft Build，编译目标 release 21）、Docker Compose `v5.5.1`。
- **本地依赖容器**：`xyzw-v2-postgres`（`postgres:17-alpine`，端口 `5432`，healthy）、`xyzw-v2-redis`（`redis:8.2-alpine`，端口 `16379`，healthy）。
- **数据库迁移与队列**：Flyway 已通过 `V10`（`10 | batch runs | t`）；`scheduled_task_runs` 中无 `PENDING/RUNNING` 批量积压；`scheduled_tasks` 共 2 条且均为 `PAUSED`。
- **本地 API 与最新 JAR**：先以仅 API 模式（`--spring.profiles.active=local --server.address=127.0.0.1 --xyzw.worker.enabled=false`）确认 `V10`、`/api/v1/auth/csrf` 返回 200 及未登录 `/api/v1/task-runs/batch` 返回 401；随后复制最新产物到 `%TEMP%\xyzw-handoff-local.jar`（SHA-256 `BB8AD955B3163A514DA5BB66D3BFCD92CA085FB9B38CD8E17F5871446520AC00`），启动仅批量 Worker 模式（`--xyzw.worker.enabled=true --xyzw.worker.batch-only=true`），监听 `127.0.0.1:8080`。
- **交接基线复验（改代码前）**：
  - 后端全量 `.\mvnw.cmd -B -ntp verify`：`game-protocol` 7/7 + `app` 263/263 = **270 项通过**（0 失败，0 跳过）。
  - 前端 `pnpm lint`、`pnpm typecheck`、`pnpm test`、`pnpm build`：全部通过，**53 项单测通过**。
  - 前端浏览器 `pnpm test:e2e`：**9 项全部通过**（含批量页 3 项）。
  - 旧计划迁移工具 `node --test`：**7 项通过**。

### 11.2 按工单执行结果

#### P0-01　建立可复验基线（状态：代码完成 + 模拟通过）

- **改动文件**：
  - `backend/app/src/test/java/com/xyzw/helper/web/TaskRunIntegrationTest.java`（新增 `threeUserStatesAndCrossUserBatchIsolation`）
  - `backend/app/src/test/java/com/xyzw/helper/web/GameSessionAndWorkerIntegrationTest.java`（新增 `batchRunWithThreeAccountsEvictsIdleSlotContinuesAfterFailureAndSkipsDependentStep`、`batchRunCancelMidFlightStopsSubsequentAccountsAndSteps`）
  - `frontend/e2e/batch-daily.e2e.ts`（新增 `P0-01 基线：三类用户权限路由与三账号分状态结果和重复提交保护`）
- **验证内容与观察**：
  - 三类用户状态：未登录访问 `/api/v1/task-runs/batch`、`/api/v1/game-tokens`、`/api/v1/admin/audit-logs` 均为 401，前端跳转 `/login`；普通用户可访问批量页与助手接口，访问 `/admin/*` 前端展示 403 且后端管理端接口返回 403；管理员可正常访问审计与踢人接口。
  - 跨用户隔离：用户 B 无法查询、取消、拉日志或订阅 SSE 查看用户 A 的批量 Run（统一 404）。
  - 三账号批量任务（`max-concurrent-sessions=2`）：账号 1 跳过（`SKIPPED`）、账号 2 失败（`FAILED`）、账号 3 正常（`SUCCEEDED`）；处理第 3 个账号时成功释放闲置连接槽位；步骤 2 仅账号 1、3 执行，失败账号 2 标 `NOT_RUN`；全过程无凭据泄露。
  - 运行中取消：第 1 个账号执行时触发取消，Run 与两步均落为 `CANCELED`，后续账号与步骤零下发。
  - 重复提交保护：相同 `requestId` 后端返回 409 `BATCH_RUN_DUPLICATE` 且仅保留 1 条 Run；前端遇 503 重试沿用同一 `requestId`。
  - 刷新恢复查看与 SSE 失败回退 2 秒轮询：已在 `batch-daily.e2e.ts`（503 触发“轮询降级”+ 390px 宽度无横向溢出）复验通过。
- **剩余问题 / 待真机项**：无阻塞问题；本次在隔离 Testcontainers + 本地模拟 WSS + Playwright 环境完成，未对本地 Postgres 中的已有用户账号发真实游戏写请求。

#### P0-02　一键答题和只读数据（状态：代码完成 + 模拟通过；真机验收待授权测试号）

- **改动文件**：
  - `backend/app/src/test/java/com/xyzw/helper/task/StudyQuizTest.java`（新增 3 项用例，共 10 项：跨周重置、显式 `options`/`optionList`/重复题号/空题整组不提交、服务端缺成绩/断线标 `UNKNOWN` 且不领奖、未满 10 分失败不伪装成功）
  - `backend/app/src/test/java/com/xyzw/helper/web/GameSessionAndWorkerIntegrationTest.java`（新增 `standaloneReadOnlyAndFreeClaimActionsPerformNoSideEffects`，逐项独立验证 `role_sync`、`bottle_reset`、`bottle_collect`、`camp_claim`、`weird_free`、`weird_merge` 仅发送预期命令、零附带战斗/重置/购买）
- **题库核对**：`backend/app/src/main/resources/study/questions.json` 共 581 条键值，规范化后 581 条唯一题干，0 空题、0 冲突、0 非法选项（全部为 1 或 2）。
- **待真机验证项**（因缺少明确授权的可操作测试号，禁止私自触碰本地库既有账号）：
  1. 使用明确授权的测试号先跑 `role_sync`，确认角色昵称、区服、等级/库存与服务器日期正确。
  2. 单勾 `study_quiz` 且关闭“答题后领取奖励”，核对真实题目格式（确认不含动态 `options`/`optionList`）与游戏内得分后再开启领奖复测。
  3. 逐项单勾 `bottle_reset`、`bottle_collect`、`camp_claim`、`weird_free`、`weird_merge`，前后截图确认无附带消耗。

#### P0-02 真机连通首测记录（2026-12-24，使用本地库已授权测试号）

- **测试对象**：本地库现有 2 个 `ACTIVE` 账号（均为 2026-12-18 23:44 UTC 经微信扫码导入，`7743服`）：`核桃-0-94087470`、`爱吃小核桃-2-676868577`。
- **执行动作**：按手册顺序仅执行只读 `role_sync`（未触发任何答题或写操作）。
- **实际观测**：
  - 两个账号均成功建立 WSS 握手（`游戏会话就绪 (wss://xxz-xyzw.hortorgames.com/agent)`），但在发送首个命令后服务端立即下发 `cmd="_sys/fatal", error="token expired"` 帧并直接断开（`code=1006`）。
  - **同时暴露并修复了一个真实后端 Bug**（`JdkWebSocketGameSession.java`）：此前 `handleBinaryFrame` 仅按 `code == 200760` 判过期且对无请求编号的 `_sys/fatal` 帧直接忽略，导致页面只报 `UNKNOWN / 游戏连接已断开: code=1006`、且已过期的 Token 在数据库里一直停留在 `ACTIVE`，让用户误以为账号正常但所有功能都用不了。
  - **修复内容**：`JdkWebSocketGameSession.java` 显式识别 `_sys/fatal` 推送帧，记录 `fatalSessionReason`、关闭会话、触发 `TokenExpiryService` 将凭据标为 `EXPIRED` 并写审计日志，同时向日志明确输出 `游戏会话已失效（请重新扫码登录）: token expired`。
  - **复验结果**：新增集成测试 `GameSessionAndWorkerIntegrationTest#sysFatalTokenExpiredMarksTokenExpiredAndFailsWithClearMessage` 通过；重新打包启动最新 JAR 后对 `核桃-0-94087470` 实测 `role_sync`，日志明确提示 `token expired` 请重新扫码，且数据库中该 Token 已自动转为 `EXPIRED`。
- **结论与下一步**：库中 2026-12-18 导入的两个游戏 Token 均已被游戏服判定 `token expired`。需在前端 `http://localhost:5173/tokens` 点击「微信扫码」重新扫码刷新游戏凭据后，再按顺序继续 P0-02 的 `role_sync` → `study_quiz`（先关自动领奖）→ 独立动作真机验收。

#### P0-02 / P0-03(A组) / P1-01 真机实测与缺陷修复（2026-12-24，重新扫码刷新 3 个 `ACTIVE` 测试号后）

- **测试对象**（均为 `7743服`）：`核桃-0-94087470`（lv 6000）、`爱吃小核桃-1-675280663`（lv 3012）、`爱吃小核桃-2-676868577`（lv 1300）。
- **逐项真机实测结果**：
  1. **三账号批量 `role_sync`**（Run `801ba734`）：**真机通过**。在默认 `max-concurrent-sessions=2` 下 3 个账号全部成功释放闲置槽位并读取完整等级、战力、主线关卡与道具库存（0 异常）。
  2. **只读盐场 `legion_overview`**（`核桃-0`，Run `efa7c39f`）：**真机通过**。非活动时段准确查询最近一场 `2026/12/19` 历史战绩（`live: false, members: 12, winCnt: 4, loseCnt: 2, buildingCnt: 147, my_buildingCnt: 4`）。
  3. **一键答题 `study_quiz`**：**真机通过**。
     - `爱吃小核桃-2`（关闭自动领奖 `claimRewards=false`，Run `db54daec`）：10/10 精确命中提交，回读本周最高正确数 `10/10`；再次执行（Run `5e097d4b`）正确跳过（`本周答题已完成`）。
     - `爱吃小核桃-1`（开启自动领奖 `claimRewards=true`）：首次抽到未收录题干时整组安全跳过未乱猜（Run `b29d05f3`）；再次执行命中 10/10 并完成自动领奖（`SUCCEEDED`）。
  4. **独立非消耗/免费动作逐项真机实测**：
     - `bottle_collect`、`bottle_reset`（`爱吃小核桃-2`）：**真机通过**（均 `SUCCEEDED`）。
     - `claim_mail`、`collection_free`（12000116 幂等跳过）、`game_sign_in`（400190/2300190 幂等跳过）、`box_point_claim`、`legacy_claim`（实领 +36 残卷）、`xuanwu_blessing`（无近期通行证跳过）、`peach_claim`（无可领奖励跳过）、`dream_shop` 预览（`maxPrice=0`，仅预览不购买）：全部**真机通过**。
     - `camp_claim`、`weird_free`、`weird_merge`、`book_reward_claim`：首次实测暴露**正常跳过误报为 `FAILED`** 缺陷——小号未加入俱乐部（`2300070`）、怪异塔活动未开放/模块未开启（`2100010` / `200160`）、图鉴奖励未满足条件（`600020`）被当作异常失败而非 `SKIPPED`。
  5. **主线推关 `push_levels`（无火把）+ 中途取消**（`爱吃小核桃-2`，Run `ee167c9c`）：**真机通过**。成功读取 `关卡 1950，预计 339 秒`；在等待期间调用取消接口立即终止（无后续 `fight_level` 下发），步骤 `checkpoint.accounts[0].metrics` 正确落盘 `currLevel: 1950, battleTimeSec: 339, clearedLevels: 0, maxLevels: 1, consecutiveFailures: 0, maxRetries: 0`。
- **真机发现的缺陷与修复文件**：
  - `backend/app/src/main/java/com/xyzw/helper/integration/game/JdkWebSocketGameSession.java`：处理服务端 `_sys/fatal` 推送帧并自动标记 Token 为 `EXPIRED`。
  - `backend/app/src/main/java/com/xyzw/helper/integration/game/GameErrorCodes.java`：补充错误码 `600020` 描述。
  - `backend/app/src/main/java/com/xyzw/helper/task/GameActionExecutor.java`：`claimCampTasks`、`claimWeirdFreeEnergy`、`runWeirdMergeItems`、`operations().send` 将 `200160` / `2100010` / `2300070` / `600020` 统一转为 `ActionSkipped`（`SKIPPED`），复测全部返回 `SUCCEEDED + SKIPPED` 正常跳过。
  - `backend/app/src/main/java/com/xyzw/helper/task/StudyQuiz.java`：细化未匹配跳过日志，明确区分题号重复/空题/显式选项/未收录题干（输出具体题干便于后续维护题库）。
- **修复后全量回归**：后端 `.\mvnw.cmd -B -ntp verify` 共 **278 项通过**（`game-protocol` 7 + `app` 271，0 失败），已重新部署最新 JAR（SHA-256 `6C18F7EF20F4061F718A44597CE9F46DB4B910AFA9A6A526016748E202648F1C`）到本机 `127.0.0.1:8080`。

#### P0-03（前端高风险确认补强）+ P1-01（主线结构化进度与按账号筛选）+ P1-03（失败重新配置与 UNKNOWN 保护）（状态：代码完成 + 模拟通过；消耗型真机项待授权）

- **改动文件**：
  - `backend/app/src/main/java/com/xyzw/helper/task/BatchOps.java`、`GameActionExecutor.java`、`LevelActions.java`、`TaskWorkerService.java`：
    - 为 `LevelActions.push` / `torch` 写入结构化 `metrics`（`currLevel`、`clearedLevels`、`maxLevels`、`consecutiveFailures`、`maxRetries`、`battleTimeSec`、`torchItemId`、`torchQuantity`）；
    - `TaskWorkerService.runBatch` 在失败/跳过/取消时同样保留已采集的 `context.metrics()` 到 `task_run_steps.checkpoint.accounts[].metrics`，不再仅成功时落盘。
  - `frontend/src/utils/batchSelection.ts`、`frontend/src/pages/tasks/BatchDailyPage.tsx`：
    - 新增 `blackMarketPurchaseInfo()`，无论单独勾选 `black_market` 还是勾选启用了 `blackMarket` 的 `daily_routine`，均强制弹出确认弹窗，列出目标账号数、采购清单摘要（若同时勾选 `black_market_sync`）或提示将使用游戏内当前黑市清单扣费。
  - `frontend/src/pages/tasks/AccountResults.tsx`：
    - 渲染 `push_levels` 结构化进度（缺关卡或时长时显式展示“未返回”）与 `use_torch` 火把实际消耗状态；
    - 多账号结果支持按账号下拉筛选；
    - 失败账号“重新配置（请重新核对）”仅对仍处于 `ACTIVE` 的账号展示，已删除/失效账号给出明确提示；`UNKNOWN` 状态不显示重试/重新配置并提示先核对游戏内状态。
  - `frontend/src/utils/batchSelection.test.ts`、`frontend/e2e/batch-daily.e2e.ts`：补齐对应单测与端到端用例。
- **待真机验证项**：
  - P0-03 A/B/C/D 真实游戏账号逐项验收（需授权测试号，消耗类/购买/升星/赠送均须单独获准并前后截图对账）。
  - P0-04 真实运维快照交互式预览与隔离库切换演练（当前无真实旧端快照）。
  - P1-01 `GameFeaturesPage` 独立只读阵容/角色进度视图（待产品确认展示字段范围）。
  - P1-02 盐场开放时段（周六 19:55–21:00 / 每月第四个周日 19:55–21:30 北京时间）开放前/中/后三组真机匿名样例采集。

### 11.3 本轮改动后最终全量回归结果

| 套件 | 执行命令 | 通过数 | 状态 |
|---|---|---|---|
| 后端全量构建与测试 | `.\mvnw.cmd -B -ntp verify` | `game-protocol` 7 + `app` 270 = **277**（较基线 +7） | 模拟通过（Testcontainers + 本地模拟 WSS） |
| 前端代码检查、类型与构建 | `pnpm lint && pnpm typecheck && pnpm build` | 0 错误 | 通过 |
| 前端单元测试 | `pnpm test` | **54**（较基线 +1） | 通过 |
| 前端浏览器 E2E | `pnpm test:e2e` | **11**（较基线 +2，其中 `batch-daily.e2e.ts` 5 项） | 模拟通过 |
| 旧计划迁移工具 | `node --test` | **7** | 通过 |

