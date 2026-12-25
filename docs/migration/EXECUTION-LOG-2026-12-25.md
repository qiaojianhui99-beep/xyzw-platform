# XYZW 迁移第一阶段实施与验证日志（2026-12-25）

| 项目 | 内容 |
|---|---|
| 执行日期 | 2026-12-25 |
| 执行范围 | 第一阶段代码合流与门禁闭环（T01–T07） |
| 集成分支 | `migrate/integration-20261225` |
| 集成 worktree | `C:\TSCode\My\xyzw-worktrees\migrate-integration-20261225\xyzw-helper-v2` |
| 合流底座 | `origin/main` = `d55dc7c57b615c1e65725005c6dc211f6f2226bc` |
| 冻结基线 | 本地 `main` = `b4fb7c754beca9a6226669a19db664b90d9ed3bd`（未改动） |
| 交接包 SHA-256 | `9FF1339551D3964747C6031784FD912CF8D638E8FF9648E5F6202B00345C422C`（`xyzw-v2-研发交接源码.zip`，401 条目均包含在主工作区） |
| 主工作区 WIP 离线封存 | `C:\TSCode\My\xyzw-snapshots\main-wip-20261224`（81 个修改/新增源码文件 + `MANIFEST.sha256` + `git-diff-against-b4fb7c7.patch`；主工作区未改写） |
| 工具链 | OpenJDK `25.0.4.1`（编译目标 release 21）、Node `v24.24.0`、pnpm `10.33.0`、Docker Engine `29.7.2` |

> 说明：本轮执行严格遵守硬约束——未执行 `git push`、未创建 PR、未部署生产、未改动生产数据、未触碰本地开发库 `xyzw_helper`、未运行真机消耗型动作（B4）与 Stage 0 切换；所有报告、提交与日志不含 `.env`、真实凭据、密码或 `backups/`。

---

## 1. 提交列表（按时间顺序，基于 `origin/main` `d55dc7c`）

| 序号 | 任务 | Commit SHA | 摘要 |
|---|---|---|---|
| 1 | T02（后端） | `65364e0` | `feat(migration): merge Line C backend presets, batch runs, quiz bank and 12-24 fixes` |
| 2 | T02（前端/迁移/文档） | `4e4ff44` | `feat(migration): merge Line C frontend pages, 47 presets, migration schedules and docs` |
| 3 | T03（数据断层与升级） | `21fcd35` | `fix(data): reconcile Dashboard and Webhook queries with task_id IS NULL batch runs` |
| 4 | T04（产线 B 关键修复） | `851d7b6` | `test(renewal): verify group, schedule and batch-run bindings survive WeChat QR in-place renewal` |
| 5 | T05（契约与编排） | `5b79ac1` | `chore(contract): export unified OpenAPI v1 (43 paths, 77 schemas), regenerate api.gen.ts and sync compose api cron-zone` |
| 6 | T06（索引与 CI 门禁） | `db739d8` | `feat(ops,ci): add V13 retention indexes and wire OpenAPI, api.gen.ts and Compose CI gates` |
| 7 | T07（验证日志） | `f2243be` | `docs(migration): add T01-T07 execution and verification log (2026-12-25)` |
| 8 | T08-1（Webhook 管理 UI） | `60b68eb` | `feat(settings): add Webhook notification endpoint CRUD card with masked target display` |
| 9 | T08-2/3（真相源文档与隔离 UAT 脚本） | `0b938e7` | `docs(migration): sync Phase 8 status matrices and add isolated UAT/PR checklist` |
| 10 | T08-4（AntD 6 零警告清理） | `3e6a5e0` | `chore(frontend): remove Ant Design 6 deprecated props (Space/Statistic/Alert/Drawer) for zero E2E console warnings` |
| 11 | T08-5（隔离栈全链冒烟留痕） | 本次提交 | `docs(migration): record isolated UAT stack smoke and zero-warning E2E evidence` |

---

## 2. 分任务实施摘要

### T01｜冻结与快照
- 校验 `xyzw-v2-研发交接源码.zip`（主目录与 kettu worktree 两份 SHA-256 均为 `9FF1339551D3964747C6031784FD912CF8D638E8FF9648E5F6202B00345C422C`），经内存逐条目哈希比对证实主工作区 `C:\TSCode\My\xyzw\xyzw-helper-v2` 100% 覆盖交接包全部 401 个文件，并包含 16 个 2026-12-24 更新文件。
- 将主工作区相对 `b4fb7c7` 的全部 81 个修改/未跟踪文件只读归档至离线目录 `C:\TSCode\My\xyzw-snapshots\main-wip-20261224`（生成 `MANIFEST.sha256`、`status.txt` 与 `git-diff-against-b4fb7c7.patch`），排除日志与密钥；主工作区 `main`（`b4fb7c7`，81 项改动）与 `origin/main`（`d55dc7c`）均保持原样。
- 基于 `origin/main`（`d55dc7c`）创建独立合流 worktree 与分支 `migrate/integration-20261225`。

