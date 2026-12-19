# 下一步做什么：Phase 0～7 归档、Phase 8 路线图与 G8 验收清单

| 项目 | 内容 |
|---|---|
| 文档性质 | 当前进度盘点、下一步执行顺序、门禁与执行记录 |
| 编写日期 | 2026-12-19 |
| 编写基线 | `97e7421`（Phase 0～7 / G0～G7 已通过，G7 验收见 `docs/api/G7-VERIFICATION.md`） |
| 主要读者 | 项目维护者、后续接手的开发者、协助编码与评审的 AI 会话 |
| 使用方法 | 先读第 0～2 节确认位置；按第 6～8 节推进 Phase 8 与 G8；每完成一项在附录 A 回填；未过门禁不进入下一阶段 |
| 细节依据 | `docs/01`～`06`、`docs/05a`、`docs/08-PHASE7-GAME-EXECUTOR-PLAN.md`、`docs/09-PHASE8-PRODUCTION-HARDENING-PLAN.md`、`docs/ops/*`、`docs/api/G3`～`G7-VERIFICATION.md`、`docs/adr/0004`、`docs/adr/0005`、`docs/migration/README.md` |

> 本文只回答三句话：**现在到哪了、下一步先做什么、怎样算做完**。具体设计、契约与命令以链接文档为准，不在这里重复。

## 0. 执行摘要

当前基线：**Phase 0～7 已全部归档，G0～G7 已通过**（2026-12-19，G7 记录见 `docs/api/G7-VERIFICATION.md`）。下一阶段是 **Phase 8（生产上线前加固、真机全动作验证与可观测运维）**；Phase 8 当前为**待实施**，未通过 G8 前不得把 P8 目标契约写成已完成。

执行状态：

1. Phase 0～7 的验收记录已归档：G3～G7 分别见 `docs/api/G3-VERIFICATION.md`～`G7-VERIFICATION.md`；G0/G1 执行记录见 `docs/02`，Phase 2 执行记录见 `docs/03`。
2. **Phase 7 已完成并通过 G7**：真实游戏 WSS 会话、核心日常闭环与阵容恢复、9 类高频批量动作、前端 19 项预设与表单/JSON 双向编辑、Run SSE/轮询与日志筛选、微信扫码长轮询加固、测试号 `role_sync` / `hang_up_claim` 首测与零凭据泄露核验全部完成。
3. G7 的自动化口径：后端 `230/230`（`game-protocol` 7 + `app` 223）、前端单测 `49/49`、Playwright E2E `18/18`、迁移工具 `3/3`、`compose.dev.yaml` 校验通过。
4. 下一步先读 `docs/09-PHASE8-PRODUCTION-HARDENING-PLAN.md`，按 **P8-1 → P8-2 / P8-3 → P8-4 → G8** 推进。P8-1 是上线阻断项，未完成前生产 `XYZW_WORKER_REPLICAS` 保持 `1`。
5. 未明确要求前不执行 `git push`、不部署生产、不切换分支；GameFrame 兼容岛继续按 `docs/adr/0005-gameframe-island-deferral.md` 延后，不阻塞 G8。

## 1. 当前进度盘点

| 阶段 | 已落地内容 | 门禁与记录 | 当前状态 |
|---|---|---|---|
| Phase 0 | Boot 4.2 + Flex + Flyway + Knife4j 组合、React 19 前端骨架、兼容性 Spike | G0 已达成 | 完成 |
| Phase 1 | `compose.dev.yaml`、后端分层与健康探针、前端脚本、CI 工作流 | G1 通过；S4～S9 与远端 CI 记录已补齐至 `docs/02` | 完成 |
| Phase 2 | 注册/登录/刷新/登出/改密、双 Token、Redis 会话、跨页签刷新收敛 | G2 通过；ADR 0004 已落地 | 完成 |
| Phase 3 | Token 保险箱、审计、任务模板/计划/Run、`user_storage`、迁移工具 | G3 通过；T9 真实后端联调已通过；R1～R10 已闭环 | 完成 |
| Phase 4 | 微信扫码、应用壳/双主题、Token 保险箱、模板/计划/Run、日志、设置云同步、管理端 | G4 通过：后端 150/150、前端 32/32、E2E 15/15、迁移 3/3 | 完成 |
| Phase 5 | Java `game-protocol`、BON 协议、SKIP LOCKED Worker、租约/取消/UNKNOWN、SSE | G5 通过：后端 165/165（game-protocol 7 + app 158）、前端 39/39、E2E 15/15 | 完成（真实 WSS 边界已由 Phase 7 推进） |
| Phase 6 | 多阶段镜像、`compose.yaml`、Nginx 同源反代、备份恢复、灰度回滚 | G6 通过：后端 167/167、前端 39/39、E2E 15/15、迁移 3/3；恢复 RTO `16.49s` | 完成（生产实际放量待上线窗口） |
| Phase 7 第一批 | 真实游戏 WSS 会话层、10 类基础预设、通用 `game`/`game_cmd`、嵌入式 RFC 6455 测试、模板一键预设 | 已落地（`10b8d99`）：后端 173/173、前端 40/40、E2E 15/15、迁移 3/3 | 完成 |
| Phase 7 第二批 | 核心日常闭环、9 类高频批量动作、前端配置与日志筛选、微信扫码加固、真机测试号首测 | **G7 通过**（2026-12-19）：后端 **230/230**、前端 **49/49**、E2E **18/18**、迁移 **3/3** | 完成 |
| Phase 8 | 生产 Cron 时区、编排参数、跨 Worker 同账号锁、Token 过期/原地续期、17 类动作真机放开、指标告警、保留治理、KeyRing 与灰度门禁 | 计划见 `docs/09-PHASE8-PRODUCTION-HARDENING-PLAN.md`；G8 尚未生成 | **规划中 / 待实施** |

