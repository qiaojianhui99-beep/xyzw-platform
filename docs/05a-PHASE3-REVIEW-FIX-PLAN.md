# Phase 3 复审整改计划（待评审）

| 项目 | 内容 |
|---|---|
| 编制日期 | 2026-12-16 |
| 审查对象 | `C:\TSCode\My\xyzw\xyzw-helper-v2` 工作区相对 `main@d56ff8c` 的未提交改动（Phase 3：T0 收尾 + T1~T10） |
| 依据 | 两轮代码复审结论 + 本地开发库（Docker `xyzw-v2-postgres`）实测 + `backend/app/target/surefire-reports`（18 个测试类，117 用例，0 失败，16:36 生成） |
| 状态 | **全部落地（2026-12-17）**：R1～R10 已全部落地，R1～R8 定向回归用例补齐（见 §8） |
| 约定 | 标注 `[决策]` 的项需要你拍板；其余为默认执行方案 |

---

## 1. 复审结论摘要

上一轮审查（P0~P3 排期）方向正确，但复核发现 2 条判断不成立或遗漏，另有 4 个提交前必须处理的问题。最终进入整改清单的是 §2 的 10 项。

### 1.1 对上一轮 7 条的复核

| 上一轮条目 | 复核结论 | 证据 |
|---|---|---|
| 1. `game_roles.token_id` 外键缺索引（V4） | **不成立，不修改**。`uk_game_roles UNIQUE (token_id, role_key)` 已建以 `token_id` 为前导列的 btree；实测 `EXPLAIN` 走 `Index Scan using uk_game_roles`，且该索引可同时满足 `ORDER BY role_key`；按 `token_id` 级联删除同样命中。再建 `idx_game_roles_token` 属重复索引 | `V4__token_vault.sql:52`；开发库 `\d game_roles` 仅有 `game_roles_pkey`、`uk_game_roles` |
| 2. `user_storage` 值无大小上限 | **成立且漏了同类一处**：`TaskTemplateRequest.config` 也是无大小约束的 `JsonNode`，直写 JSONB | `UserStoragePutRequest.java:6`；`TaskTemplateRequest.java:11`；`UserStorageService.java:95`；`TaskTemplateService.java:77` |
| 3. `isConstraint` 三处复制粘贴 | **实际四处** | `GameRoleService.java:98`、`TaskRunService.java:170`、`TaskTemplateService.java:99`、`TokenVaultService.java:273` |
| 4. reveal 限流与 PG 事务不原子 | 接受为已知取舍，保留；建议写入 `docs/api/G3-VERIFICATION.md` §4 边界 | 本轮并入 §3.6 文档项 |
| 5. N+1 写入 | 接受，量级 ≤100 无感知，本轮不改 | — |
| 6. `ScheduledTaskService.create` 返回 null 时间戳 | **成立且同类第二处**：`TaskTemplateService.create` 同样返回 `null, null` | `ScheduledTaskService.java:72-73`；`TaskTemplateService.java:47-48` |
| 7. E2E 为纯 mock 后端 | 接受，后续留真后端 smoke，本轮不改 | `frontend/e2e/cross-tab-refresh.e2e.ts` |

### 1.2 117 个测试的复核

surefire 18 个报告合计 117 项、0 失败；报告时间 16:36 晚于所有源文件与迁移文件的最新修改时间，不是旧产物。本轮整改后的验收基线为：现有 117 项 + 新增/修改用例后 `./mvnw verify` 全绿。

---

## 2. 整改清单总览

| 编号 | 级别 | 问题 | 主要改动 | 需决策 |
|---|---|---|---|---|
| R1 | 提交前 | 生产环境会无条件创建已知密码的 admin 账号 | V3 种子迁出 Flyway 默认路径，改由环境开关控制 | `[决策]` 开关形态与默认值（见 §3.1） |
| R2 | 提交前 | 软删 Token 永久占用指纹，删后无法重新导入 | 改部分唯一索引 + 判重查询过滤 `REVOKED` | `[决策]` 是否保留软删记录（见 §3.2） |
| R3 | 提交前 | `changePassword` 无事务，审计不在业务事务内 | 补 `@Transactional` 并把 Redis 操作移到提交后 | 无 |
| R4 | 提交前 | 改写过已执行的 V3 迁移导致存量库校验失败 | V3 原样移出默认路径到 `db/seed-local/`，prod 不加载 | 无（方案随 R1 落地） |
| R5 | 应处理 | `user_storage` 与 `task_templates.config` 值无字节上限 | 序列化后统一 64KB 校验 | `[决策]` 上限值（默认 64KB） |
| R6 | 应处理 | 软删 Token 仍出现在分组与计划目标中 | 成员/目标查询过滤非 `ACTIVE` | 无 |
| R7 | 应处理 | `create` 返回 null 时间戳（两处） | 补回读，与 `update` 对齐 | 无 |
| R8 | 应处理 | 更新类 Mapper 返回值被忽略，并发下 NPE/500 | 检查 `==0` 按各模块 NOT_FOUND 处理 | 无 |
| R9 | 顺手 | `isConstraint` 四处重复 | 抽到 `support/ConstraintViolations` | 无 |
| R10 | 顺手 | 文档补充（G3 边界、README、计划文档） | 见 §3.10 | 无 |