### T02｜首次合流（核心代码）
- 以 `origin/main` 为底座，保留 `RedisAccountLockService`、`RedisLeaderLock`、P8-1/P8-3（Prometheus、Webhook、Dashboard 聚合、Retention 清理、任务软删）、Cocos 两段式 `HttpOfficialConfigFetcher` 与 `targetTokenId` 原地续期；明确排除产线 A 的 `AccountLocks`、旧版 `TokenExpiryService`、旧版 404 CDN 抓取及无 `targetTokenId` 续期实现。
- 抽取并合入产线 C 净增量：
  - 后端：47 项游戏预设、581 题干 `questions.json` 题库、`StudyQuiz`、`LevelActions`、`LegionOverview`、`ResourceActions`、`ActivityActions`、`DreamShop`、`PeachTasks`、`BatchValidation`、`POST/GET /api/v1/task-runs/batch`、`batchOnly` Worker 模式、`startPaused` 计划创建、`GET /api/v1/scheduled-tasks/cron-zone`（择优保留）及 12-24 的 `_sys/fatal` 过期写回、跳过码 `200160/2100010/2300070/600020` 与结构化 metrics。
  - 修复冲突语义细节：将小号省略 `useTeamId` 且仅 1 套预设阵容时的免换阵回退收紧为 `targetTeamId == 1`，避免用户指定非 1 号阵时误用默认阵容开打。
  - 前端与迁移脚本：`BatchDailyPage`、`GameFeaturesPage`、`LegionWarPage`、`AccountResults`、`BatchLogPanel`、`BatchTemplates`、`gamePreferences`、47 预设与黑市确认弹窗、`DashboardPage` 融合 P8-3 概览与批量入口、`TokensPage` 保留扫码续期与本机备注/多选批量入口、`scripts/migration/lib/schedules.mjs` 与单测。
  - 修复前端合流缺陷：`BatchTemplates.tsx` 中 `queryFn: tasksApi.listTemplates` 误将 React Query 上下文传给 `includeDeleted` 参数，已改为 `queryFn: () => tasksApi.listTemplates()`。

### T03｜数据库与数据断层修复
- 保留 `V10__notification_endpoints.sql` 与 `V11__soft_delete_task_definitions.sql` 原封不动，将产线 C 的 `V10__batch_runs.sql` 重命名为 `V12__batch_runs.sql`。
- 修复 `DashboardMapper.java` 的 5 条 Run/UNKNOWN 查询：由 `INNER JOIN scheduled_tasks` 改为 `LEFT JOIN scheduled_tasks` + `LEFT JOIN task_templates`，按 `COALESCE(t.user_id, r.batch_user_id) = #{userId}` 过滤，并从 `batch_config` JSONB 解析批量展示名称（`批量日常（N项）`）与单/多动作类型。
- 修复 `NotificationEventService.loadContext`：当 `run.getTaskId() == null` 时按 `batch_user_id` 归属组装事件，从步骤检查点优先提取受影响账号（回退 `targetTokenIds[0]`）做 HMAC 脱敏 `accountRef`，从 `batch_config` 提取 `templateKind`，不再静默 `return null`。
- 补充 `NotificationEventServiceTest` 与 Testcontainers `BatchRunDataConsistencyIntegrationTest`，验证即时批量 Run 的 `SUCCEEDED`/`FAILED`/`UNKNOWN` 在 Dashboard 与最近记录可见、跨用户隔离、仅向归属用户入队脱敏 Webhook 以及 `V9 → V10 → V11 → V12 → V13` 顺序升级。

### T04｜保住产线 B 关键修复
- 核验 `HttpOfficialConfigFetcher.java` 采用两段式 Cocos CDN 抓取，仓库中零残留旧 `/data/{version}/config.json` 404 路径；`OfficialConfigCacheTest` 6/6 通过。
- 核验 `WechatQrConfirmRequest`、`TokenVaultService`、`WechatQrService`、`TokensPage`、`WechatQrModal` 的 `targetTokenId` 原地续期全链路完整；扩展 `WechatQrApiIntegrationTest` 额外校验续期后 `/api/v1/game-tokens/groups`、`/api/v1/scheduled-tasks` 均保持原 UUID 绑定，且续期后原 UUID 可直接提交 `/api/v1/task-runs/batch`。

