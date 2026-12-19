# 下一步做什么：Phase 0～7 路线图与 G7 验收清单

| 项目 | 内容 |
|---|---|
| 文档性质 | 当前进度盘点、下一步执行顺序与验收清单 |
| 编写日期 | 2026-12-18 |
| 编写基线 | `10b8d99`（分支 `kettu/xyzwhelperv2-phase-7`，同时为 `feat/phase7-game-session`；基于 `main` `0c51d55`） |
| 主要读者 | 项目维护者、后续接手的开发者、协助编码的 AI 会话 |
| 使用方法 | 先读第 0～2 节确认位置；按第 5～7 节推进 Phase 7 第二批与 G7；每完成一项在附录 A 回填；未过门禁不进入下一阶段 |
| 细节依据 | `docs/01`～`06`、`docs/05a`、`docs/08-PHASE7-GAME-EXECUTOR-PLAN.md`、`docs/ops/LIVE-GAME-DEBUG-GUIDE.md`、`docs/api/G3`～`G6-VERIFICATION.md`、`docs/adr/0004`、`docs/adr/0005`、`docs/migration/README.md` |

> 本文只回答三句话：**现在到哪了、下一步先做什么、怎样算做完**。具体设计与约束以链接的原始文档为准，不在这里重写。

## 0. 执行摘要

当前基线：**Phase 0～7 全部完成，G0～G7 已通过**（2026-12-19 更新；G7 验收记录见 `docs/api/G7-VERIFICATION.md`）。

执行状态：

1. Phase 0～7 的历史验收记录均已归档：G3～G7 分别见 `docs/api/G3-VERIFICATION.md`～`G7-VERIFICATION.md`；T9 真实后端联调与 G1 执行记录均已闭环。
2. **Phase 7 第一批已完成**：`integration.game` 真实游戏 WSS 会话层（凭据解析/SSRF 白名单、BON/x 收发、分片重组、单调 `ack`、连续 `wireSeq`、心跳、超时 `UNKNOWN`、Worker 进程内信号量与 Run 作用域连接复用）、10 类基础预设动作、前端模板一键预设入口已落盘。
3. **Phase 7 第二批已完成并通过 G7**：P7-2A 核心日常闭环、P7-2B 9 类高频批量动作、P7-2C 前端可视化与观测、P7-2D 真实游戏服测试号首测（微信扫码 + `role_sync` + `hang_up_claim` 含 4/4 满槽幂等 + 零凭据泄露核验）均已完成，证据见 `docs/api/G7-VERIFICATION.md`。
4. 本地真机联调步骤见 `docs/ops/LIVE-GAME-DEBUG-GUIDE.md`；首次只跑 `role_sync` 与 `hang_up_claim`，不要直接对真实服放开完整日常与批量动作。
5. 未明确要求前不执行 `git push`；GameFrame 兼容岛仍按 `docs/adr/0005-gameframe-island-deferral.md` 条件触发，不阻塞 G7。

## 1. 当前进度盘点

| 阶段 | 已落地内容 | 门禁与记录 | 当前状态 |
|---|---|---|---|
| Phase 0 | Boot 4.2 + Flex + Flyway + Knife4j 组合、React 19 前端骨架、兼容性 Spike | G0 已达成 | 完成 |
| Phase 1 | `compose.dev.yaml`、后端分层与健康探针、前端脚本、CI 工作流 | **G1 通过**；S4～S9 与远端 CI 记录已补齐至 `docs/02` | 完成 |
| Phase 2 | 注册/登录/刷新/登出/改密、双 Token、Redis 会话、跨页签刷新收敛 | **G2 通过**；ADR 0004 已落地 | 完成 |
| Phase 3 | Token 保险箱、审计、任务模板/计划/Run、`user_storage`、迁移工具 | **G3 通过**；T9 真实后端联调已通过；R1～R10 已闭环 | 完成 |
| Phase 4 | 微信扫码、应用壳/双主题、Token 保险箱、模板/计划/Run、日志、设置云同步、管理端 | **G4 通过**：后端 150/150、前端 32/32、E2E 15/15、迁移 3/3 | 完成 |
| Phase 5 | Java `game-protocol`、BON 协议、SKIP LOCKED Worker、租约/取消/UNKNOWN、SSE | **G5 通过**：后端 165/165（game-protocol 7 + app 158）、前端 39/39、E2E 15/15；真实 WSS 会话当时未启用 | 完成（历史边界已由 Phase 7 第一批推进） |
| Phase 6 | 多阶段镜像、`compose.yaml`、Nginx 同源反代、备份恢复、灰度回滚 | **G6 通过**：后端 167/167、前端 39/39、E2E 15/15、迁移 3/3；容器栈 healthy，恢复 RTO `16.49s` | 完成（生产实际流量切换待上线窗口） |
| Phase 7 第一批 | 真实游戏 WSS 会话层、10 类基础预设、通用 `game`/`game_cmd`、嵌入式 RFC 6455 测试、模板一键预设 | **已落地（`10b8d99`）**：后端 **173/173**、前端单测 **40/40**、E2E **15/15**、迁移工具 **3/3** | 完成 |
| Phase 7 第二批 | 核心日常闭环、9 类高频批量动作、前端可视化配置与日志筛选、微信扫码长轮询加固、真机测试号首测 | **G7 通过**（2026-12-19）：`docs/api/G7-VERIFICATION.md`；后端 **230/230**、前端单测 **49/49**、E2E **18/18**、迁移 **3/3**；真机 `role_sync`/`hang_up_claim` 与零泄露全绿 | 完成 |