> 当前 OpenAPI 为 **38 个 path、65 个 schema**（`docs/api/openapi-v1.json`，OpenAPI 3.1.0）。Phase 8 若新增/变更 REST 接口，必须同步重新导出 OpenAPI 并执行 `pnpm generate:api`；未新增接口时不要无意义改写契约。

### 当前未收尾与 Phase 8 入口缺陷

| 事项 | 当前事实 | 归属 | 完成标准 |
|---|---|---|---|
| 原生 Windows Redis 服务 | 本机原生 `Redis` 服务可能仍为 `Running / Automatic`；Docker Redis 已映射 `16379` 且 local 默认连 Docker | 本地环境收尾（需管理员终端） | 按 `docs/ops/2026-12-16-redis-windows-service.md` 停用并改为 `Manual`，回填输出 |
| GameFrame 兼容岛 | ADR 0005 已决定不迁入；真实游戏 WSS 已由 Phase 7 落地 | 条件触发项 | 无浏览器实时视图需求时继续延后；需要时另做 ADR 评审 |
| 生产 `worker` 参数与时区 | `compose.yaml` 的 worker 尚未透传 `XYZW_GAME_*` 与 `XYZW_WORKER_CRON_ZONE`；容器默认 UTC | P8-1（上线阻断） | 完成 `docs/09` §2.1～2.2、Compose config 与测试 |
| 跨 Worker 同账号并发 | `GameSessionManager` 当前只有进程内信号量/Run 作用域 | P8-1（上线阻断） | 完成 Redis 同账号锁、看门狗、Lua 释放与双 Worker 测试 |
| Token 过期与续期 | DB 已有 `EXPIRED` 状态，但 200760/致命关闭未写回；扫码确认当前每次新建 Token | P8-1（上线阻断） | 完成过期写回、扫码原地续期、分组/计划保留与审计测试 |
| 17 类未真机验证动作 | 仅 `role_sync` 与 `hang_up_claim` 有真机记录；其余有嵌入式 WS 测试 | P8-2（G8 阻断） | 按 `docs/09` §3 四批完成低额度真机验证与字段核对 |
| 可观测与保留治理 | 当前无 Prometheus registry、Webhook、自动清理或 Dashboard 异常汇总 | P8-3（G8 阻断） | 完成指标、告警、清理、工作台提醒并留证据 |
| `ModulePlaceholderPage.tsx` | 前端遗留文件无实际路由引用 | P8-3（低风险清理） | 确认无引用后删除，不改变路由 |
| KeyRing、Token 探活、管理端用户列表 | 当前单主密钥；探活按 `docs/08 §5.3` 可选未实施；管理员仅支持 UUID 踢人 | P8-4 / P2 | 按 `docs/09` §5、§4.4 决定实施或明确顺延 |

## 2. 下一步总览与顺序

```mermaid
flowchart TD
    G7["G7 已通过（97e7421）<br/>WSS 会话 + 19 预设 + 首测"] --> P81["P8-1 上线前硬缺陷修复（P0）<br/>Cron 时区 / 多 Worker 同账号锁<br/>XYZW_GAME_* 透传 / 扫码原地续期"]
    P81 --> P82["P8-2 全动作真机分批放开（P1）<br/>17 类动作 + 字段漂移核对"]
    P81 --> P83["P8-3 无人值守观测与体验（P1）<br/>指标 / Webhook / 保留清理 / 工作台"]
    P82 --> P84["P8-4 发布加固与灰度上线（P1/P2）<br/>CI 契约门禁 / KeyRing 预案 / Stage 0-3"]
    P83 --> P84
    P84 --> G8["G8 验收（实跑后生成）<br/>docs/api/G8-VERIFICATION.md"]
    G7 -.条件触发.-> GF["GameFrame 兼容岛<br/>ADR 0005 单独评审"]
```

依赖规则：

1. **先修 P8-1，再扩大 Worker 或灰度流量。** Cron 时区、同账号锁、过期写回与续期未完成前，生产 Worker 副本保持 1，不进入 Stage 1。
2. **P8-2 与 P8-3 可并行推进，但都不能绕过真机/安全证据。** P8-2 使用测试号与单 Worker；P8-3 的指标/告警/清理测试不得干扰真实写操作。
3. **服务端状态优先、UNKNOWN 不重发、凭据零泄露、仅微信扫码** 四条红线在 Phase 8 不变；任何新功能违反其一即停止实现。
4. **G8 记录只在实跑后创建。** 文档中的目标契约、未执行命令和未验证真机动作不能标成「通过」。

## 3. Phase 5（历史记录，已完成）

Phase 5 将游戏协议、队列执行和日志流从浏览器控制面分离；G5 验收见 `docs/api/G5-VERIFICATION.md`。