> 已确认无需改动：`TokenCipher`、密钥配置、Run 状态机乐观更新、分页参数收口、迁移工具 `secretScan`、`SecurityConfig` `/api/v1/admin/**` 规则、级联删除（实测删除同时拥有模板与计划任务的用户成功）。

---

## 3. 逐项修改方案

### R1【提交前】admin 种子与环境隔离

**问题**

- `V3__seed_admin.sql` 是无条件执行的 Flyway 迁移，`application-prod.yml` 中 `spring.flyway.enabled: true`，任何环境部署都会插入 `admin / Admin123456`（密码明文写在 `README.md:21` 和 `docs/05-PHASE3-BUSINESS-PLAN.md:23`）。
- `docs/03-AUTH-DESIGN.md:73` 写的“生产由运维脚本/环境变量种子管理员”与迁移实际行为矛盾。`bootstrap-admin-first-user` 开关只在注册流程生效，拦不住 V3 的 INSERT。

**方案**

1. `[决策]` 种子开关形态。推荐采用 **Flyway 多 location**：把种子脚本移出默认迁移路径，只在 local/test 加载，prod 不加载——这样既解决生产自动建号，又不需要改 SQL 内容。

   **推荐落法（与 R4 合并，最终形态）：**

   - 把工作区当前的 `db/migration/V3__seed_admin.sql`（`Admin123456` 版本，校验和 `-946188585`）**原样移动**到 `backend/app/src/main/resources/db/seed-local/V3__seed_admin.sql`。
   - 默认配置 / `application-prod.yml`：`spring.flyway.locations: classpath:db/migration`（此时默认路径为 V1、V2、V4~V8，**没有任何种子账号**）。
   - `application-local.yml`：`spring.flyway.locations: classpath:db/migration,classpath:db/seed-local`。
   - `application-test.yml`：同样追加 `classpath:db/seed-local`（或仅在需要种子的测试上显式配置，推荐统一加到 test 配置，与现状“测试环境有 admin”保持一致）。
   - 关键事实：Flyway 按**版本号**记历史，不按路径。本机开发库 16:39 重建时应用的正是 `Admin123456` 版本（校验和 `-946188585`），文件移动后内容不变，local profile 加载两个 location，校验和一致，**无需 repair**。
   - 备选 A：保留 V3 在默认路径，用环境变量开关 + 条件 SQL 插入（需修改 V3 内容 → 所有已应用库校验和变化，且 prod 历史表仍记录 V3，不推荐）。
   - 备选 B：保留 V3 在默认路径，新增 V8 在 prod 删除默认 admin——属于“先建后删”，语义别扭，不推荐。

2. 同步更新：
   - `README.md` §默认管理员账号：注明默认管理员仅 local/test 种子生成，生产不自动创建管理员。
   - `docs/03-AUTH-DESIGN.md`：与 `:73` 处的“生产由运维脚本/环境变量种子管理员”呼应，补一段 prod 首个 ADMIN 的初始化方式（运维执行 SQL 插入 BCrypt 哈希或临时环境变量，步骤放 `docs/ops/`）。
   - `AdminSeedMigrationTest`：`Flyway.configure().locations("classpath:db/migration", "classpath:db/seed-local")` 继续验证种子与重复导入；新增用例：仅 `classpath:db/migration` 在全新 PG 上迁移后 `users` 表无 `admin`（对应 prod 形态）。

**验收**

- `AdminSeedMigrationTest`：双 location 迁移计数 7（V1、V2、V3、V4、V5、V6、V7）且 admin 密码匹配 `Admin123456`；仅默认 location 迁移后无 admin 行；重复导入幂等保持。
- `./mvnw verify` 全绿。

---

### R2【提交前】软删 Token 的指纹唯一约束与判重

**问题**

- `delete` 仅置 `status='REVOKED'`（`TokenVaultService.java:186`），但 `uk_game_tokens_user_fingerprint UNIQUE (user_id, credential_fingerprint)`（`V4__token_vault.sql:16`）与 `countByUserAndFingerprint`（`GameTokenMapper.java:45-46`，无状态过滤）都覆盖已删除记录。
- 结果：用户删除后用相同凭据重新导入，预览显示重复、确认返回 409 `TOKEN_DUPLICATE`，列表看不到该记录且无恢复接口；已删密文永久留存。

**方案**（`[决策]` 语义确认，推荐 A）