### T05｜契约与编排
- 在 `compose.yaml` 为 `api` 服务补齐 `XYZW_WORKER_CRON_ZONE: ${XYZW_WORKER_CRON_ZONE:-Asia/Shanghai}`，与 `worker` 一致。
- 使用隔离临时 PostgreSQL 17 + Redis 8.2 容器启动 `local` profile 后端（未触碰主工作区 5432 开发库），按 `docs/09` §6.3 认证调用 `/v3/api-docs` 导出唯一 `docs/api/openapi-v1.json`（**43 paths、77 schemas**）。
- 执行 `pnpm generate:api` 更新 `frontend/src/types/api.gen.ts` 并二次生成校验 SHA-256 完全一致（零漂移）；将 `frontend/src/api/tasks.ts` 中的 `BatchRunPayload` / `ScheduledTaskPayload` 直接绑定至生成类型。

### T06｜索引与 CI 门禁
- 新增 `V13__retention_indexes.sql`：为 `scheduled_task_runs(finished_at, id)` 创建终态部分索引 `idx_runs_retention`，为 `audit_logs(created_at, id)` 创建 `idx_audit_retention`；更新 `AdminSeedMigrationTest` 与 `BatchRunDataConsistencyIntegrationTest` 验证索引与迁移数。
- 新增 `OpenApiSnapshotIntegrationTest`：在 `mvnw verify` 期间对比运行时 `/v3/api-docs` 与 `docs/api/openapi-v1.json`（忽略 `servers` 并规范化键序），阻断未提交契约漂移。
- 更新 `.github/workflows/backend-ci.yml`（监听 `docs/api/openapi-v1.json`）、`.github/workflows/frontend-ci.yml`（监听 `docs/api/openapi-v1.json` 并新增 `pnpm generate:api && git diff --exit-code -- src/types/api.gen.ts` 校验），新增 `.github/workflows/compose-ci.yml`（校验 `compose.dev.yaml`、`compose.yaml` 占位 env 及 `api`/`worker` 双端 `XYZW_WORKER_CRON_ZONE`）。

---

## 3. 全量实跑验证结果（含 T08 复跑）

| 套件 | 实际执行命令 | 真实结果 | 数量 |
|---|---|---|---|
| 后端全量（Testcontainers PG17 + Redis 8.2） | `cd backend && .\mvnw.cmd clean verify -B -ntp`（T08 未改后端源码） | **PASS**（`BUILD SUCCESS`，耗时 `02:37`） | **330 / 330**（`game-protocol` 7 + `app` 323；0 fail，0 error，0 skip） |
| OpenAPI → `api.gen.ts` 零漂移校验 | `cd frontend && pnpm generate:api && git diff --exit-code -- src/types/api.gen.ts` | **PASS** | 0 diff |
| 前端代码检查 | `cd frontend && pnpm lint` | **PASS** | 0 errors |
| 前端类型检查 | `cd frontend && pnpm typecheck` | **PASS** | 0 errors |
| 前端单元测试 | `cd frontend && pnpm test` | **PASS**（14 files） | **61 / 61** |
| 前端生产构建 | `cd frontend && pnpm build` | **PASS**（Vite 8.4.3，`500ms`） | 构建成功 |
| 前端 Playwright E2E（三轮稳定复跑） | `cd frontend && pnpm exec playwright test --repeat-each=3` | **PASS**（Chromium，耗时 `3.7m`） | **39 / 39**（13 用例 × 3 轮；含 Webhook CRUD 脱敏不回显、批量页 5 用例、微信扫码续期、模板表单与 SSE 日志、双页签刷新） |
| 旧计划迁移工具 | `cd scripts\migration && node --test` | **PASS**（`194.2ms`） | **7 / 7** |
| 隔离联调脚本语法校验 | `scripts/ops/start-isolated-uat.ps1` PowerShell AST 解析 | **PASS** | 0 errors |
| 隔离 UAT 栈端到端实跑（真实 JAR + 隔离 PG17/Redis8.2） | 启动隔离后端（15432/26379/18090）→ Webhook CRUD API → `migrate.mjs` 合成旧快照拒绝确认（exit 3, 0 写入）与确认导入（`--yes --verify-samples 2`, `PAUSED\|0 30 12 * * *`, `batch_daily\|3`, 下线竞猜整条跳过, `reveal 2/2`）→ `start-isolated-uat.ps1 -Action leak-scan` → `-Action stop` | **PASS** | Flyway V13 `true`；Webhook 零明文泄露；`leak-scan` 0/0/0/0 |
| 前端 AntD 6 控制台告警清零复跑 | `cd frontend && pnpm exec playwright test`（13 用例，清理 `Space.direction`/`Statistic.valueStyle`/`Alert.message`/`Drawer.width` 后） | **PASS** | 13/13，**AntD 弃用警告 = 0** |
| 开发编排校验 | `docker compose -f compose.dev.yaml config --quiet` | **PASS** | exit 0 |
| 生产编排校验（占位 env） | `docker compose -f compose.yaml --env-file <tmp-placeholder.env> config --quiet` | **PASS**（`XYZW_WORKER_CRON_ZONE` 在 `api` 与 `worker` 均出现，共 2 处） | exit 0 |

