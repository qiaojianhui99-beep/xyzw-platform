# 下一步做什么：从 G4 到 G5/G6

| 项目 | 内容 |
|---|---|
| 文档性质 | 当前进度盘点、下一步执行顺序与验收清单 |
| 编写日期 | 2026-12-18 |
| 编写基线 | `7eb70d8`（分支 `kettu/add-next-steps-doc`，与 main 一致） |
| 主要读者 | 项目维护者、后续接手的开发者、协助编码的 AI 会话 |
| 使用方法 | 先读第 0～2 节确认位置；按第 3～5 节顺序执行；每完成一项在附录 A 回填；未过 G5/G6 不进入下一阶段 |
| 细节依据 | `docs/01`～`06`、`docs/05a`、`docs/api/G3-VERIFICATION.md`、`docs/api/G4-VERIFICATION.md`、`docs/adr/0004-auth-session-hardening.md`、`docs/adr/0005-gameframe-island-deferral.md`、`docs/migration/README.md`、`docs/ops/2026-12-16-redis-windows-service.md` |

> 本文只回答三句话：**现在到哪了、下一步先做什么、怎样算做完**。具体设计与约束以链接的原始文档为准，不在这里重写。

## 0. 执行摘要

当前基线：**Phase 0～6 全部完成，G0～G6 已通过**（2026-12-18 更新）。

执行状态：

1. 收尾项：G1 执行记录已补齐（`docs/02-SCAFFOLD-EXECUTION-PLAN.md`），T9 真实后端联调已通过；仅剩**管理员停用本机原生 Windows Redis 服务**（需提权终端执行 3 行命令，不阻断任何功能）。
2. Phase 5 已完成（P5-1～P5-5，G5 通过，记录见 `docs/api/G5-VERIFICATION.md`）。
3. Phase 6 已完成（P6-1～P6-5，G6 通过，记录见 `docs/api/G6-VERIFICATION.md`；部署/备份手册与灰度/回滚手册已落盘 `docs/ops/`）。
4. 后续按需项：目标生产主机按 `docs/ops/DEPLOYMENT-AND-BACKUP.md` 与 `docs/ops/CANARY-AND-ROLLBACK.md` 执行实际流量灰度切换；真实游戏 WebSocket 会话与 GameFrame 兼容岛仍按 ADR 0005 条件单独评审。

## 1. 当前进度盘点

| 阶段 | 已落地内容 | 门禁与记录 | 当前状态 |
|---|---|---|---|
| Phase 0 | Boot 4.2 + Flex + Flyway + Knife4j 组合、React 19 前端骨架、兼容性 Spike | G0 已达成 | 完成 |
| Phase 1 | `compose.dev.yaml`、后端分层与健康探针、前端脚本、CI 工作流 | **G1 通过**；S4～S9 与远端 CI 记录已补齐至 `docs/02` | 完成 |
| Phase 2 | 注册/登录/刷新/登出/改密、双 Token、Redis 会话、跨页签刷新收敛 | **G2 通过**；ADR 0004 已落地 | 完成 |
| Phase 3 | Token 保险箱、审计、任务模板/计划/Run、`user_storage`、迁移工具 | **G3 通过**，记录见 `docs/api/G3-VERIFICATION.md`；T9 真实后端联调已通过 | 完成；仅余本机原生 Redis 管理员停用 |
| Phase 4 | 微信扫码、应用壳/双主题、Token 保险箱、模板/计划/Run、日志轮询、设置云同步、管理端；T7 按 ADR 0005 延后兼容岛，T8 完成 G4 | **G4 通过**：后端 150/150、前端 32/32、E2E 15/15、迁移工具 3/3，记录见 `docs/api/G4-VERIFICATION.md` | 完成 |
| Phase 5 | Java `game-protocol`、BON 协议、Worker、SSE | **G5 通过**（2026-12-18）：`docs/api/G5-VERIFICATION.md`；后端 165/165（game-protocol 7 + app 158）、前端 39/39、E2E 15/15 | 已完成 P5-1～P5-5；真实游戏 WebSocket 会话与 GameFrame 兼容岛按 ADR 0005 延后 |
| Phase 6 | 多阶段 Dockerfile、`compose.yaml`、`.env.example`、Nginx 同源反代、备份恢复与灰度回滚手册/脚本 | **G6 通过**（2026-12-18）：`docs/api/G6-VERIFICATION.md`；后端 167/167、前端 39/39、E2E 15/15、迁移 3/3；容器栈 6 服务 healthy、恢复演练 RTO `16.49s` | 已完成 P6-1～P6-5（生产主机实际流量放量待上线窗口按手册执行） |