- **A. 允许删后重新导入**（推荐，符合“软删=可重新添加”）：
  1. 新增迁移 **V8**（不改 V4，见 R4）：`DROP INDEX/约束` 改为部分唯一索引。
     ```sql
     -- V8__token_fingerprint_reimport.sql
     ALTER TABLE game_tokens DROP CONSTRAINT uk_game_tokens_user_fingerprint;
     CREATE UNIQUE INDEX uk_game_tokens_user_fingerprint
         ON game_tokens (user_id, credential_fingerprint)
         WHERE status <> 'REVOKED';
     ```
     开发库实测：同样报 `23505` 且 `CONSTRAINT NAME` 为 `uk_game_tokens_user_fingerprint`，`TokenVaultService` 的 `isConstraint` 名称匹配无需改（已用临时表验证 PG 报错带该名称）。
  2. `GameTokenMapper.countByUserAndFingerprint` 增加 `AND status <> 'REVOKED'`（预览、确认、轮换三处共用同一方法，无需分别改）。
  3. 迁移编号冲突检查：排名靠后时用 V8 即可，当前规划里 V8 未被占用（`V1~V7` 已落库）。
  4. `TokenVaultPersistenceTest` 现有 `duplicateFingerprintPerUserIsRejectedAndOtherUserMayReuse` 保持通过（两条均 ACTIVE）；新增用例：同一用户 `status=REVOKED` 的旧记录不阻止新 ACTIVE 记录插入。
  5. `GameTokenApiIntegrationTest` 新增用例：导入 → 删除（REVOKED）→ 再次导入相同凭据成功（新 id），旧记录仍为 REVOKED，审计有两条 `TOKEN_DELETE`/`TOKEN_IMPORT`，无明文。
- **B. 若坚持“已删除凭据保留判重”**：不改库，只在文档与错误码文案说明“已删除的凭据不可再次导入”，并补一个恢复接口或彻底清除路径（工作量更大，不推荐）。

**验收**

- `./mvnw verify`；开发库重跑 Flyway 后 `\d game_tokens` 可见部分唯一索引。

---

### R3【提交前】`changePassword` 事务边界与审计

**问题**

- `AuthService.java:199` 的 `changePassword` 没有 `@Transactional`（全类仅 `register` 第 86 行与 `kickUser` 第 228 行有）。`updatePasswordBumpVersion` 立即自动提交，随后撤销全部 Redis 会话并下发新 Cookie，最后才 `auditRecorder.record(PASSWORD_CHANGE)`（第 222 行）。审计写入失败时密码已改、旧会话已撤销、新 Cookie 已设，客户端却收到 500；“审计与业务同事务”被破坏。

**方案**

1. 在 `changePassword` 上加 `@Transactional`，审计 `auditRecorder.record(...)` 留在方法内（与 `kickUser` 一致）。
2. Redis 操作移到事务提交之后：参照 `AdminController.kick` + `kickUserCleanup` 的现有模式，两种等价实现二选一：
   - **推荐**：用 `TransactionSynchronizationManager.registerSynchronization(afterCommit)` 在 `changePassword` 内注册“撤销全端 → 为当前 sid 重建会话 → 写 Cookie 头”；Redis 操作仍可放在 `try` 中，失败重试逻辑复用 `revokeAllWithRetry`。这样 Controller 无需改签名。
   - 备选：拆 `changePassword`（DB+审计）与 `changePasswordCleanup`（Redis），由 `UserController.changePassword` 依次调用，与 `AdminController.kick` 完全对称。
3. `AuthServiceTest` 两个现有用例需随实现调整：
   - `changePasswordRebuildsSessionWithVerifiedAccessTokenSid`：`auditRecorder.record` 被验证为发生在 `updatePasswordBumpVersion` 成功之后（`InOrder`）；`sessionStore.revokeAll/create` 次序在 `updatePasswordBumpVersion` 之后。
   - `changePasswordRetriesSessionCleanupThreeTimesBeforeSucceeding`：保持 3 次重试语义。
   - 新增用例：`auditRecorder.record` 抛异常时，`sessionStore.create`/`setRefreshCookie`/`jwtTokenProvider.issue` 均未被执行（单测层面）；集成层可用 `AuditLogIntegrationTest` 现有 `passwordChangeIsAuditedAndDetailHasNoSecrets` 回归。
4. 若选 afterCommit 方案，需要确认 `AuditRecorder.record` 与业务同一事务（已满足：调用在事务方法内、Mapper 参与同一 DataSource 事务）。

**验收**

- `./mvnw verify`；`AuditLogIntegrationTest.passwordChangeIsAuditedAndDetailHasNoSecrets` 仍通过。

---

### R4【提交前】已执行的 V3 迁移不允许改写

**问题**

