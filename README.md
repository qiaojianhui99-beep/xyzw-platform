# xyzw-helper-v2

游戏凭证管理 + 游戏协议会话 + 任务编排 的前后端分离重构版本（方案 A：独立新仓库）。

- 架构与路线图：[docs/01-REFACTOR-ARCHITECTURE.md](docs/01-REFACTOR-ARCHITECTURE.md)
- 当前阶段执行手册：[docs/02-SCAFFOLD-EXECUTION-PLAN.md](docs/02-SCAFFOLD-EXECUTION-PLAN.md)
- 认证设计与执行记录：[docs/03-AUTH-DESIGN.md](docs/03-AUTH-DESIGN.md)
- 后端工程约定与参考取舍：[docs/04-BACKEND-ENGINEERING-CONVENTIONS.md](docs/04-BACKEND-ENGINEERING-CONVENTIONS.md)
- 下一步执行清单：[docs/07-NEXT-STEPS.md](docs/07-NEXT-STEPS.md)
- Phase 7 第二批实施与契约：[docs/08-PHASE7-GAME-EXECUTOR-PLAN.md](docs/08-PHASE7-GAME-EXECUTOR-PLAN.md)
- Phase 8 生产加固、真机全动作验证与可观测运维（P8-1 已实现，P8-2 B1 已真机通过；其余待实施）：[docs/09-PHASE8-PRODUCTION-HARDENING-PLAN.md](docs/09-PHASE8-PRODUCTION-HARDENING-PLAN.md)
- 本地真机联调手册：[docs/ops/LIVE-GAME-DEBUG-GUIDE.md](docs/ops/LIVE-GAME-DEBUG-GUIDE.md)

技术栈：React 19 + Vite + TypeScript + Ant Design 6（`frontend/`）；Java 21 + Spring Boot 4.2 + MyBatis-Flex + PostgreSQL 17 + Redis 8（`backend/`）。

当前进度：Phase 0～7 已全部落地并通过 G0～G7。Phase 7（真实游戏 WSS 会话层、核心日常闭环与阵容恢复、9 类高频批量专项动作、19 项预设表单/JSON 双向编辑、Run 实时 SSE 观测与多维筛选、微信扫码长轮询加固及真实游戏服 `role_sync` / `hang_up_claim` 首测与零凭据泄露核验；后端 `230/230`、前端单测 `49/49`、E2E `18/18`、迁移工具 `3/3`，G7 验收见 [docs/api/G7-VERIFICATION.md](docs/api/G7-VERIFICATION.md)）。Phase 0～3（认证、Token 保险箱、审计、任务域、云同步、迁移工具及 T9 真实后端联调，G3 通过）；2026-12-17 完成全部复审整改 R1～R10（见 [docs/05a-PHASE3-REVIEW-FIX-PLAN.md](docs/05a-PHASE3-REVIEW-FIX-PLAN.md) §8）。Phase 4（应用壳/双主题、Token 保险箱与微信扫码、任务模板/定时计划、Run 时间线与日志、个人设置/云同步、管理端，G4 验收见 [docs/api/G4-VERIFICATION.md](docs/api/G4-VERIFICATION.md)）。Phase 5（`game-protocol` 黄金样本逐字节对拍、SKIP LOCKED Worker、SSE 实时日志与前端降级轮询，G5 验收见 [docs/api/G5-VERIFICATION.md](docs/api/G5-VERIFICATION.md)）。Phase 6（前后端多阶段 Dockerfile、`compose.yaml`、Nginx 同源反代与 SSE 无缓冲、备份恢复演练 RTO 16.49s 与灰度回滚手册，G6 验收见 [docs/api/G6-VERIFICATION.md](docs/api/G6-VERIFICATION.md)）。运维部署与切换手册见 [docs/ops/DEPLOYMENT-AND-BACKUP.md](docs/ops/DEPLOYMENT-AND-BACKUP.md) 与 [docs/ops/CANARY-AND-ROLLBACK.md](docs/ops/CANARY-AND-ROLLBACK.md)；总进度与边界见 [docs/07-NEXT-STEPS.md](docs/07-NEXT-STEPS.md)；本地真机联调见 [docs/ops/LIVE-GAME-DEBUG-GUIDE.md](docs/ops/LIVE-GAME-DEBUG-GUIDE.md)。G7 已通过，Phase 8 已启动：P8-1 上线前硬缺陷（Cron 时区、生产游戏参数透传、跨 Worker 同账号锁、Token 过期写回与微信扫码原地续期）已实现并完成本地定向测试/真实浏览器验证；P8-2 B1 只读日常基线已真机通过；B2～B4、P8-3～P8-4 与 G8 仍待完成（见 [docs/09-PHASE8-PRODUCTION-HARDENING-PLAN.md](docs/09-PHASE8-PRODUCTION-HARDENING-PLAN.md)）。