> 当前 OpenAPI 为 **38 个 path、65 个 schema**（`docs/api/openapi-v1.json`，OpenAPI 3.1.0；Phase 5 新增 `SseEmitter`）。`G3-VERIFICATION.md` 中的 35/59、`07` 初稿的 38/64 均为历史快照。

### 已完成但未收尾

| 事项 | 当前事实 | 归属 | 完成标准 |
|---|---|---|---|
| 原生 Windows Redis 服务 | 本机 `Redis` 仍为 `Running / Automatic`（当前会话非管理员 `IsAdmin=False`）；Docker Redis 已映射到 `16379` 且生产容器仅内网通信 | 本地环境收尾（需管理员终端） | 管理员停用并改为 `Manual`，输出补录到 `docs/ops/2026-12-16-redis-windows-service.md` |
| T9 真实后端联调 | **已完成**（2026-12-18）：已在 local 后端与 Docker 生产栈分别完成 preview → confirm → reveal 抽样 → 对账 | 已闭环 | 退出码 0、对账不变量全 `true`、`secretScan.leaks=0` |
| G1 执行记录 | **已完成**（2026-12-18）：`docs/02-SCAFFOLD-EXECUTION-PLAN.md` 的 S4～S9 与 G1 勾选已按提交与 GitHub Actions 记录补齐 | 已闭环 | 无空记录 |
| GameFrame 兼容岛 | ADR 0005 已采纳：Phase 4 不迁入 `public/game/**`，不新增 `/game` 路由或占位页 | 条件触发项 | 仅在需要浏览器实时游戏视图时单独评审；不阻塞 G5/G6 |

## 2. 下一步总览与顺序

```mermaid
flowchart TD
    G4["G4 已通过<br/>基线 7eb70d8"] --> CLEAN["收尾项<br/>停用原生 Redis · 补 G1 记录"]
    CLEAN -.可并行.-> T9["T9 真实后端联调"]
    CLEAN --> P51["P5-1<br/>game-protocol 模块"]
    P51 --> P52["P5-2<br/>高频命令黄金对拍"]
    P52 --> P53["P5-3<br/>SKIP LOCKED Worker"]
    P53 --> P54["P5-4<br/>SSE 实装与前端切流"]
    P52 --> P55["P5-5 / G5<br/>验收与文档"]
    P53 --> P55
    P54 --> P55
    P55 --> P61["P6-1<br/>镜像 / compose"]
    P61 --> P62["P6-2<br/>Nginx 同源反代"]
    P62 --> P63["P6-3<br/>真实迁移 / 备份恢复演练"]
    T9 --> P63
    P63 --> P64["P6-4<br/>灰度切换与回滚"]
    P64 --> P65["P6-5 / G6<br/>验收与运维文档"]
    P53 -.触发条件.-> GF["GameFrame 兼容岛<br/>ADR 0005 单独评审；不阻塞 G5"]
```

依赖规则：

1. **先收尾，再开工。** 原生 Redis 与 G1 记录先处理；T9 可与 Phase 5 并行。
2. **协议先于真实执行。** P5-2 不通过，P5-3 只能使用 Mock 执行器，不得连接真实游戏服务器。
3. **SSE 不绕开鉴权。** 使用可携带 Bearer 的流式请求或短期流票据；不得把 Access Token 拼进 URL；轮询降级保留到 SSE 稳定。
4. **G5 + T9 才能进入 Phase 6。** G5 未通过、T9 未完成或回滚/恢复步骤未评审前，不做真实流量切换。
5. **兼容岛是条件项。** 只有在 P5-2/P5-3 就绪且仍需要浏览器实时游戏视图时，才按 ADR 0005 单独评审；它不阻塞 G5。

## 3. Phase 5：Java Worker 与 BON 协议

目标：把游戏协议、队列执行和日志流从浏览器控制面中分离，做到「关闭浏览器后任务仍能执行、多个 Worker 不重复执行、协议字节与旧实现一致」。

### 3.1 任务拆解