- 工作区 `V3__seed_admin.sql` 的 BCrypt 哈希被改成新密码（`git diff`：旧 `$2a$10$TBhz...` → 新 `$2a$10$Tk9u...`）。按 Flyway 算法（逐行拼接后单次 CRC32）计算：旧文件校验和 `140536311`，新文件 `-946188585`。
- 开发库历史表 v3 为 `-946188585`，是因为本机开发库在 16:39 重建并应用了新版；任何在改动前（`V3` 文件 mtime 16:07 之前）跑过旧 V3 的库（其他同事本地库、早期部署环境）启动时会报 `FlywayValidateException` checksum mismatch。
- 此外旧 V3 已应用时 `ON CONFLICT DO NOTHING` 不会更新已存在 admin 的密码，`README.md` 的“已有数据库升级时也会执行 V3”需要说清楚。

**方案**（与 R1 合并，推荐形态）

1. **不恢复旧内容，也不留在默认路径**：把工作区当前的 `V3__seed_admin.sql`（`Admin123456`）原样移动到 `backend/app/src/main/resources/db/seed-local/V3__seed_admin.sql`；`db/migration/` 下不再有 V3（版本号保留空位，Flyway 允许跳号）。
2. 各环境实际行为：
   - **全新库 · prod 形态**（仅 `classpath:db/migration`）：执行 V1、V2、V4~V8 → 无 admin 账号（解决 R1）。
   - **全新库 · local/test**（`classpath:db/migration,classpath:db/seed-local`）：V3 从 seed-local 解析并执行 → admin / `Admin123456`。版本号仍是 3，迁移总数仍是 7。
   - **本机开发库**（16:39 重建，已按新版 V3 应用，校验和 `-946188585`）：local 两个 location 解析到同内容 V3 → 校验和一致，**无需任何操作**。
   - **曾经跑过旧版 V3 的库**（`main@d56ff8c` 内容，校验和 `140536311`）：
     - prod 形态：历史表有 version=3 但本地不再解析到它，Flyway 校验会报 “Detected applied migration not resolved locally: 3”，需在 prod 配置 `spring.flyway.ignore-migration-patterns: "*:missing"`（声明 V3 是环境专属迁移），或上线前执行一次 `flyway repair` 标记为 deleted；该库原有 admin 记录保留、密码仍是旧值。
     - local 形态：V3 被解析但内容/校验和不同 → 报 checksum mismatch，执行一次 `flyway repair` 或删除本地库卷重建；这是改写已执行迁移的固有代价，需在发布说明写明。
   - 旧库的 admin 密码仍是旧种子值（不满足改密策略但可登录），由用户首次登录后通过改密接口处理；README/docs 注明。
3. 迁移编号与测试调整：默认路径下无 V3，`TokenVaultPersistenceTest` 中 `version IN ('1','2','3','4')` 的计数断言需改为按新路径（如断言 V4 存在、计数 3），`AdminSeedMigrationTest` 显式配置两个 location 后仍断言 7 个迁移。
4. `[决策]` 如果希望旧库 admin 也升级为 `Admin123456`，可在 `db/seed-local` 增加 `V3.1__upgrade_seed_admin_local.sql`（仅当哈希等于旧种子哈希时更新）。默认**不做**（避免覆盖用户已改密码）。

**验收**

- 模拟旧库：用 `main@d56ff8c` 的 V3 建库（应用 V1~V3 旧版）→ prod 形态启动按上述方式处理后可启动；记录实际行为到 §8。
- 新库 local：admin 密码匹配 `Admin123456`；新库 prod 形态（仅 `db/migration`）：`users` 表无 admin 行。
- `./mvnw verify` 全绿；`AdminSeedMigrationTest` 迁移计数断言与新路径一致。

---

### R5【应处理】JSONB 值大小上限（两处）

**问题**

- `UserStoragePutRequest` 只 `@NotNull`，`UserStorageService.serializeValue` 无字节上限，单用户可反复写入 MB 级 value 导致存储无界增长。
- `TaskTemplateRequest.config` 同样无上限，`TaskTemplateService.serializeConfig` 直写 JSONB。

**方案**

1. 在 `support/` 新增 `JsonPayloads`（或直接用 Constraint）：
   - 常量 `MAX_JSON_BYTES = 64 * 1024`（`[决策]` 默认 64KB）。
   - 方法 `requireWithinLimit(String json, int maxBytes)`：超限抛 `BusinessException(ErrorCode.VALIDATION_FAILED, "值大小超过上限")`，不把被拒绝内容放入消息。