| 任务 | 已落地内容 | 验收证据 |
|---|---|---|
| P5-1 `game-protocol` | 独立 Maven 模块：BON 编解码、Envelope、`lx`/`x`/`xtm` 封装、184 条命令注册表、LZ4 兼容压缩 | `GoldenProtocolParityTest` 7/7；`WechatProtocolCodecTest` 4/4 |
| P5-2 高频命令黄金对拍 | 导出旧仓库夹具；逐字节对拍、坏帧拒绝、响应别名解析 | 夹具与黄金对拍测试通过 |
| P5-3 SKIP LOCKED Worker | 幂等调度、`FOR UPDATE SKIP LOCKED` 领取、租约续期/回收、步骤检查点、取消边界、`UNKNOWN` 保护、Redis 事件发布 | `TaskWorkerIntegrationTest` 6/6；G5 记录 |
| P5-4 SSE 与前端切流 | `GET /api/v1/task-runs/{id}/events`；`Last-Event-ID` 补齐、实时去重、心跳、Nginx 无缓冲；前端 SSE + 2 秒轮询降级 | `TaskRunSseIntegrationTest` 2/2；前端 `useRunLogs` 与 E2E |
| P5-5 / G5 | 验收记录、文档回填与全量门禁 | `docs/api/G5-VERIFICATION.md` |

历史边界中，真实游戏 WSS 未启用已由 Phase 7 解除；`xtm` 通道依赖旧版外部 `XXTEA` 注入（Java 默认透传并预留 SPI）、SSE 建订极短竞态窗口、调度游标与 GameFrame 延后原则仍保留。

## 4. Phase 6（历史记录，已完成）

G6 验收见 `docs/api/G6-VERIFICATION.md`，运维手册见 `docs/ops/DEPLOYMENT-AND-BACKUP.md` 与 `docs/ops/CANARY-AND-ROLLBACK.md`。

| 任务 | 已落地内容 | 验收摘要 |
|---|---|---|
| P6-1 多阶段镜像与编排 | 前后端多阶段 Dockerfile、`compose.yaml`、`.env.example`、`application-api.yml` / `application-worker.yml` | 6 容器 healthy；PG/Redis/API/Worker 不暴露宿主机端口；重启保留命名卷 |
| P6-2 Nginx 同源反代 | 静态托管、SPA 回退、`/api/v1/**` 代理、SSE 无缓冲、文档/Actuator 返回 404 | 安全头、同源 Refresh Cookie、SSE 实时抵达与补齐实测通过 |
| P6-3 真实迁移与恢复演练 | `backup-postgres.ps1`、`restore-postgres.ps1`、`grant-admin.ps1`；隔离生产栈备份、灾难恢复 | 备份 `41,423 B` / `7.34s`；恢复 **RTO `16.49s`**；抽样 `reveal` 一致；`secretScan.leaks=0` |
| P6-4 灰度切换与回滚 | Stage 0～3、观察窗、阈值与回滚手册 | 完成停写/恢复与重建演练；生产实际放量待上线窗口 |
| P6-5 / G6 | 验收记录、文档索引、根 README 与本文件回填 | 后端 167/167、前端 39/39、E2E 15/15、迁移 3/3、compose 校验与镜像构建通过 |

## 5. Phase 7（历史记录，已完成）

G7 验收见 `docs/api/G7-VERIFICATION.md`；Phase 7 详细契约见 `docs/08-PHASE7-GAME-EXECUTOR-PLAN.md`，本表只做归档摘要。

| 任务 | 已落地内容 | 验收摘要 |
|---|---|---|
| P7-1 第一批（`10b8d99`） | 真实游戏 WSS 会话层、凭据解析/SSRF 白名单、BON/x 收发、分片重组、单调 ack、心跳、写后超时 UNKNOWN、Worker 进程内信号量/Run 作用域复用、10 类基础预设、模板一键预设 | 后端 173/173、前端 40/40、E2E 15/15、迁移 3/3 |
| P7-2A 核心日常闭环 | 阵容 BFS 与 `try/finally` 恢复；官方配置版本与不可变 `config.json` 缓存；`role.dailyTask` 三态补差、积分/活跃领奖；竞技场 UTC+8 时间窗；军团/每日 BOSS | 后端增量测试通过；嵌入式 WS 覆盖成功、幂等跳过、取消、`UNKNOWN` 与恢复失败 |
| P7-2B 9 类批量动作 | `climb_tower`、`climb_weird_tower`、`batch_fish`、`batch_recruit`、`black_market_sync`、`redeem_codes`、`boss_tower`、`camp_challenge`、`legacy_claim`；命令间隔、取消检查、写后回读与 UNKNOWN 不重发 | 每个动作有参数约束、命令序列与单测/嵌入式 WS 测试；2026-12-18 记录为 228/228 |
| P7-2C 前端配置与观测 | 19 项预设分组展示；表单/高级 JSON 双向同步、未知键保留、64KB 限制；Run 传输模式与级别/关键词/账号筛选 | 前端四件套通过；Playwright 三轮 18/18；Kettu 浏览器模板页 0 报错 |
| P7-2D 真机首测与 G7 | 修复微信扫码长轮询 3 处问题；测试号执行微信入库、`role_sync`、两轮 `hang_up_claim`（0/4→4/4 与满槽跳过）；零泄露扫描；生成 G7 证据 | 后端 **230/230**、前端 **49/49**、E2E **18/18**、迁移 **3/3**；`task_logs`/`audit_logs`/本地日志敏感命中均为 0 |

G7 的边界不是「全动作真机通过」：真实服只验证了 `role_sync` 与 `hang_up_claim`；其余动作只完成嵌入式 WS 测试，必须在 Phase 8 P8-2 分批真机验证。跨 Worker 同账号锁、Token 过期写回、扫码原地续期与可观测运维也是 Phase 8 范围。
## 6. Phase 8 任务拆解（规划，待实施）

完整技术契约、示例与测试矩阵见 `docs/09-PHASE8-PRODUCTION-HARDENING-PLAN.md`。本表只做推进顺序和完成标准摘要。