后端验证：在 `backend/` 执行 `./mvnw verify`（Windows：`.\mvnw.cmd verify`），集成测试需要 Docker，自动创建独立 PostgreSQL 17 和 Redis 8.2 容器，不使用本地开发库。前端验证：在 `frontend/` 执行 `pnpm lint && pnpm typecheck && pnpm test && pnpm build`。

## 旧版功能迁移

接手开发先读[新版开发交接手册](docs/12-ENGINEERING-HANDOFF.md)，其中包含最新范围、启动步骤、待办工单和验收口径。游戏助手包含游戏功能、日常任务、批量日常、主线推关和盐场战况。当前有 47 个批量预设及独立只读盐场查询。

## 批量日常

在控制台或侧栏打开“批量日常” (`/tasks/batch`)，按组筛选并勾选账号，再按执行顺序勾选功能。齿轮可调整参数。点击“开始执行”会立即提交一次任务，最多选择 100 个可用账号。部分功能会消耗游戏资源。停止操作会取消后续执行，已完成的操作不会回滚。

- `POST /api/v1/task-runs/batch` 提交账号 ID 与内置动作，按用户和请求编号去重。`V12__batch_runs.sql` 为单次任务保存独立快照，不创建模板或定时计划。
- `GET /api/v1/task-runs/batch` 查询当前用户的批量记录。详情、日志流、轮询与取消沿用原有执行接口。刷新页面会显示最近一次批量执行，其他记录可在“执行记录”里选择“批量日常 · 单次执行”查看。
- 升级时先停止旧 Worker，再由新版 API 执行 Flyway 迁移，然后启动新版 Worker。常规 Worker 接收两类任务。仅在本地运行批量日常时，可在 local 启动参数中加入 `--xyzw.worker.enabled=true --xyzw.worker.batch-only=true`，该进程会跳过定时扫描和计划任务队列。

## 默认管理员账号

> 环境隔离：`V3__seed_admin.sql` 位于 `backend/app/src/main/resources/db/seed-local/`，仅 `local` / `test` profile 加载（`spring.flyway.locations: classpath:db/migration,classpath:db/seed-local`）。默认配置与 `prod` profile 仅加载 `classpath:db/migration`，**生产环境不会自动创建默认管理员账号**，需由运维手工初始化（见 [docs/03-AUTH-DESIGN.md](docs/03-AUTH-DESIGN.md) §1）。

本地开发与测试环境由 `backend/app/src/main/resources/db/seed-local/V3__seed_admin.sql` 创建默认账号：

- 用户名：`admin`
- 初始密码：`Admin123456`
- 角色：`ROLE_ADMIN`、`ROLE_USER`

密码以 BCrypt（强度 10）哈希保存。新设备以 `local` profile 启动后端时，Flyway 会自动创建该账号；已有本地库如曾应用过早期版本的 V3（校验和不同），可按需执行 `flyway repair` 或重建本地开发库卷。

该初始密码满足新密码设置的“至少 8 位且同时包含字母与数字”策略；首次登录后请通过改密接口改为新的强密码。

若数据库已通过 V1、V2 建好用户及角色表，也可以从项目根目录手动导入：

```powershell
psql -h localhost -U xyzw -d xyzw_helper -v ON_ERROR_STOP=1 --single-transaction -f backend/app/src/main/resources/db/seed-local/V3__seed_admin.sql
```

V3 支持重复导入，不会重置已有 `admin` 账号的密码、显示名、状态或认证版本；管理员角色关联也不会重复。首次登录后应修改初始密码。