2. `UserStorageService.serializeValue`：序列化后先 `getBytes(UTF_8).length` 校验再返回。
3. `TaskTemplateService.serializeConfig`：同样校验（若 `[决策]` 认为模板 config 可以更大，可单独给 16KB/64KB 常量，默认与存储共用 64KB）。
4. 注意：请求体本身在到达 DTO 前由 Spring/容器读取；若担心逃逸的大请求体，另在 `application.yml` 配 `server.tomcat.max-http-form-post-size` 或 Nginx `client_max_body_size`（可选，不强制）。
5. 测试：
   - `UserStorageIntegrationTest` 新增：>64KB 的 value 返回 422 `VALIDATION_FAILED`，409 冲突分支不受影响。
   - `TaskDomainIntegrationTest` 新增（或已有模板用例扩展）：>64KB config 返回 422。

**验收**

- `./mvnw verify`；边界值 64KB 整通过、64KB+1 字节失败。

---

### R6【应处理】软删 Token 在分组与计划目标中的残留

**问题**

- `listGroups` 从 `token_group_members` 聚合（`TokenVaultService.java:195-203`），`ScheduledTaskService.list` 从 `scheduled_task_targets` 读取（`ScheduledTaskService.java:52-59`），都未过滤 token 状态。删除 token 后分组视图与计划任务仍返回该 tokenId；编辑计划任务时 `validateTargets` 只接受 `ACTIVE`，旧目标会导致“带着旧目标的计划无法原样保存”。

**方案**

1. 查询侧过滤（推荐，改动小、与软删语义一致）：
   - `TokenGroupMemberMapper.findByUser`：JOIN `game_tokens gt ON gt.id = m.token_id` 且 `gt.status <> 'REVOKED'`（或 `= 'ACTIVE'` 按业务口径；与列表 `findSummariesByUser` 的 `<> 'REVOKED'` 保持一致）。
   - `ScheduledTaskTargetMapper.findByUser`：JOIN `game_tokens` 同样过滤 `gt.status <> 'REVOKED'`。
   - 同步检查 `findTokenIds` / `findTokenIdsByTask`（pause/resume 返回 view 时用）——建议一并加过滤，避免 pause 后返回已删 token。
2. 不改表结构、不删成员记录（历史保留，列表不展示）。
3. 测试：
   - `GameTokenApiIntegrationTest` 分组用例扩展：删除 token 后 `GET /groups` 的 `tokenIds` 不含该 id。
   - `TaskDomainIntegrationTest` 计划用例扩展：删除目标 token 后 `GET /scheduled-tasks` 不再返回该 id；删除后再次 `PUT` 该任务（用剩余目标）成功。

**验收**

- `./mvnw verify`。

---

### R7【应处理】`create` 返回 null 时间戳（两处）

**问题**

- `ScheduledTaskService.create` 返回 `..., null, null`（第 73 行），而 `update` 回读（第 87 行）。
- `TaskTemplateService.create` 同样返回 `null, null`（第 48 行）。

**方案**

- `ScheduledTaskService.create`：插入任务与目标后 `ScheduledTaskEntity created = taskMapper.findOwnedById(id, userId);` 返回 `toView(created, targets)`（注意排序与 view 字段一致）。
- `TaskTemplateService.create`：`templateMapper.insertTemplate` 后 `findOwnedById(id, userId)` 再 `toView`。
- 保留插入前构建的 `config` 解析结果或改用回读的 `entity.getConfig()` 均可；用统一 `toView` 避免两处逻辑漂移。
- 测试：`TaskDomainIntegrationTest` 对创建响应断言 `createdAt`/`updatedAt` 非空；模板创建响应同样断言。

**验收**

- `./mvnw verify`。

---

### R8【应处理】更新类 Mapper 返回值检查与并发空指针

**问题**

- `ScheduledTaskService.update` 第 82 行忽略 `updateTask` 返回值，随后 `findOwnedById` 若因并发删除返回 null，第 87 行 `updated.getStatus()` NPE → 500 而非 404。
- `TaskTemplateService.update` 第 56-57 行同样：`updateTemplate` 返回值忽略，`toView(updated)` 可能 NPE。
- `TokenVaultService.update` 忽略 `updateWithCredential`/`updateProfile` 返回值；`GameRoleService.update` 忽略 `updateRole` 返回值。
- 说明：这些方法都先做了 `findOwnedById` 存在性检查，问题仅在并发删除/状态变更窗口，但修复成本低。

**方案**

- `ScheduledTaskService.update`：`ThrowUtils.throwIf(taskMapper.updateTask(...) == 0, ErrorCode.SCHEDULED_TASK_NOT_FOUND)`；回读为空同样按 `SCHEDULED_TASK_NOT_FOUND`。
- `TaskTemplateService.update`：`updateTemplate(...) == 0` → `TASK_TEMPLATE_NOT_FOUND`；回读为空同上。
- `TokenVaultService.update`：`updateWithCredential`/`updateProfile` 返回 0 → `TOKEN_NOT_FOUND`（与 `findActiveOwnedById` 未命中一致）。
- `GameRoleService.update`：`updateRole` 返回 0 → `GAME_ROLE_NOT_FOUND`（已在前面检查存在性，兜底并发删除）。
- 不加新的错误码，不改接口契约。
- 测试：并发窗口难以在集成测试稳定复现，至少补 `GameRoleService`/模板更新在角色/模板被并发删除时的 404 单测（可用 Mockito mock Mapper 返回 0）。