| 顺序 | 任务块 | 必做内容 | 完成标准 |
|---|---|---|---|
| 1 | P8-1 上线前硬缺陷修复（P0） | `xyzw.worker.cron-zone`（默认 `Asia/Shanghai`）与 `SchedulesPage` 未来 3 次预览；`compose.yaml` / `.env.example` 补 `XYZW_GAME_*` 与 `XYZW_WORKER_CRON_ZONE`；按 `tokenId` Redis 锁 + 看门狗 + Lua compare-del；200760/致命关闭写回 `EXPIRED`；扫码确认支持 `targetTokenId` 原地续期并保留分组/计划 | 后端时区/锁/续期集成测试、前端 E2E、Compose config 通过；P8-1 未完成前不扩多 Worker |
| 2 | P8-2 全动作真机分批放开（P1） | 按 `docs/09` §3 的 B1 只读 → B2 基础日常/领奖 → B3 阵容/战斗 → B4 消耗型批量验证剩余 17 类动作；每批低额度测试号、字段漂移记录、零泄露扫描 | 17 类动作均有真机记录或明确待验证阻塞项；`UNKNOWN` 不重发；无凭据泄露；具体字段差异已修复或文档化 |
| 3 | P8-3 可观测与控制台闭环（P1） | 6 个核心 Prometheus 指标、用户级 Webhook（企微/钉钉/Bark/通用，SSRF 校验、退避、脱敏）、30/180 天保留清理、Dashboard `UNKNOWN`/`EXPIRED` 提醒；P2 可选 Token 探活、Admin 用户只读列表、清理死代码 | 指标/告警/清理测试与浏览器核验通过；指标无敏感高基数 Tag；清理可分批且不误删 |
| 4 | P8-4 发布加固与灰度衔接（P1/P2） | CI 契约/生成类型/Compose 门禁；P2 `TokenCipher` KeyRing 与重加密；本地原生 Redis 停用；按 `CANARY-AND-ROLLBACK.md` Stage 0～3 衔接；未完成项在 G8 边界表说明 | CI 稳定通过；上线前本机 Redis 收尾；KeyRing 若顺延有明确风险/负责人；未过 G8 不放量 |

## 7. 收尾项

| 收尾项 | 当前事实 | 执行动作 | 完成标准 |
|---|---|---|---|
| 管理员停用原生 Redis | 本机原生 `Redis` 可能仍为 `Running / Automatic`；Docker 开发 Redis 已映射 `16379` | 管理员终端按 `docs/ops/2026-12-16-redis-windows-service.md` 执行，并回填输出 | `Status = Stopped`、`StartType = Manual`；后端 local 仍连接 Docker `16379` |
| 生产 worker 配置 | `compose.yaml` worker 当前没有 `XYZW_GAME_*` / `XYZW_WORKER_CRON_ZONE` | 在 P8-1.2 落地并校验 `.env.example` 与 `compose.yaml` | `docker compose -f compose.yaml --env-file .env config --quiet` 通过；Cron 按 Asia/Shanghai |
| Dashboard / Admin / 死代码 | Dashboard 未汇总最近 Run/UNKNOWN/EXPIRED；Admin 只支持 UUID 踢人；`ModulePlaceholderPage.tsx` 闲置 | 按 `docs/09` §4.4 实施 P8-3 核心项；P2 项按优先级决定；删除前确认无引用 | 页面/API/E2E 有证据；未实现项在 G8 边界表写明 |
| GameFrame 兼容岛 | ADR 0005 决定不迁入，真实游戏 WSS 已完成 | 无需求继续延后；需要时另做 ADR 评审 | 结论明确；不阻塞 G8；不得重新引入手机号或浏览器持久凭据 |
| G1 与 T9 记录 | 均已闭环（2026-12-18） | 保留为历史证据 | 无空记录 |

## 8. 验收门禁与命令（G8）

以下命令按仓库当前脚本/配置核对；实际验收时记录真实输出与版本，不把未执行命令写成通过。

### 8.1 可复制全量门禁

```powershell
# 从仓库根目录（xyzw-helper-v2）开始

# 后端全量（Testcontainers 自动创建隔离 PostgreSQL/Redis）
cd backend
.\mvnw.cmd clean verify -B -ntp
cd ..

# 前端四件套 + Playwright 三轮稳定复跑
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

# 开发依赖编排校验
docker compose -f compose.dev.yaml config --quiet

# 生产编排校验（需先准备 .env；仅渲染配置，不启动服务）
docker compose -f compose.yaml --env-file .env config --quiet
```

接口或 OpenAPI 变更时，先导出已认证的本地契约，再生成前端类型（仅本地开发示例账号；不要提交认证 Cookie）：

```powershell
# 从仓库根目录执行；需要已启动 local 后端
$base = 'http://localhost:8080'
$csrf = Invoke-RestMethod -Uri "$base/api/v1/auth/csrf" -SessionVariable session
$token = ($session.Cookies.GetCookies([uri]$base) | Where-Object Name -eq 'XSRF-TOKEN').Value
$login = Invoke-RestMethod -Method Post -Uri "$base/api/v1/auth/login" -WebSession $session -Headers @{'X-XSRF-TOKEN' = $token} -ContentType 'application/json' -Body '{"username":"admin","password":"Admin123456"}'
Invoke-WebRequest -Uri "$base/v3/api-docs" -Headers @{Authorization = "Bearer $($login.data.accessToken)"} -OutFile '.\docs\api\openapi-v1.json'

cd frontend
pnpm generate:api
cd ..
```

