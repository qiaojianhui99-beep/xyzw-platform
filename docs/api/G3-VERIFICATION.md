# G3 验收记录：归属隔离、脱敏与 OpenAPI 契约定型

日期：2026-12-16

结论：**G3 三项通过**（基于后端自动化集成测试、生成产物与前端验证；边界见 §4）。

## 1. 归属隔离（IDOR 拦截 100%）

统一语义：按 id 访问资源时查询条件带 `id + user_id`（或经 run/task JOIN user_id），不存在或属他人统一
返回 404；引用他人资源做绑定时返回 403 `FORBIDDEN_OWNER`；数据库层对成员/目标表有复合外键兜底。

已验证的跨用户用例（均为真实 PostgreSQL 17 / Redis 8.2 + 完整 Security 过滤链 + Bearer JWT）：

| 测试类 | 用例 | 覆盖 |
|---|---|---|
| `GameTokenApiIntegrationTest` | `idorAccessToOtherUsersTokenIsUnified404AndListIsIsolated` | 他人 token 的 reveal/update/delete 均 404；列表隔离 |
| 同上 | `groupsCrudAndCrossUserBindingIsForbidden` | 他人 group 404；本人组绑定他人 token 403 |
| 同上 | `gameRolesCrudIsOwnedAndDuplicateRejected` | 他人 token 的 roles 404；跨 token roleId 404 |
| `AuditLogIntegrationTest` | `kickUserIsAuditedWithActorAndRequiresAdminRole`、`adminAuditQuerySupportsFiltersPaginationAndRejectsInvalidInput` | 普通用户访问踢人/审计查询 403 |
| `TaskDomainIntegrationTest` | `invalidCronAndTargetOwnershipRejected`、`scheduledTaskLifecycleIdorAndTargetReplace` | 跨用户目标 token 403、模板 404；他人计划任务 CRUD/pause/resume 404 |
| `TaskRunIntegrationTest` | `runCreationIsIdempotentAndOwned`、`runDetailStepsLogsIncrementalQueryAndSseSkeleton` | 他人 run 的详情/cancel/logs/events 404；他人 task 的 run 列表/生成 404 |
| `UserStorageIntegrationTest` | `usersAreIsolatedAndConcurrentUpdatesHaveOneWinner` | 同 key 跨用户隔离（404/空列表） |

验证命令与结果：`backend> .\mvnw.cmd verify -B -ntp -o` → **117 tests, 0 failures, 0 errors**（JAR 打包成功）。

## 2. 脱敏（零原始 Token 泄露）

- `game_tokens.credential` 仅存 TokenCipher 信封（AES-256-GCM，AAD=userId:tokenId:fieldName），
  写入前应用生成 UUID；明文只存在于导入入参、reveal 响应与内存。
- 列表使用显式列投影（不含 credential / fingerprint）；reveal 为唯一明文出口，带
  `Cache-Control: no-store`、`Pragma: no-cache`，10 次/小时/用户限流 + 同事务强制审计。
- 审计 detail 只含非敏感字段（platform、count、retryAfterSeconds、targetUserId），改密审计 detail 为空。
- 测试证据：
  - `GameTokenApiIntegrationTest.previewDoesNotPersistAndConfirmEncryptsMasksAndDeduplicates`：库中为密文、AAD 解密还原、confirm 响应与审计 detail 不含明文
  - `GameTokenApiIntegrationTest.listReturnsOnlyMaskedProjectionWithoutSensitiveFields`：响应 JSON 无 credential/fingerprint/明文，持久层投影 credential 为 null
  - `GameTokenApiIntegrationTest.revealIsNoStoreAndRateLimitedAfterTenPerHour`：no-store/no-cache、10 次后 429、审计 10 条无明文
  - `AuditLogIntegrationTest.passwordChangeIsAuditedAndDetailHasNoSecrets`：全量审计文本无密码、无 JWT 正则命中
  - `scripts/migration/test/migrate.test.mjs`：报告与落盘文件不含 token/access token/敏感 storage 值，`secretScan.leaks=0`，拒绝确认时无写请求

## 3. OpenAPI 契约定型与前端类型

- 契约文件：`docs/api/openapi-v1.json`，**OpenAPI 3.1.0**、title `xyzw-helper API`、
  **35 个 path、59 个 schema**。
- 导出方式：以 local profile 启动后端（本地 Docker PostgreSQL/Redis），登录取得 Bearer 后请求
  `GET /v3/api-docs`（`/v3/api-docs` 受 Spring Security 保护，需认证），保存响应。
- 类型生成：`frontend> pnpm generate:api`（`frontend/scripts/generate-api-types.mjs` 在临时目录用
  `npx -p typescript@5.9.3 -p openapi-typescript@7.13.0` 生成 `frontend/src/types/api.gen.ts`；
  项目自身 TS 7 与 openapi-typescript 7 的 peer 依赖不兼容，故隔离 TS 5 环境）。
- 前端接入：`frontend/src/api/auth.ts` 的 `RegisterPayload` / `RegisterResult` / `LoginPayload`
  已改为引用生成类型 `components['schemas'][...]`。
- 验证（Observed）：
  - `pnpm lint` → 0 warnings / 0 errors
  - `pnpm typecheck` → 通过
  - `pnpm test` → 3 passed
  - `pnpm build` → 成功（仅既有 chunk 过大 / 动态 import 提示）
  - `pnpm test:e2e` → 1 passed（跨页签并发刷新）

## 4. 边界与遗留

- 原生 Windows Redis 服务仍为 Running/Automatic（端口已隔离到 16379），管理员终端停用步骤未执行，
  记录见 `docs/ops/2026-12-16-redis-windows-service.md`。
- T9 迁移工具真实后端端到端联调 NOT RUN（假后端测试通过；服务端 mask/list/reveal 由 T3 集成测试覆盖）。
- SSE `GET /api/v1/task-runs/{id}/events` 当前为归属校验后返回 501 的骨架，实装留 Phase 5。
- IDOR 100% 指已实现端点在本测试矩阵下全部拦截；不等于外部渗透测试。
- OpenAPI 契约为手工触发生成/提交，CI 未做契约漂移检查；生产环境 `/v3/api-docs` 通过 Nginx 屏蔽。
- reveal 限流计数存于 Redis，不参与 PostgreSQL 事务回滚；当前顺序“归属 → 限流 → 解密 → 审计”在自身回滚场景下会保留已消耗的限流配额，属于已知取舍。

## 复现

```powershell
# 后端全量
cd backend; .\mvnw.cmd verify -B -ntp -o
# 前端
cd frontend; pnpm lint; pnpm typecheck; pnpm test; pnpm build; pnpm test:e2e
# 契约类型再生成
cd frontend; pnpm generate:api
```