**验收**

- `./mvnw verify`；现有 404 语义用例不回归。

---

### R9【顺手】抽取 `isConstraint` 工具

**问题**

- 四处复制的异常链遍历：`GameRoleService.java:98`、`TaskRunService.java:170`、`TaskTemplateService.java:99`、`TokenVaultService.java:273`（另 `UserRepository` 有类似遍历，但逻辑不同——检查 SQLState `23505` 且约束名一致，可保留或统一）。

**方案**

- 新增 `support/ConstraintViolations.java`：
  ```java
  public final class ConstraintViolations {
      private ConstraintViolations() {}
      public static boolean isConstraint(Throwable exception, String constraintName) { ...原实现... }
  }
  ```
- 四个 Service 删除私有静态方法，改为 `import static com.xyzw.helper.support.ConstraintViolations.isConstraint;`。
- 保持行为完全一致（`PSQLException` + `getServerErrorMessage() != null` + `constraintName.equals(...)`）。
- `UserRepository` 是否统一：`[决策]` 默认保持不动（其还检查 `23505` SQLState，统一需扩展工具签名，收益小）。

**验收**

- `./mvnw verify`；相关 409 用例（`TOKEN_DUPLICATE`、`GAME_ROLE_DUPLICATE`、`TASK_TEMPLATE_IN_USE`、`TASK_RUN_DUPLICATE`）不回归。

---

### R10【顺手】文档补充

1. `docs/api/G3-VERIFICATION.md` §4 边界新增一条：reveal 限流（Redis）不参与 PG 事务回滚，当前顺序“归属→限流→解密→审计”正确，剩余风险仅自身回滚场景；保留并在文档记录。
2. `docs/05-PHASE3-BUSINESS-PLAN.md` §9 执行记录补一行整改记录（日期、变更、测试结果），或在 §3 对应 T 行追加 `整改：...`。
3. `README.md` 与 `docs/03-AUTH-DESIGN.md` 同步 R1/R4 的种子说明。
4. `docs/00-README.md` 若新增 `docs/` 下文档则更新索引；本整改计划可放 `docs/05a-PHASE3-REVIEW-FIX-PLAN.md`（建议）或并入 `docs/ops/`（按你偏好）。
5. `docs/04-BACKEND-ENGINEERING-CONVENTIONS.md` 可选补一条“JSON 入参大小上限”约定。

---

## 4. 修改文件清单（按实施顺序）

| 顺序 | 文件 | 动作 | 对应 |
|---|---|---|---|
| 1 | `backend/.../db/migration/V3__seed_admin.sql` → `backend/.../db/seed-local/V3__seed_admin.sql` | 原样移动，内容不变（`Admin123456` 版） | R1/R4 |
| 2 | `application-local.yml`、`application-prod.yml`、`application.yml`、`application-test.yml` | Flyway `locations` 按环境配置（local/test 加 `seed-local`，prod 仅 `db/migration`） | R1/R4 |
| 3 | `backend/.../db/migration/V8__token_fingerprint_reimport.sql`（新） | 部分唯一索引 | R2 |
| 4 | `GameTokenMapper.java` | `countByUserAndFingerprint` 加状态过滤 | R2 |
| 5 | `AuthService.java`（+ 可能 `UserController.java`） | `@Transactional` + Redis afterCommit | R3 |
| 6 | `support/JsonPayloads.java`（新）、`UserStorageService.java`、`TaskTemplateService.java` | 字节上限 | R5 |
| 7 | `TokenGroupMemberMapper.java`、`ScheduledTaskTargetMapper.java` | JOIN 过滤非 ACTIVE | R6 |
| 8 | `ScheduledTaskService.java`、`TaskTemplateService.java` | create 回读；update 检查返回值 | R7/R8 |
| 9 | `TokenVaultService.java`、`GameRoleService.java` | update 返回值检查；常量/引用调整 | R8 |
| 10 | `support/ConstraintViolations.java`（新）+ 四个 Service | 抽取 `isConstraint` | R9 |
| 11 | 测试：`AdminSeedMigrationTest`、`TokenVaultPersistenceTest`、`GameTokenApiIntegrationTest`、`TaskDomainIntegrationTest`、`UserStorageIntegrationTest`、`AuthServiceTest`（+ 新增用例） | 按 §3 各验收 | R1~R9 |
| 12 | `docs/*`、`README.md` | 文档补充 | R10 |

> 若选择 R2-B（保留已删判重）或 R3 备选（拆方法），上表对应行随之调整。

---

## 5. 测试计划与验收门禁