导出后检查契约的 `servers`、排序与差异，并与 `frontend/src/types/api.gen.ts` 一起提交。

`pnpm generate:api` 通过临时目录固定使用 TypeScript 5.9.3 与 openapi-typescript 7.13.0，读取 `docs/api/openapi-v1.json` 生成 `frontend/src/types/api.gen.ts`；执行后检查两份文件的 diff 并一起提交。

### 8.2 G8 通过标准

| 门禁 | 通过标准 | 证据落点 |
|---|---|---|
| **G8-P8-1** | Cron 时区、生产 `XYZW_GAME_*`、Redis 跨 Worker 同账号锁、200760/致命关闭写回 EXPIRED、扫码原地续期全部实现并测试通过 | 后端/前端测试、Compose config、锁与续期集成测试 |
| **G8-P8-2** | 19 项预设中 G7 已验的 2 项 + Phase 8 剩余 17 类真机验证均有记录；低额度、字段漂移处理、UNKNOWN 不重发与每批零泄露扫描 | `docs/ops/LIVE-GAME-DEBUG-GUIDE.md` 记录、`docs/api/G8-VERIFICATION.md` |
| **G8-P8-3** | 6 个核心指标可抓取且无敏感高基数 Tag；Webhook 脱敏/SSRF/退避通过；Run/Audit 保留清理通过；Dashboard 展示 `UNKNOWN`/`EXPIRED` | 指标断言、Mock Webhook 测试、清理集成测试、浏览器核验 |
| **G8-P8-4** | OpenAPI/类型漂移门禁与 Compose 校验进入 CI；P2 未实现项在 G8 边界表明确标注，不冒充完成 | CI 运行记录、G8 边界表 |
| **全量自动化** | 上表后端、前端、E2E、迁移、Compose config 全绿 | 验收记录中的实际输出与版本 |
| **零泄露** | `task_logs`、`audit_logs`、SSE、异常、前端响应、Webhook、指标与日志均无凭据、`?p=`、`combUser`、完整密钥 | 自动化断言 + 第 8.3 节扫描 |
| **文档与范围** | P8 相关文档同步；不提前生成 G8；未擅自 push/部署；GameFrame 边界不变 | 文档 diff、执行记录 |

### 8.3 零泄露与独立性检查

- 使用 `docs/ops/LIVE-GAME-DEBUG-GUIDE.md` §6.3 的两条只读 SQL 和本地日志扫描；每批真机动作后必须全部为 `0`/无输出。
- 所有新增日志、SSE、审计、Webhook 与指标 Tag 都不得包含明文凭据、`?p=`、`combUser`、完整密钥、Webhook URL secret、`tokenId` 明文高基数 Tag 或账号敏感信息。
- Token 入口仍只有微信扫码：不得新增手动/URL/手机号/BIN 导入入口或 `/api/hortor-ucenter`。

## 9. 风险与依赖

| 风险 | 影响 | 缓解措施 |
|---|---|---|
| Cron 时区与容器 UTC 不一致 | 计划漂移或重复 Run | P8-1.1 显式 `cron-zone`、Clock/ZoneId 单测、保留唯一约束、3 次预览 |
| 多 Worker 同账号并发 | 顶号 200760、阵容/奖励错乱 | P8-1.3 Redis 锁 + 看门狗 + Lua 释放 + fail-closed + 双 Worker 并发测试；未上线前 replicas=1 |
| 过期状态未写回或重扫丢绑定 | 用户重复导入、分组/计划失效 | P8-1.4 200760/致命关闭写回、扫码 `targetTokenId` 原地轮换、保留 ID/分组/计划 |
| 真机字段漂移 | 误写/漏做/重复领奖 | B1 只读先行；低额度；字段核对表；`UNKNOWN` 立即停止；不打印完整响应 |
| 告警/指标泄密 | 凭据、账号信息外泄或高基数 | 严格 Tag 白名单；Webhook URL 加密与脱敏；SSRF 校验；不把 `tokenId`/账号塞入标签 |
| 历史清理误删或锁表 | 证据丢失、业务抖动 | 仅终态+到期+批量+leader 锁+dry-run；先评估索引与备份 |
| KeyRing 轮换失败 | 存量 Token 无法解密 | v1 兼容读取；先读后写；离线重加密与回滚演练；备份与审计 |
| OpenAPI/Compose 漂移 | 前后端契约或生产启动失败 | CI 契约快照、`pnpm generate:api` diff、Compose config 阻断合并 |
| 未明确需求导致范围膨胀 | G8 延期或质量下降 | 按 P0/P1/P2 分层；P2 项在 G8 边界表明确顺延 |

---

## 附录 A：执行记录

每完成一项就回填；**未过门禁不得写「完成」**。验收结果写实际命令、测试数量或证据文件路径。