> 当前 OpenAPI 为 **38 个 path、65 个 schema**（`docs/api/openapi-v1.json`，OpenAPI 3.1.0）。如果第二批实施 Token 连通性探活等新接口，必须同步重新导出 OpenAPI 并运行 `pnpm generate:api`；未新增接口则不要无意义改写契约。

### 已完成但未收尾

| 事项 | 当前事实 | 归属 | 完成标准 |
|---|---|---|---|
| 原生 Windows Redis 服务 | 本机原生 `Redis` 服务可能仍为 `Running / Automatic`；Docker Redis 已映射到 `16379`，端口隔离已生效 | 本地环境收尾（需管理员终端） | 管理员停用并改为 `Manual`，输出补录到 `docs/ops/2026-12-16-redis-windows-service.md` |
| GameFrame 兼容岛 | ADR 0005 已采纳：不迁入 `public/game/**`，不新增 `/game` 路由或占位页；真实游戏 WSS 会话已在 Phase 7 第一批落地 | 条件触发项 | 仅在需要浏览器实时游戏视图时单独评审；不阻塞 Phase 7 或 G7 |

历史收尾项状态：T9 真实后端迁移联调、G1 执行记录均已在 2026-12-18 闭环（证据见 `docs/api/G6-VERIFICATION.md` 与 `docs/02-SCAFFOLD-EXECUTION-PLAN.md`），不再列为待办。

## 2. 下一步总览与顺序

```mermaid
flowchart TD
    G4["G4 已通过"] --> G5["G5 已通过<br/>game-protocol / Worker / SSE"]
    G5 --> G6["G6 已通过<br/>容器 / Nginx / 迁移恢复"]
    G6 --> P71["Phase 7 第一批<br/>10b8d99 已落地<br/>真实 WSS + 10 类预设"]
    P71 --> P72["Phase 7 第二批<br/>核心日常 / 9 类批量<br/>前端配置与日志筛选 / 真机联调准备"]
    P72 --> G7["G7 验收<br/>代码全量门禁 + 真实服首测<br/>docs/api/G7-VERIFICATION.md"]
    G6 -.仅条件触发.-> GF["GameFrame 兼容岛<br/>ADR 0005 单独评审"]
```

依赖规则：

1. **先完成 P7-2，再判定 G7。** 第二批代码与测试未完成前，不把目标契约写成「已通过」。
2. **服务端状态优先。** 日常、挂机、BOSS、领奖、黑市、兑换码、爬塔等都必须先读服务端快照；不得用本地缓存或个人设备时间推断写操作。
3. **结果未知不重发。** 写后超时/断连必须转 `UNKNOWN` 并终止 Run；只有服务端明确拒绝的幂等/非副作用错误码才允许按契约跳过或有界恢复。
4. **凭据零泄露。** 日志、SSE、异常、审计 `detail`、前端响应不得包含明文凭据、`?p=...` 或完整密钥；Token 只允许微信扫码获取。
5. **兼容岛是条件项。** GameFrame 不影响 G7；没有浏览器实时游戏视图需求时继续延后。