### 5.1 新增/修改用例清单

| 测试类 | 新增/修改 | 预期 |
|---|---|---|
| `AdminSeedMigrationTest` | 双 location 迁移仍 7 个迁移且密码匹配 `Admin123456`；仅默认 location 迁移后无 admin；重复导入幂等保持 | 3 项左右 |
| `TokenVaultPersistenceTest` | REVOKED 旧记录不阻止同指纹 ACTIVE 新记录；部分唯一索引存在断言（`pg_indexes` where 子句） | +1~2 |
| `GameTokenApiIntegrationTest` | 删除后重新导入成功（新 id）；REVOKED 不占指纹；分组列表过滤已删 token | +2~3 |
| `TaskDomainIntegrationTest` | 计划列表过滤已删 target token；删除后 PUT 剩余目标成功；create 返回非空时间戳；模板 create 非空；超大 config 422 | +3~4 |
| `UserStorageIntegrationTest` | 64KB 边界通过、64KB+1 → 422；已删/超大不影响版本冲突分支 | +2 |
| `AuthServiceTest` | 改密审计在 DB 更新后且 Redis 清理在提交后（InOrder）；审计异常时不发 Cookie；重试语义回归 | 修改 2 + 新增 1 |
| `AuditLogIntegrationTest` | 回归 `passwordChangeIsAuditedAndDetailHasNoSecrets`（不改） | 0 |
| 其它既有 | 无回归 | 0 |

### 5.2 验证命令

```powershell
cd C:\TSCode\My\xyzw\xyzw-helper-v2\backend
.\mvnw.cmd verify -B -ntp      # 需要 Docker（本地已有 postgres:17-alpine / redis:8.2-alpine）
cd ..\frontend
pnpm lint && pnpm typecheck && pnpm test && pnpm build
```

- 验收基线：后端 `verify` 全绿（现有 117 + 新增用例，具体数量落地后回填）；前端四件套全绿。
- 迁移验收：全新库（local 双 location）迁移后 `flyway_schema_history` 含版本 1~8（V3 来自 `db/seed-local`）；仅默认 location（prod 模拟）迁移后 `users` 表无 admin 行。
- 详细回归范围：`TokenVaultPersistenceTest` 中 `version IN ('1','2','3','4')` 的断言、`AdminSeedMigrationTest` 迁移计数与 `users` 计数断言随 R1/R4 调整；其余现有用例不回归。

---

## 6. 风险与回滚

| 项 | 风险 | 缓解 |
|---|---|---|
| R1/R4 迁移路径 | 文件仅移动不改内容：本机开发库（已应用新版 V3，校验和 `-946188585`）local 双 location 校验和一致，无需操作；曾在改动前跑过旧版 V3（校验和 `140536311`）的库在 prod 形态会报 “applied migration not resolved locally: 3”，local 形态报 checksum mismatch | 文档写明处理：prod 配 `ignore-migration-patterns: "*:missing"` 或上线前 repair；旧本地库 repair / 重建卷。落地前确认是否存在此类库（D6） |
| R2 部分唯一索引 | 迁移需 drop 约束再建同名索引；若存在旧数据冲突（理论上 ACTIVE 内唯一已保证） | 迁移前在开发库 dry-run；先在同一事务验证 |
| R3 事务边界 | afterCommit 内 Redis 失败无法回滚 DB；方案已按“DB 是事实源 + av 校验兜底”设计 | 保留重试 3 次与日志告警；Redis 失败不阻断新会话可用性需评估（备选拆方法可明确错误处理） |
| R5 大小限制 | 现有前端/迁移工具写入的 value 或 template config 可能超过 64KB | 检查 `scripts/migration` 与前端本地存储快照；若历史数据更大，放宽阈值并记录 |
| R6 查询过滤 | `findByUser` 被 `listGroups` 与 `list` 复用，改 JOIN 后返回字段不变 | 保持实体映射字段一致，仅加 WHERE；回归分组/计划现有用例 |

---

## 7. 待决策清单（评审时回复编号即可）

- **D1（R1）**：种子开关采用 “Flyway 多 location（local 加 `db/seed-local`，prod 默认不加载）” 还是 “环境变量开关”？默认推荐前者。
- **D2（R2）**：软删 Token 是否允许相同凭据重新导入？默认推荐 **允许**（方案 A，V8 部分唯一索引 + 判重过滤 REVOKED）；若选 B 则只改文档与判重说明。
- **D3（R3）**：Redis 后置采用 `afterCommit` 注册（Controller 不改）还是拆 `changePasswordCleanup` 由 Controller 调用（与 kick 对称）？默认推荐前者。
- **D4（R5）**：JSONB 上限值默认 64KB 是否合适？模板 `config` 是否与存储共用同一上限？
- **D5（R9）**：`UserRepository` 中的约束识别是否一起统一到 `ConstraintViolations`？默认不合并。
- **D6（R4）**：确认除本机开发库外，是否有环境跑过改动前的旧版 V3（`123123123`，校验和 `140536311`）。若有，按 §3 R4 第 2 条执行 repair 并记账；若没有，本机开发库无需任何操作。