| 任务 | 内容 | 验收标准 |
|---|---|---|
| P5-1 `game-protocol` 模块 | 在 `backend/pom.xml` 增加 `game-protocol` 模块；模块不依赖 Spring Web；承接 BON 编解码、三通道封装与命令注册表；评估并迁移可复用的 `BonCodec`、`GameEnvelopeCodec` 对拍资产 | 模块可独立测试；现有 `WechatProtocolCodecTest` 回归通过；无循环依赖、无 Spring Web 依赖 |
| P5-2 高频命令黄金样本对拍 | 从旧仓库 `src/utils/bonProtocol.js` 与命令表导出高频命令夹具：明文、`lx`/`x` 封装、响应解析；实现编码、解码、坏帧拒绝与命令注册表映射 | 高频命令逐字节 100% 一致；解码往返一致；坏帧不吞错；测试不依赖外网 |
| P5-3 SKIP LOCKED Worker | 调度器按计划生成幂等 `PENDING` Run（`UNIQUE(task_id, scheduled_for)`）；Worker 用 `SELECT ... FOR UPDATE SKIP LOCKED` 领取；补齐租约续期、过期回收、步骤 checkpoint、取消检查、单调日志序号与 `UNKNOWN` 保护 | 两个 Worker 并发不重复执行；进程崩溃后租约到期可回收；取消在步骤边界生效；步骤结果未知不自动重发；日志与审计无敏感值 |
| P5-4 SSE 实装与前端切流 | 替换 `GET /api/v1/task-runs/{id}/events` 的 501；Worker 发布事件，API 先订阅 Redis Pub/Sub 再从 PostgreSQL 按 `Last-Event-ID` 补齐并去重；SSE 使用 `id = seq` 与心跳；前端从 2 秒轮询切到 SSE，保留轮询降级 | 断线重连无丢失、无重复；浏览器关闭后后台仍执行；Access Token 不出现在 URL；现有 `TaskRunIntegrationTest` 的 501 断言改为流式断言；轮询降级可用 |
| P5-5 G5 验收与文档 | 将黄金样本、多 Worker 并发、租约回收、取消/checkpoint、SSE 重连纳入自动化；产出 `docs/api/G5-VERIFICATION.md` 并回填本文件附录 A | 后端 `clean verify` 与前端 E2E 全绿；验证记录包含结论、证据、边界、复现；测试类、文件与运行命令可复现 |

### 3.2 关键实现边界

- **协议先于 Worker。** P5-2 不通过，P5-3 只能使用 Mock 执行器，不得连接真实游戏服务器。
- **PostgreSQL 仍是任务真相源。** Redis 只用于事件、会话和限流；不得用 Redis 列表替代 `scheduled_task_runs` 的持久状态。
- **SSE 鉴权沿用 Bearer。** 原生 `EventSource` 不能直接设置 `Authorization`；应使用可携带 Bearer 的流式 fetch 或单独设计的短期流票据，不能把 Access Token 拼进查询串。
- **副作用不盲目重试。** 步骤结果未知时标记 `UNKNOWN`，等待人工或下一轮判定，不自动重复发送可能产生副作用的命令。
- **日志零泄露。** 任务日志、SSE 事件和审计 detail 都不得包含游戏凭据、平台 Token 或完整密钥。

## 4. Phase 6：容器化部署与切换

目标：形成可重复构建、可备份恢复、可灰度回滚的生产部署，而不是只把本地服务塞进一个容器。

### 4.1 任务拆解

| 任务 | 内容 | 验收标准 |
|---|---|---|
| P6-1 多阶段镜像与编排 | 新增后端/前端多阶段 Dockerfile、`compose.yaml`、`.env.example`；API 与 Worker 共用后端镜像，用 `prod,api` / `prod,worker` 区分，Worker 设置 `SPRING_FLYWAY_ENABLED=false`；PostgreSQL/Redis 使用持久卷与健康检查，密钥只经环境变量或密钥管理注入 | 镜像可重复构建；栈可健康启动；数据卷持久化；端口不暴露公网；镜像与配置中无明文密钥 |
| P6-2 Nginx 同源反代 | Nginx 托管前端静态文件，`/api/v1/**` 反代到 `api:8080`；SSE 配置 `proxy_buffering off` 与 `proxy_read_timeout 3600s`；生产关闭 `/doc.html`、`/v3/api-docs` 并设置 `XYZW_API_DOCS_ENABLED=false` | Refresh Cookie 同源可用；SSE 不被缓冲；生产文档入口返回 404；安全头生效 |
| P6-3 真实迁移与恢复演练 | 在预发或隔离环境用真实旧数据跑 T9：preview → confirm → 对账；执行 `pg_dump` 备份、恢复演练和回滚快照；记录实测 RPO/RTO | 对账不变量成立；报告 `secretScan.leaks=0`；恢复后数据可用；实测值对照基线 RPO ≤ 24h、RTO ≤ 4h |
| P6-4 灰度切换与回滚 | 保留旧仓库/旧后端只读回滚窗口；按用户或任务小流量切换；监控 5xx、Refresh 重放、队列积压和 Worker 租约超时；写清扩量阈值、回滚阈值和负责人 | 达到观察窗口后再扩量；触发阈值时能切回旧链路；切换与回滚步骤有实际演练记录 |
| P6-5 G6 验收与运维文档 | 将实际执行过的构建、部署、备份恢复、灰度与回滚命令写入 `docs/ops/`；产出 G6 验收记录并回填本文件附录 A | G6 记录只写实际执行的命令与证据；从干净环境可按文档复现；未经验证的占位命令不得写成通过 |