---

## 3. Phase 5（历史记录，已完成）

Phase 5 的目标是把游戏协议、队列执行和日志流从浏览器控制面分离。G5 已通过，验收记录见 `docs/api/G5-VERIFICATION.md`。

| 任务 | 已落地内容 | 验收证据 |
|---|---|---|
| P5-1 `game-protocol` | 独立 Maven 模块：BON 编解码、Envelope、`lx`/`x`/`xtm` 封装、184 条命令注册表、LZ4 兼容压缩 | `GoldenProtocolParityTest` 7/7；`WechatProtocolCodecTest` 4/4 |
| P5-2 高频命令黄金对拍 | 导出旧仓库夹具；逐字节对拍、坏帧拒绝、响应别名解析 | 夹具含 BON 8、lx 3、x 3、代表命令 21、全量命令 184、响应 3；测试通过 |
| P5-3 SKIP LOCKED Worker | 幂等调度、`FOR UPDATE SKIP LOCKED` 领取、租约续期/回收、步骤检查点、取消边界、`UNKNOWN` 保护、Redis 事件发布 | `TaskWorkerIntegrationTest` 6/6；G5 记录 |
| P5-4 SSE 与前端切流 | `GET /api/v1/task-runs/{id}/events`；`Last-Event-ID` 补齐、实时去重、心跳、Nginx 无缓冲；前端 SSE + 2 秒轮询降级 | `TaskRunSseIntegrationTest` 2/2；前端 `useRunLogs` 与 E2E 覆盖 |
| P5-5 / G5 | 验收记录、文档回填与全量门禁 | `docs/api/G5-VERIFICATION.md` |

Phase 5 当时保留的边界中，**真实游戏 WebSocket 会话未启用**已由 Phase 7 第一批解除；仍保留的边界有：`xtm` 通道依赖旧版外部 `XXTEA` 注入（Java 默认透传并预留 SPI）、SSE 建订极短竞态窗口、调度以 `max(scheduled_for)` 为游标、GameFrame 兼容岛按 ADR 0005 延后。

## 4. Phase 6（历史记录，已完成）

G6 已通过，验收记录见 `docs/api/G6-VERIFICATION.md`，运维手册见 `docs/ops/DEPLOYMENT-AND-BACKUP.md` 与 `docs/ops/CANARY-AND-ROLLBACK.md`。

| 任务 | 已落地内容 | 验收摘要 |
|---|---|---|
| P6-1 多阶段镜像与编排 | 前后端多阶段 Dockerfile、`compose.yaml`、`.env.example`、`application-api.yml` / `application-worker.yml` | 6 容器 healthy；PG/Redis/API/Worker 不暴露宿主机端口；重启保留命名卷数据 |
| P6-2 Nginx 同源反代 | 静态托管、SPA 回退、`/api/v1/**` 代理、SSE `proxy_buffering off`、`3600s` 读超时、文档/Actuator 返回 404 | 安全头、同源 Refresh Cookie、SSE 分时抵达和 `Last-Event-ID` 补齐实测通过 |
| P6-3 真实迁移与恢复演练 | `backup-postgres.ps1`、`restore-postgres.ps1`、`grant-admin.ps1`；隔离生产栈迁移、备份、灾难模拟与恢复 | 备份 `41,423 B` / `7.34s`；恢复 **RTO `16.49s`**；抽样 `reveal` 一致；`secretScan.leaks=0` |
| P6-4 灰度切换与回滚 | Stage 0～3 观察窗、阈值与回滚手册 | 完成停写/恢复与重建演练；生产实际放量待上线窗口执行 |
| P6-5 / G6 | 验收记录、`docs/00-README.md`、`README.md` 与本文件回填 | 后端 167/167、前端 39/39、E2E 15/15、迁移 3/3、compose 校验与镜像构建通过 |

## 5. Phase 7 第二批任务拆解（P7-2A、P7-2B 已完成，其余待实施）

目标与完整契约见 `docs/08-PHASE7-GAME-EXECUTOR-PLAN.md`；本表只做推进顺序和完成标准摘要。