---

## 4. 仍未解决的问题、假设与回滚方法

### 已知未解决项（外部依赖 / 待审批范围）
1. **真机全动作验证与旧计划真实快照预演未执行（P0-4 / P1-3）**：本轮按硬约束未执行真机验证（B2–B4 战斗/消耗动作及盐场开放时段实测）与真实老用户快照迁移预演；操作手册见 `docs/migration/PR-AND-UAT-CHECKLIST-2026-12-25.md`，`G8-VERIFICATION.md` 尚未生成。
2. **分支推送、PR 合并与主工作区收口待审批**：需你明确批准后再执行 `git push` / `gh pr create`、归档根目录 zip 与备份重建 5432 主开发库卷。
3. **根目录 `旧版页面保留清单.md` 待人工勾选签收**：13 个复选框仍需产品/你本人正式签收退出与延后边界。
4. **Artifact 链接离线说明**：当前会话使用网关凭证，无法直接读取 `art_01MANFN0B559Q4J4ZT2T6GHWZ3` / `art_01MANG60K9V3NE0871B7P6WCA9`，本轮以仓库内 `docs/migration/BLOCKERS-AND-RISKS-2026-12-25.md`、`docs/07`、`docs/09`、`docs/12`、`docs/ops/LIVE-GAME-DEBUG-GUIDE.md`、`docs/migration/README.md` 与任务指令为唯一实施依据。

### 回滚方法
- **代码回滚**：合流改动全部隔离在独立分支 `migrate/integration-20261225`（worktree `C:\TSCode\My\xyzw-worktrees\migrate-integration-20261225\xyzw-helper-v2`），未改动 `origin/main`（`d55dc7c`）、本地 `main`（`b4fb7c7`）或主工作区 81 项未提交改动；需要放弃或重做时直接 `git worktree remove` 并 `git branch -D migrate/integration-20261225` 即可零风险还原。
- **主工作区 WIP 恢复**：如主工作区未来需恢复 2026-12-24 现场，可从离线快照 `C:\TSCode\My\xyzw-snapshots\main-wip-20261224` 按 `MANIFEST.sha256` 逐文件核验还原。
- **数据库回滚**：升级至 `V10–V13` 前须按 `docs/ops/DEPLOYMENT-AND-BACKUP.md` 执行 `pg_dump` 逻辑备份并停旧 Worker；回退时先停新 Worker 与 API，再按备份整库恢复，禁止手工修改 `flyway_schema_history`。

---

## 5. 进入 T08 及后续阶段的结论

**结论：可以进入 T08 及后续真机分批验证 / 脱敏快照迁移预演阶段（前提：保持 `XYZW_WORKER_REPLICAS=1`，仍禁止直接进入生产 Stage 1 放量）。**

- 代码三线分叉（P0-1）、双 V10 碰撞与 `task_id IS NULL` 数据断层（P0-2）、CDN 404 与扫码原地续期缺失（P0-3）、OpenAPI 三版本分化与 `compose.yaml` `api` 时区漏配（P1-1）、保留清理缺索引与 CI 契约/编排门禁缺失（P1-4）均已在 `migrate/integration-20261225` 闭环，且 330 后端 + 58 前端单测 + 36 轮 E2E + 7 迁移测试 + 双 Compose 校验全绿。
- 下一步（T08+）建议顺序：补齐 `SettingsPage` Webhook UI（P1-2）→ 在隔离库执行老用户脱敏快照预览演练（P1-3）→ 使用授权测试小号按 B1/B2/B3/B4 分批完成真机验收与零泄露 SQL 扫描（P0-4）→ 产出 `G8-VERIFICATION.md` 后再评审合并与灰度。