### 4.2 进入 Phase 6 前必须满足

- G5 通过，且至少完成一次多 Worker 并发与租约回收演练；
- SSE 重连与前端轮询降级路径在浏览器中验证；
- T9 真实后端联调完成，迁移报告 `secretScan.leaks=0`；
- 旧仓库/旧后端的只读回滚窗口和备份恢复步骤已评审。

## 5. 收尾项

| 收尾项 | 当前事实 | 执行动作 | 完成标准 |
|---|---|---|---|
| 管理员停用原生 Redis | 本机 `Redis` 仍为 `Running / Automatic`；端口隔离已生效 | 在管理员终端执行 `docs/ops/2026-12-16-redis-windows-service.md` 中的命令，并把输出补录到该文件 | `Status = Stopped`、`StartType = Manual`；后端 local profile 仍连接 Docker Redis 的 `16379` |
| 跑 T9 真实后端联调 | 迁移工具单测 3/3 通过；真实后端联调 **NOT RUN** | 启动 local 后端，按 `docs/migration/README.md` 用规范化快照执行 preview → confirm → 对账 | 退出码 0；对账不变量成立；报告 `secretScan.leaks=0`；报告与日志无凭据明文 |
| 补 G1 执行记录 | `02` 中 S4～S7、S9 为空；S8 的 GitHub 实际执行结果待核对 | 依据真实提交、CI 或本地运行证据回填 `02` 执行记录表，补记 S4～S7、S9 与 S8 结果 | 不再有空记录；每行都有日期、实际结果与异常处置；不阻断 Phase 5 |
| GameFrame 兼容岛 | ADR 0005 已决定 Phase 4 不迁入；当前无 `public/game/**`、`GameFrame`、`/game` | P5-2/P5-3 就绪后，如仍需要浏览器实时游戏视图，再单独评审并补 ADR；否则保持延后 | 结论明确；若实施，凭据一次性、短时效、最小权限，iframe 隔离，不写入 `localStorage` / `sessionStorage` / IndexedDB，不进入 `user_storage` 云同步，不重新引入 `/api/hortor-ucenter` 或手机号验证码登录 |

管理员停用原生 Redis 的命令（来自现有 ops 记录）：

```powershell
Stop-Service -Name Redis -Force
Set-Service -Name Redis -StartupType Manual
Get-Service Redis
```

## 6. 验收门禁与命令

以下命令来自现有 `backend/pom.xml`、`frontend/package.json`、CI 工作流与 G4 验收记录。编写本篇时实际重跑了迁移工具单测和 `compose.dev.yaml` 配置校验；其余命令按仓库文件与既有 G4 记录核对。路线图不把未执行命令当成验收结论。

### 6.1 当前可复制的门禁命令