| 顺序 | 任务块 | 必做内容 | 完成标准 |
|---|---|---|---|
| 1 | 核心日常闭环（高优先级） | `presetteam_getinfo` BFS 解析、`presetteam_saveteam` 切换与 `try/finally` 恢复；`system_getdatabundlever` + 不可变官方 `config.json` 缓存；用 `role.dailyTask` 补差并领取 `task_claimdailypoint` / `task_claimdailyreward`（及周常）；竞技场（服务端时间 UTC+8、六点至二十二点、目标选择与战斗）；军团/每日 BOSS 次数与今日 BOSS ID | **已完成（2026-12-18）**：服务端状态驱动；阵容取消/失败/UNKNOWN 恢复；日志/审计无凭据；注入 WS 测试覆盖成功、失败、取消、`UNKNOWN` |
| 2 | 9 类高频批量专项动作（中优先级） | `climb_tower`、`climb_weird_tower`、`batch_fish`、`batch_recruit`、`black_market_sync`、`redeem_codes`、`boss_tower`、`camp_challenge`、`legacy_claim`；幂等错误码跳过、步骤边界取消、可配置命令间隔 | **已完成（2026-12-18）**：每个动作有参数约束、命令序列、回读/校验和单元/集成测试；写后未知不重发 |
| 3 | 前端配置与观测 | `TemplatesPage` 表单化参数 + 高级 JSON 双向同步、19 个预设覆盖、64KB 实时校验；`RunDetailPage` SSE/轮询模式指示与级别/关键词/账号筛选；评估 Token 保险箱一键 `role_sync` 探活 | 单测、E2E、Kettu 浏览器真实页面验证 0 控制台错误；不引入非微信扫码的 Token 入口 |
| 4 | 真机联调准备与验收 | 扩展 `GameSessionAndWorkerIntegrationTest`；全量门禁；更新 `docs/07-NEXT-STEPS.md`；按 `docs/ops/LIVE-GAME-DEBUG-GUIDE.md` 用测试号先跑 `role_sync` 与 `hang_up_claim` 核对真实协议字段 | 后端、前端、E2E、迁移、compose 全绿；`docs/api/G7-VERIFICATION.md` 只在实跑后生成 |

可选增强（不作为 G7 阻断项）：`POST /api/v1/game-tokens/{id}/connectivity-checks`，由后端创建一次性 `role_sync` Run 并返回 `runId`。若实施，必须同步导出 OpenAPI 并运行 `pnpm generate:api`；不实施则使用本手册的手工 `role_sync` 计划路径。

---

## 6. 收尾项

| 收尾项 | 当前事实 | 执行动作 | 完成标准 |
|---|---|---|---|
| 管理员停用原生 Redis | 本机 `Redis` 可能仍为 `Running / Automatic`；Docker 开发 Redis 已映射到 `16379` | 在管理员终端执行 `docs/ops/2026-12-16-redis-windows-service.md` 中的命令，并把输出补录到该文件 | `Status = Stopped`、`StartType = Manual`；后端 local profile 仍连接 Docker Redis 的 `16379` |
| GameFrame 兼容岛 | ADR 0005 已决定不迁入；真实游戏 WSS 会话已由 Phase 7 第一批落地 | 如无浏览器实时游戏视图需求继续延后；需要时另做 ADR 评审 | 结论明确；不阻塞 G7；若实施须满足一次性短时效、最小权限、iframe 隔离、不得存入浏览器持久存储或重新引入手机号登录 |
| T9 真实后端联调 | **已闭环**（2026-12-18）：local 与生产栈完成 preview → confirm → reveal 抽样 → 对账，`secretScan.leaks=0` | 无 | 保留在 `docs/api/G6-VERIFICATION.md` 作为证据 |
| G1 执行记录 | **已闭环**（2026-12-18）：`docs/02-SCAFFOLD-EXECUTION-PLAN.md` S4～S9 与 G1 记录已补齐 | 无 | 无空记录 |

## 7. 验收门禁与命令

以下命令按仓库现有脚本核对；实际验收时记录真实输出与版本，不把未执行命令写成通过。

### 7.1 可复制门禁命令

```powershell
# 从仓库根目录开始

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

# 迁移工具单测
cd scripts\migration
node --test
cd ..\..

# 本地依赖配置检查
docker compose -f compose.dev.yaml config --quiet
```

接口契约变更时，再执行：

```powershell
cd frontend
pnpm generate:api
cd ..
```