---

## 8. 执行记录（评审确认后回填）

| 日期 | 编号 | 状态 | 变更摘要 | 验证结果 |
|---|---|---|---|---|
| 2026-12-17 | R9 + R5 | 已落地 | 新增 `support/ConstraintViolations`，四处 Service 的 `isConstraint` 改为静态导入；新增 `support/JsonPayloads`（64KB UTF-8 字节上限），接入 `UserStorageService` 与 `TaskTemplateService`；错误消息不回显载荷 | `./mvnw -B -ntp verify`：123/123 通过 |
| 2026-12-17 | R6 | 已落地 | `TokenGroupMemberMapper`、`ScheduledTaskTargetMapper` 的 `findByUser` / `findTokenIds` / `findTokenIdsByTask` 改为 JOIN `game_tokens` 并过滤 `status <> 'REVOKED'`；删除 Token 后分组与计划视图不再返回幽灵引用，计划可原样保存 | `./mvnw -B -ntp verify`：123/123 通过 |
| 2026-12-17 | R3 | 已落地 | `AuthService.changePassword` 补 `@Transactional`，审计写入留在事务内；Redis 全端撤销/当前会话重建/下发 Cookie 移至 `afterCommit`（无事务同步的单元测试环境同步执行以保持单测语义）；DB 回滚时不触碰 Redis、不发 Cookie | `./mvnw -B -ntp verify`：123/123 通过（含 `AuthServiceTest`、`AuditLogIntegrationTest`、`AuthApiIntegrationTest`） |
| 2026-12-17 | R7 + R8 | 已落地 | `ScheduledTaskService.create` / `TaskTemplateService.create` 插入后回读真实实体返回非空时间戳；四个 Service 的 `update*` 返回 0 或回读为空按各模块 `*_NOT_FOUND` 处理，避免并发删除窗口 NPE/500 | `./mvnw -B -ntp verify`：123/123 通过 |
| 2026-12-17 | R1/R4 | 已落地 | `V3__seed_admin.sql` 原样迁至 `db/seed-local/`（校验和保持 `-946188585`）；`application.yml` 与 `application-prod.yml` 显式配置 `spring.flyway.locations: classpath:db/migration`（生产不创建默认管理员）；`application-local.yml` 与 `application-test.yml` 配置 `classpath:db/migration,classpath:db/seed-local` | `AdminSeedMigrationTest` 3/3 通过；本地开发库以 `local` profile 启动校验 8 个迁移全绿（V3 校验和 `-946188585` 无需 repair） |
| 2026-12-17 | R2 | 已落地 | 新增 `V8__token_fingerprint_reimport.sql` 将 `uk_game_tokens_user_fingerprint` 改为 `WHERE status <> 'REVOKED'` 部分唯一索引；`GameTokenMapper.countByUserAndFingerprint` 增加 `AND status <> 'REVOKED'`（预览/确认/轮换统一生效） | `TokenVaultPersistenceTest`（8/8）与 `GameTokenApiIntegrationTest`（10/10）全绿；本地开发库已实测应用 V8，`\d game_tokens` 确认部分唯一索引生效 |
| 2026-12-17 | R1～R8 回归 | 已落地 | 补齐 R1/R4（`AdminSeedMigrationTest`）、R2（`TokenVaultPersistenceTest` / `GameTokenApiIntegrationTest`）、R3（`AuthServiceTest` 事务同步提交/回滚/审计异常 3 项 + InOrder）、R5（`UserStorageIntegrationTest` 64KB/64KB+1/多字节 UTF-8、`TaskDomainIntegrationTest` 64KB 模板配置）、R6（`GameTokenApiIntegrationTest` 分组过滤、`TaskDomainIntegrationTest` 计划列表/pause 过滤与保存）、R7（模板/计划创建非空时间戳）、R8（新增 `ConcurrentUpdateNotFoundTest` 覆盖 4 个 Service 并发 0 行/回读空 404） | `.\mvnw.cmd clean verify -B -ntp` 20 类 138/138 全绿且 JAR 重打包成功；前端四件套与迁移脚本单测全绿 |
| 2026-12-17 | R10 | 已落地 | 同步 `docs/api/G3-VERIFICATION.md` §4 边界、`docs/05-PHASE3-BUSINESS-PLAN.md` §9 整改记录、`README.md` 进度与 R1/R4 生产种子隔离说明、`docs/03-AUTH-DESIGN.md` §1 生产管理员初始化说明、`docs/00-README.md` 文档索引 | 文档与代码现状完全一致 |