```powershell
# 从仓库根目录开始

# 后端全量（含 Testcontainers PostgreSQL/Redis 集成测试）
cd backend
.\mvnw.cmd clean verify -B -ntp
cd ..

# 前端四件套 + E2E
cd frontend
pnpm lint
pnpm typecheck
pnpm test
pnpm build
pnpm test:e2e
cd ..

# 稳定性复跑（沿用 G4 的 3 轮）
cd frontend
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

`pnpm generate:api` 在临时目录固定使用 TypeScript 5.9.3 与 openapi-typescript 7.13.0 生成 `frontend/src/types/api.gen.ts`。执行后检查契约与生成类型的 diff，并一起提交。

### 6.2 G5 / G6 通过标准

G4 已通过，不在本文重复设门禁；当前基线证据见 `docs/api/G4-VERIFICATION.md`。

| 门禁 | 通过标准 | 证据落点 |
|---|---|---|
| **G5** | 高频命令黄金样本逐字节 100% 一致；解码往返与坏帧拒绝通过；两个 Worker 并发不重复执行；租约回收、取消、checkpoint 生效；关闭浏览器后任务继续；SSE 重连无丢失、无重复且保留轮询降级；日志与审计零敏感值；后端 `clean verify` 与前端 E2E 全绿 | `docs/api/G5-VERIFICATION.md`（P5-5 产出），并回填本文件附录 A |
| **G6** | 多阶段镜像可重复构建；compose 栈健康启动；Nginx 同源反代、SSE 不缓冲、生产文档入口 404；真实迁移对账与 `secretScan.leaks=0`；备份恢复演练通过并记录 RPO/RTO；灰度与回滚路径可执行 | `docs/ops/` 的运行记录与 G6 验收记录，并回填本文件附录 A |

### 6.3 验收记录结构

- G5/G6 验收记录沿用 `docs/api/G3-VERIFICATION.md`、`docs/api/G4-VERIFICATION.md` 的四段式：**结论 → 证据 → 边界与遗留 → 复现**。
- 如需新的架构或边界决策（例如 GameFrame 兼容岛、部署取舍），沿用 `docs/adr/0004-auth-session-hardening.md` 的三段式：**背景 → 决策 → 影响**。
- Phase 6 的命令只在 Dockerfile、`compose.yaml`、Nginx 配置和运维脚本实际落地并执行后写入 G6 记录；不要提前复制不存在的命令。

## 7. 风险与依赖

| 风险 | 影响 | 缓解措施 |
|---|---|---|
| 逆向 BON/LZ4/三通道封装字节与原版有细微差异 | Worker 发出的命令被游戏服务器拒绝，或响应解析错误 | 先做 P5-2 黄金样本逐字节对拍；保留失败样本与 diff；对拍未过不接真实连接 |
| SSE 从轮询切流后鉴权、代理缓冲或断线重连处理不当 | 日志中断、重复、泄露 Access Token 或页面卡死 | 使用 Bearer 流式请求而非 URL Token；事件 `id = seq`；按 `Last-Event-ID` 从 PostgreSQL 补齐；保留 2 秒轮询降级；Phase 6 的 Nginx 关闭缓冲 |
| 多 Worker 租约或领取实现错误 | 同一 Run 被执行两次，或崩溃后永久卡住 | `FOR UPDATE SKIP LOCKED` 领取；租约续期与过期回收；步骤幂等与 `UNKNOWN` 保护；并发集成测试 |
| 真实迁移或灰度切换失败 | 旧数据丢失、凭据泄露或无法回滚 | 先预览后确认；对账不变量；密钥扫描；备份恢复演练；保留旧链路只读回滚窗口；按小流量逐步放量 |
| T7 暂缓兼容岛后产品突然需要实时游戏页 | Phase 5 范围反弹，拖住 G5 | ADR 0005 明确触发条件；P5-2/P5-3 就绪后再单独评审；不作为 G5 阻塞项；若走 WebSocket 网关另做威胁评估 |
| OpenAPI 与前端类型漂移 | 前端类型错误或联调失败 | 每次后端接口变更后重新生成 `api.gen.ts` 并检查 diff；当前 CI 尚无契约漂移检查，后续补入 |

关键依赖：

- P5-3 的真实执行依赖 P5-2 对拍通过；P5-3 之前只允许 Mock 执行器。
- G5 依赖 P5-1～P5-4 的自动化证据；SSE 未稳定前不能关闭轮询降级。
- Phase 6 依赖 G5、T9、SSE 浏览器验证与回滚/恢复评审；GameFrame 兼容岛不阻塞 G5 或 Phase 6。

## 附录 A：执行记录模板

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
| Phase 7 真实游戏 WSS 会话与业务执行器 | 2026-12-18 | 新增 `integration.game`（`GameCredentialParser` + SSRF 白名单、`GameErrorCodes`、`JdkWebSocketGameSession` 二进制分片/单调 `ack`/连续 `wireSeq`/定时心跳/超时 UNKNOWN、`GameSessionManager` 全局并发信号量与 Run 作用域复用）、`HangUpSlotCalculator`、`GameActionExecutor`（10 类高频预设 + 通用 `game` 单命令）与前端任务模板一键预设填充 | ① JDK `WebSocket.sendBinary` 不允许并发写，以 `sendLock` 串行化心跳与业务帧；② 仅显式 `type=game/game_action` 或新预设 `kind` 触发真实外连，保留既有 `daily`/`sign_in` 空配置测试向后兼容 | 后端 `173/173`（新增嵌入式 RFC 6455 二进制 WS 集成测试 3 + 凭据/挂机单测 3）；前端单测 `40/40`；E2E `15/15`；Kettu 浏览器核验模板预设交互通过 |
| GameFrame 兼容岛（仅触发时） |  | 按 ADR 0005 保持延后 |  |  |