`pnpm generate:api` 通过临时目录固定使用 TypeScript 5.9.3 与 openapi-typescript 7.13.0 生成 `frontend/src/types/api.gen.ts`（读取 `docs/api/openapi-v1.json`）。执行后检查契约与生成类型的 diff，并一起提交。

### 7.2 G7 通过标准

| 门禁 | 通过标准 | 证据落点 |
|---|---|---|
| **G7-核心日常** | 阵容 BFS 与 `try/finally` 恢复、`system_getdatabundlever` + 不可变 `config.json`、`role.dailyTask` 三态补差、积分/活跃度领奖、竞技场（服务端 UTC+8）、军团/每日 BOSS 均有实现与自动化测试 | `GameSessionAndWorkerIntegrationTest`、相关单测、`docs/api/G7-VERIFICATION.md` |
| **G7-批量专项** | 9 类动作按统一契约实现；写命令遵守幂等跳过、取消检查、命令间隔、写后校验与 `UNKNOWN` 不重发 | 后端集成测试、真实服首测记录或边界说明 |
| **G7-前端** | 模板表单/高级 JSON 双向同步、19 项预设、64KB 校验、Run SSE/轮询模式与级别/关键词/账号筛选；Token 探活若实施需有对应测试 | 前端单测、Playwright E2E、Kettu 浏览器实际验证 |
| **G7-全量门禁** | `backend` clean verify、前端 lint/typecheck/test/build、Playwright `--repeat-each=3`、迁移工具 `node --test`、compose config 全绿 | `docs/api/G7-VERIFICATION.md` 的证据表 |
| **G7-零泄露** | `task_logs`、`audit_logs`、SSE、异常、前端响应与本地控制台均无凭据、`?p=` 或完整密钥；Token 唯一入口仍为微信扫码 | 安全扫描结果、测试断言、`docs/ops/LIVE-GAME-DEBUG-GUIDE.md` 第 6.3 节 |

> 只有代码实现完成、上述证据真实存在、且 `docs/api/G7-VERIFICATION.md` 按「结论 → 证据 → 边界与遗留 → 复现」写完，才能把 Phase 7 第二批标为完成。

## 8. 风险与依赖

| 风险 | 影响 | 缓解措施 |
|---|---|---|
| 真实游戏协议字段在多版本/多入口下漂移 | 阵容、日常、BOSS 读错字段导致误写或漏做 | 先按 `docs/ops/LIVE-GAME-DEBUG-GUIDE.md` 用测试号跑 `role_sync`/`hang_up_claim`；BFS/宽容解析；字段异常时停止写操作 |
| 凭据经 URL、日志、异常或审计泄露 | 账号被盗、红线失守 | 仅 `TokenCipher`/`GameSessionManager` 内存解密；`maskedEndpoint` 去 query；不要引入任何全量响应日志；自动化 leak scan |
| 写命令结果未知时重试 | 重复领奖、重复战斗、状态不可控 | `GameCommandUncertainException` → `UNKNOWN` → Run 停止；任何恢复/重试都限定于服务端明确拒绝的幂等/无副作用情况 |
| 多人/多 Worker/多标签并发同一账号 | 重复操作、限流、阵容互相覆盖 | 当前信号量为 Worker 进程内；Run 作用域复用、单账号同 Run 顺序执行，联调保持单 Worker；多 Worker 同账号串行需在第二批补分布式锁 |
| `config.json` 或本地缓存被当成进度源 | 日常跳过/重复 | 只缓存不可变官方配置；每次以 `role_getroleinfo`/查询命令为状态真相源 |
| 前端表单覆盖未知 JSON 键或 `steps` | 用户配置丢失 | 表单按已知键合并；未知键保留；`steps` 使用高级 JSON 并提示；保存前 64KB 校验 |
| 日志筛选绕过后端权限或重新订阅 SSE | 漏日志、丢 `seq`、额外连接 | 筛选在客户端内存日志上进行；SSE 继续 Bearer 流式请求与 `Last-Event-ID`；不把 Access Token 放 URL |
| OpenAPI 与前端类型漂移 | 类型错误或联调失败 | 仅在接口变更时重新导出 `docs/api/openapi-v1.json` 并执行 `pnpm generate:api`，检查 diff |
| 真实生产误操作 | 账号风险、线上污染 | 本阶段只本地/受控测试号；不部署、不切流量；不 `git push` 除非用户明确要求 |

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