| 任务 | 日期 | 完成内容 | 踩坑 | 验收结果 |
|---|---|---|---|---|
| 收尾：管理员停用原生 Redis | 待管理员执行 | 当前会话 `IsAdmin=False`，Docker 端口隔离（16379 / 内网 6379）已生效 | 无提权权限 | 待维护者在管理员终端执行并补录 `docs/ops/2026-12-16-redis-windows-service.md` |
| 收尾：补 G1 记录 | 2026-12-18 | 依据早期提交（`fee7fc9`/`202878a`/`2669273`/`2fda5ca`）与 GitHub Actions 远端运行记录补填 `docs/02` 的 S4～S9 与 G1 门禁清单 | 无 | `docs/02-SCAFFOLD-EXECUTION-PLAN.md` 执行记录表已无空行 |
| T9 真实后端联调 | 2026-12-18 | 对真实 local 后端（`127.0.0.1:18081`）与 Docker 生产栈（`127.0.0.1:18088`）执行拒绝确认、正式 `--yes --verify-samples 3` 及重复执行幂等对拍 | 发现并修复 `UserMapper.lockFirstUserRegistration()` 返回 `void` 在 `local` profile 下映射 PG `void` 触发注册 500，已改为 `SELECT 1 FROM (...)` 并补 `UserPersistenceTest` 回归 | 拒绝确认 exit 3；正式迁移 exit 0；4 类对账不变量全 `true`；抽样 `reveal` 匹配；`secretScan.leaks=0`；幂等复跑 `imported=0` |
| P5-1 `game-protocol` 模块 | 2026-12-18 | 新增 `backend/game-protocol`（无 Spring 依赖）：迁移 `BonCodec`、`GameEnvelopeCodec`、`Channel`、`GameMessage`、`CommandRegistry`、`XtmTransform`；`Lz4JsFrameCompressor` 逐算法移植 lz4js；app 删除重复编解码器并改依赖模块 | lx 逐字节对拍需与 lz4js 相同的 FLG/BD/块压缩策略，标准 commons-compress 输出字节不同，故压缩自实现、解压沿用 commons-compress；`xtm` 旧实现依赖外部 `globalThis.XXTEA`，仓库无密钥/实现，Java 默认透传并预留 SPI | `game-protocol` 模块测试与 `WechatProtocolCodecTest` 4/4 回归通过；无 Spring Web 依赖 |
| P5-2 高频命令黄金样本对拍 | 2026-12-18 | 新增 `scripts/protocol-golden/export-golden.mjs` 与夹具 `golden-vectors.json`（BON 8、lx 3、x 3、代表命令 21、全量命令 184、响应 3）；`GoldenProtocolParityTest` 7/7 覆盖逐字节一致、解密旧密文、全量命令映射与坏帧拒绝 | 旧 `registerDefaultCommands` 依赖浏览器模块 import，导出脚本通过截取 CommandRegistry 片段并改写导入在 Node 中执行；`heart_beat` 需单独在注册表占位以对齐 184 条 | 高频命令/BON/lx/x/响应解析逐字节 100% 一致；坏帧全部抛 `ProtocolDecodeException` |
| P5-3 SKIP LOCKED Worker | 2026-12-18 | 落地 `task/` 包：`TaskSchedulerService`（幂等生成 Run）、`TaskWorkerService`（`FOR UPDATE SKIP LOCKED` 领取、续租、检查点、取消边界、UNKNOWN 保护、租约回收）、`BuiltInStepExecutor`（mock/sleep/protocol）、`TaskLogWriter`（行锁单调 seq + 提交后 Redis 发布）、`TaskWorkerRuntime`（`xyzw.worker.enabled` 后台轮询）；V9 索引迁移 | 日志 seq 用 Run 行锁 + `INSERT ... SELECT COALESCE(MAX(seq),0)+1 RETURNING`；终态写入与续租均校验 `lease_owner` 防止取消/超时后被覆盖；取消感知依赖续租线程将 leaseActive 置 false 并配合步骤边界 DB 校验 | `TaskWorkerIntegrationTest` 6/6（调度幂等/暂停、检查点与单调日志、两 Worker 并发无重复、UNKNOWN 不重试、取消与续租、租约回收 TIMEOUT+步骤 UNKNOWN） |
| P5-4 SSE 实装与前端切流 | 2026-12-18 | 实装 `GET /api/v1/task-runs/{id}/events`：`TaskRunEventStreamService` 先订 Redis 再按 `Last-Event-ID` 从 PG 补齐、缓冲去重、心跳注释、`X-Accel-Buffering: no`；前端 `useRunLogs` 切 Bearer 流式 fetch + 断线重连 + 失败降级 2 秒轮询（承接已收 seq）；新增 `sseLogStream` 解析模块与单测；E2E 增加 SSE Mock 流与 404 降级轮询覆盖；重新导出 OpenAPI（38/65）并生成 `api.gen.ts` | EventSource 无法带 Bearer，改用 fetch streaming；SSE 客户端断开/异步完成触发 ASYNC/ERROR 分发时 `JwtAuthenticationFilter` 默认跳过导致已提交响应被 403 覆盖并打印错误日志，已覆盖 `shouldNotFilterAsyncDispatch/shouldNotFilterErrorDispatch` 返回 false 并在 `SecurityConfig` 放行 `/error`；`IncrementalLogPoller` 增加 `initialLogs` 以便从 SSE 最新 seq 续接 | `TaskRunSseIntegrationTest` 2/2（补齐/实时/去重/重连、401/404/422）；前端单测 8 文件 39/39；E2E 5 用例 × 3 = 15/15 |
| P5-5 / G5 | 2026-12-18 | 产出 `docs/api/G5-VERIFICATION.md`，记录协议对拍、Worker 多实例、租约回收、取消/检查点、SSE 重连与降级证据及边界；同步 `docs/00-README.md`、`README.md`、`07` 本表 | 验收记录如实标注边界：真实游戏 WebSocket 会话未启用、`xtm` 无外部 XXTEA 参考、SSE 订阅异步建订窗口、调度以 max(scheduled_for) 为锚点 | 后端 `.\mvnw.cmd clean verify -B -ntp` 全绿（game-protocol 7 + app 158）；前端四件套全绿；Playwright `--repeat-each=3` 15/15；迁移工具 3/3 |
| P6-1 多阶段镜像与编排 | 2026-12-18 | 新增 `backend/Dockerfile`、`frontend/Dockerfile`、`.dockerignore`、`compose.yaml`、`.env.example`、`application-api.yml`、`application-worker.yml`，收敛 `application-prod.yml` 与 `ProdProfileStartupTest` | ① Vite 8/Rolldown 会读取 `tsconfig.json` 中引用的 `tsconfig.e2e.json`，前端 Dockerfile 需同步复制该文件；② `knife4j.enable=true` 而 `springdoc.api-docs.enabled=false` 时 `Knife4jConfigController` 缺 Bean 启动失败，已改为同步随 `XYZW_API_DOCS_ENABLED` 关闭并补 `ProdProfileStartupTest` | 双镜像可重复构建；隔离生产栈 6 容器全部 `healthy`；PG/Redis 不暴露公网、镜像零明文密钥；容器重建持久卷 100% 保留（`34.05s`） |
| P6-2 Nginx 同源反代 | 2026-12-18 | 新增 `docker/nginx/{nginx.conf,default.conf,security-headers.conf,tls.conf.example}`：静态托管、SPA 回退、`/api/v1/` 同源反代、SSE 关闭缓冲/gzip 与 `3600s` 读超时、屏蔽 `/doc.html`/`/v3/api-docs`/`/actuator` 返回 404 | Nginx `location` 定义 `add_header` 时会覆盖 server 级安全头，统一用 `snippets/security-headers.conf` 复用并 `proxy_hide_header` 去重 | 4 类文档/Actuator 均返回 404；安全头生效；Refresh Cookie 同源轮换成功；SSE 5 条实时事件分时抵达（跨度 `1180ms`）且 `Last-Event-ID` 补齐无丢无重；Kettu 浏览器登录/刷新/Run 详情 0 报错 |
| P6-3 真实迁移与恢复演练 | 2026-12-18 | 新增 `scripts/ops/{backup-postgres,restore-postgres,grant-admin}.ps1`；在隔离生产栈执行首管理员授权 → T9 迁移 → `pg_dump` 备份 → 模拟 `TRUNCATE users CASCADE` → `pg_restore` 恢复 → `reveal` 解密核验 | 恢复前必须停 `worker`/`api` 并断开残留会话再重建目标库，否则 `DROP DATABASE` 会因活动连接失败 | 备份 `7.34s`（`41,423 B` + SHA-256）；恢复 **RTO = `16.49s`**（基线 ≤ 4h）；恢复后登录、数据与 AES-256-GCM `reveal` 100% 一致；`secretScan.leaks=0` |
| P6-4 灰度切换与回滚 | 2026-12-18 | 产出 `docs/ops/CANARY-AND-ROLLBACK.md`（Stage 0～3 灰度观察窗、5xx/Refresh 重放/队列积压/租约超时阈值、角色职责与分钟级回滚步骤）；完成停写/恢复与重建演练 | 切回旧链路前必须先 `stop worker` 防止新旧调度器并发操作同一游戏账号 | 演练通过；生产上线窗口按文档逐档放量 |
| P6-5 / G6 | 2026-12-18 | 产出 `docs/ops/DEPLOYMENT-AND-BACKUP.md` 与 `docs/api/G6-VERIFICATION.md`；回填 `docs/00-README.md`、`README.md` 与本附录 | 全量回归复核所有自动化门禁 | 后端 `167/167`（game-protocol 7 + app 160）；前端 `39/39`；E2E `15/15`；迁移工具 `3/3`；compose 校验与镜像构建全绿 |
| Phase 7 第一批（P7-1）真实游戏 WSS 会话与业务执行器 | 2026-12-18 | 新增 `integration.game`（`GameCredentialParser` + SSRF 白名单、`GameErrorCodes`、`JdkWebSocketGameSession` 二进制分片/单调 `ack`/连续 `wireSeq`/定时心跳/超时 UNKNOWN、`GameSessionManager` Worker 进程内并发信号量与 Run 作用域复用）、`HangUpSlotCalculator`、`GameActionExecutor`（10 类高频预设 + 通用 `game` 单命令）与前端任务模板一键预设填充 | ① JDK `WebSocket.sendBinary` 不允许并发写，以 `sendLock` 串行化心跳与业务帧；② 仅显式 `type=game/game_action` 或新预设 `kind` 触发真实外连，保留既有 `daily`/`sign_in` 空配置测试向后兼容 | 后端 `173/173`（新增嵌入式 RFC 6455 二进制 WS 集成测试 3 + 凭据/挂机单测 3）；前端单测 `40/40`；E2E `15/15`；Kettu 浏览器核验模板预设交互通过 |
| Phase 7 第二批契约与联调手册 | 2026-12-18 | 新增 `docs/08-PHASE7-GAME-EXECUTOR-PLAN.md` 与 `docs/ops/LIVE-GAME-DEBUG-GUIDE.md`；更新 `docs/00-README.md`、`README.md` 与本文，统一 Phase 7 第一批/第二批口径、目标 Schema、测试矩阵与 G7 门禁 | 必须明确区分「第一批已落地」与「第二批目标契约」；不得提前生成 `docs/api/G7-VERIFICATION.md` | 文档已落盘；后端/前端实现与 G7 全量门禁仍待实施后回填 |
| P7-2A 核心日常闭环 | 2026-12-18 | 新增 `PresetTeamInfoNormalizer`、`OfficialGameConfig` / `HttpOfficialConfigFetcher` / `OfficialConfigCache`、`DailyRoutineState`、`DailyBossAndArenaSupport`；升级 `GameActionExecutor.daily_routine` 为服务端快照补差，加入阵容切换与单次恢复、积分/日常/周常领奖、竞技场和军团/每日 BOSS | 仅使用会话 `serverTime()` 判定 UTC+8 时间窗；官方配置只缓存不可变定义；写后超时仍为 UNKNOWN 不重发；未执行真机联调 | 后端全量 `197/197`（game-protocol 7 + app 190）；新增纯函数/缓存单测 8 个与嵌入式 WS 场景 16 个，覆盖阵容成功/失败/取消/UNKNOWN/恢复失败、三态补差、领奖、BOSS、非法版本与凭据零泄露 |
| P7-2B 9 类高频批量动作 | 2026-12-18 | 新增 `BlackMarketSupport`、`RedeemCodeSupport`、`BatchActionSupport`；`GameActionExecutor` 接入 `climb_tower`、`climb_weird_tower`、`batch_fish`、`batch_recruit`、`black_market_sync`、`redeem_codes`、`boss_tower`、`camp_challenge`、`legacy_claim`，同步扩展 `StepPlanner.PRESET_GAME_ACTIONS` 与 `JdkWebSocketGameSession` 响应映射 | 严格按 `docs/08-PHASE7-GAME-EXECUTOR-PLAN.md` 第 4 节实现；写后超时/断连仍为 UNKNOWN 不重发；未执行真机联调 | 后端全量 `228/228`（game-protocol 7 + app 221）；新增纯函数单测 5 个与嵌入式 WS 场景 26 个，覆盖参数约束、10 连拆分、库存刷新、黑市回读、兑换码脱敏、宝库分支、营地目标/领奖与取消/UNKNOWN 路径 |
| P7-2C 前端可视化与观测 | 2026-12-18 | 补齐全部 19 个游戏预设（分组展示 + 未保存确认）；新增 `templateConfigForm.ts` 与 `TemplateConfigFormPanel.tsx` 实现表单视图/高级 JSON 双向同步（保留未知扩展键、64KB 实时校验禁用保存、`steps`/类型不匹配保留 JSON）；新增 `logFilter.ts` 并在 `useRunLogs.ts`/`RunDetailPage.tsx` 暴露传输模式（`实时 SSE`/`轮询降级（2 秒）`/`连接中`/`已暂停`）与客户端级别/关键词/账号多维筛选（不重连 SSE）；Token 探活按 5.3 节保持可选不改 OpenAPI | Ant Design 6 `AutoComplete` 占位符渲染在 span 而非原生 input，E2E 通过 `combobox` 角色定位；用衍生草稿状态替换 `useEffect` `setState` 清零 lint warning | 前端四件套全绿（0 warnings、单测 11 文件 49/49、build 通过）；Playwright `--repeat-each=3` 6×3=**18/18**；后端全量 `228/228`；迁移工具 3/3；`compose.dev.yaml` 校验通过；Kettu 浏览器登录真实后端核验 `TemplatesPage` 19 预设与表单视图 0 报错 |
| P7-2D 测试与真机联调首测 | 2026-12-19 | 真实环境联调微信扫码并修复 3 处长轮询缺陷（35s 读超时、408 不删会话、并发 poll 串行化 + `&last=404` 挂起）；使用低战力测试小号实跑 `role_sync` 与两轮 `hang_up_claim`（首轮 0/4→4/4 精准补加钟，次轮 4/4 满槽跳过）；Kettu 浏览器实测 `实时 SSE` 与关键词筛选；执行 §6.3 零凭据泄露扫描 | ① 微信 `/connect/l/qrconnect` 为 ~25s 长轮询，原 15s 超时及 408 误判 EXPIRED 叠加前端并发 poll 曾误删刚 CONFIRMED 会话，已彻底修复并补 2 个回归测试；② 后台运行本地 JAR 时 Windows 锁定 `target/*.jar`，跑 `clean verify` 需先停本地后端进程 | 真机 `role_sync`、`hang_up_claim`（含 4/4 幂等）均 `SUCCEEDED`；`task_logs` / `audit_logs` / `local-backend.log` 敏感匹配全为 `0`；Kettu 浏览器 0 报错 |
| P7-2 / G7 | 2026-12-19 | 产出 `docs/api/G7-VERIFICATION.md` 并同步更新 `docs/00-README.md`、`docs/08-PHASE7-GAME-EXECUTOR-PLAN.md`、`README.md` 与本附录 | 全量复跑后端 `clean verify`、前端四件套 + 3 轮 E2E、迁移工具与 compose 校验 | **G7 通过**：后端 **230/230**（game-protocol 7 + app 223）、前端单测 **49/49**、E2E **18/18**、迁移 **3/3**、`compose.dev.yaml` 校验通过 |
| GameFrame 兼容岛（仅触发时） |  | 按 ADR 0005 保持延后 |  |  |
| P8-1 生产硬缺陷修复 |  | 待实施（见 `docs/09` §2） |  |  |
| P8-2 全动作真机分批验证 |  | 待实施（见 `docs/09` §3 与 `LIVE-GAME-DEBUG-GUIDE.md` §6.1.1） |  |  |
| P8-3 可观测/告警/保留/控制台 |  | 待实施（见 `docs/09` §4） |  |  |
| P8-4 发布加固与灰度衔接 |  | 待实施（见 `docs/09` §5） |  |  |
| G8 验收 |  | 待实跑后生成 `docs/api/G8-VERIFICATION.md` |  |  |
