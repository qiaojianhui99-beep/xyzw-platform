# 核心业务 API 与旧数据迁移计划（Phase 3 实施设计）

| 项目 | 内容 |
|---|---|
| 文档版本 | v1.1（2026-12-16 修订：T0 完成状态、Flyway 编号按任务顺序重排、跨用户绑定约束、管理端权限、409 响应约定、错误码语义定稿） |
| 编制日期 | 2026-12-16 |
| 依据文档 | `01-REFACTOR-ARCHITECTURE.md` §3.6（核心业务重构要点）、Phase 3 路线图与 G3 门禁、`04-BACKEND-ENGINEERING-CONVENTIONS.md` |
| 前置状态 | Phase 2（`03-AUTH-DESIGN.md` T0~T9）已全部完成；Flyway 进度 V1~V3；ADR 0004 就位 |
| 实施方式 | 按 T0~T10 任务顺序执行；每步「实现 → 测试 → 验收」后再进入下一步 |
| 验收门禁 | G3：归属隔离（IDOR 拦截 100%）与脱敏（零原始 Token 泄露）通过；OpenAPI 契约定型 |

> 目标：实现 Token 保险箱、审计日志、任务模板/计划/Run 状态机、版本化 user_storage，并提供旧浏览器数据迁移工具。PostgreSQL 是业务数据最终事实源；**所有普通查询必须带 user_id 归属过滤；列表与日志零原始 Token**。

---

## 0. 前置收尾项（T0，Phase 2 遗留）

进入业务开发前必须清掉以下欠账（约 1 天）。**截至 2026-12-16：第 1、2、4 项已完成；第 3 项端口隔离与处置记录已落地，原生服务停用仍需管理员终端执行一次（见 `docs/ops/2026-12-16-redis-windows-service.md`）。**

| 项 | 说明 | 验收 |
|---|---|---|
| 跨页签并发刷新自动化测试 | Playwright 双页签：并发触发 401 只产生一次轮换，两页签均恢复 | ✅ 已完成：`frontend/e2e/cross-tab-refresh.e2e.ts`（context 级路由 mock 后端，断言 refresh 仅 1 次、两页签均恢复、无 Token 落盘），`pnpm test:e2e`；CI 已加 Playwright Chromium 安装与 E2E 步骤；本地 `--repeat-each=5` 全过 |
| admin 种子密码与策略冲突 | `V3__seed_admin.sql` 种子 `123123123` 不满足字母+数字策略，每次测试需手动重置 | ✅ 已完成：种子改为 `admin / Admin123456`（BCrypt cost 10，满足 8~64 位含字母+数字）；`AdminSeedMigrationTest` 断言同步更新；本地开发库仅当旧种子哈希匹配时更新并重放 V3 校验记录 |
| 原生 Windows Redis 服务处置 | compose 已改 16379 端口规避；彻底停用需管理员执行 `Set-Service Redis -StartupType Manual` | 处置记录已写入 `docs/ops/2026-12-16-redis-windows-service.md`（无提权尝试失败输出 + 管理员收尾命令）；端口隔离已生效，服务仍为 Running/Automatic，待管理员执行后补录 |
| T4 过滤器单测欠账回查 | `JwtAuthenticationFilter` 的 Testcontainers 单测曾标注"后续补" | ✅ 已完成：新增 `JwtAuthenticationFilterTest`（7 用例：匿名放行、有效 Token 绑定主体并清理上下文、过期/无效/畸形 Token、用户缺失/禁用/av 不一致/null 版本 → `AUTH_SESSION_REVOKED`）；与 `AdminSeedMigrationTest` 合计 8 项定向测试通过 |

---

## 1. 数据库建模（Flyway V4~V7）

全表沿用既有规范：snake_case、UUID 主键（`gen_random_uuid()`）、`timestamptz`、显式外键与业务索引。

### V4__token_vault.sql（T1）

```sql
-- 游戏凭证保险箱
CREATE TABLE game_tokens (
    id                     UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id                UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    platform               VARCHAR(32)  NOT NULL,   -- 游戏平台标识
    account_name           VARCHAR(128) NOT NULL,
    credential             BYTEA        NOT NULL,   -- AES-256-GCM 密文（version||nonce||ciphertext||tag）
    credential_fingerprint VARCHAR(64)  NOT NULL,   -- SHA-256 十六进制摘要，用于重复导入判重
    masked_hint            VARCHAR(32)  NOT NULL,   -- 掩码摘要，如 abc****xyz
    status                 VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    last_used_at           TIMESTAMPTZ,
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_game_tokens_user_fingerprint UNIQUE (user_id, credential_fingerprint),
    CONSTRAINT uk_game_tokens_id_user UNIQUE (id, user_id),   -- 供子表跨用户复合外键引用
    CONSTRAINT ck_game_tokens_status CHECK (status IN ('ACTIVE', 'REVOKED', 'EXPIRED')),
    CONSTRAINT ck_game_tokens_fingerprint_hex CHECK (credential_fingerprint ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_game_tokens_credential_nonempty CHECK (octet_length(credential) > 0)
);
CREATE INDEX idx_game_tokens_user ON game_tokens(user_id);

CREATE TABLE token_groups (
    id      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name    VARCHAR(64) NOT NULL,
    CONSTRAINT uk_token_groups UNIQUE (user_id, name),
    CONSTRAINT uk_token_groups_id_user UNIQUE (id, user_id),
    CONSTRAINT ck_token_groups_name_nonblank CHECK (length(btrim(name)) > 0)
);

-- user_id 冗余列 + 复合外键：分组与 token 必须属于同一用户（数据库层兜底，应用层仍做归属校验）。
CREATE TABLE token_group_members (
    group_id UUID NOT NULL,
    token_id UUID NOT NULL,
    user_id  UUID NOT NULL,
    PRIMARY KEY (group_id, token_id),
    CONSTRAINT fk_tgm_group_owner FOREIGN KEY (group_id, user_id)
        REFERENCES token_groups(id, user_id) ON DELETE CASCADE,
    CONSTRAINT fk_tgm_token_owner FOREIGN KEY (token_id, user_id)
        REFERENCES game_tokens(id, user_id) ON DELETE CASCADE
);
CREATE INDEX idx_token_group_members_token ON token_group_members(token_id);

-- 游戏内角色（区别于平台权限角色 user_roles）
CREATE TABLE game_roles (
    id      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    token_id UUID NOT NULL REFERENCES game_tokens(id) ON DELETE CASCADE,
    role_key VARCHAR(64) NOT NULL,
    nickname VARCHAR(128),
    server   VARCHAR(64),
    CONSTRAINT uk_game_roles UNIQUE (token_id, role_key)
);
```

> 迁移编号按任务执行顺序排列：**T1 → V4（token_vault）、T3 → V5（audit_logs，reveal 强制审计需要提前落表）、T6 → V6（task_domain）、T8 → V7（user_storage）**。不得先提交 V7 再补 V5/V6：现有 `application-local.yml` / `application-prod.yml` 未开 `out-of-order`，跳过版本号会使已迁移库校验失败。现有 `AdminSeedMigrationTest` 断言首次迁移数随迁移递增（V4 落库后 4，V5 落库后 5）。

### V5__audit_logs.sql（T3 先行建表，T4 接入查询与管理端）

```sql
CREATE TABLE audit_logs (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id      UUID REFERENCES users(id) ON DELETE SET NULL,  -- 操作者；系统动作为 NULL，用户删除后审计留存
    action       VARCHAR(64)  NOT NULL,   -- TOKEN_REVEAL / TOKEN_IMPORT / KICK_USER / ...
    target_type  VARCHAR(64),
    target_id    VARCHAR(64),
    detail       JSONB,
    request_id   VARCHAR(64),             -- 关联 X-Request-Id
    ip           VARCHAR(45),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_audit_user_time ON audit_logs(user_id, created_at DESC);
CREATE INDEX idx_audit_action_time ON audit_logs(action, created_at DESC);
```

### V6__task_domain.sql（T6）

```sql
CREATE TABLE task_templates (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name        VARCHAR(128) NOT NULL,
    kind        VARCHAR(32)  NOT NULL,          -- 任务类型（对齐旧 batch 域）
    config      JSONB        NOT NULL DEFAULT '{}',
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_task_templates_id_user UNIQUE (id, user_id)   -- 供计划表跨用户复合外键引用
);

CREATE TABLE scheduled_tasks (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    template_id UUID NOT NULL,
    cron        VARCHAR(64) NOT NULL,
    status      VARCHAR(16) NOT NULL DEFAULT 'ENABLED',
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uk_scheduled_tasks_id_user UNIQUE (id, user_id),
    CONSTRAINT fk_scheduled_tasks_template_owner FOREIGN KEY (template_id, user_id)
        REFERENCES task_templates(id, user_id) ON DELETE RESTRICT,
    CONSTRAINT ck_scheduled_tasks_status CHECK (status IN ('ENABLED', 'PAUSED', 'ARCHIVED')),
    CONSTRAINT ck_scheduled_tasks_cron_nonblank CHECK (length(btrim(cron)) > 0)
);
CREATE INDEX idx_scheduled_tasks_user ON scheduled_tasks(user_id);

CREATE TABLE scheduled_task_targets (
    task_id  UUID NOT NULL REFERENCES scheduled_tasks(id) ON DELETE CASCADE,
    token_id UUID NOT NULL,
    user_id  UUID NOT NULL,
    PRIMARY KEY (task_id, token_id),
    CONSTRAINT fk_stt_task_owner FOREIGN KEY (task_id, user_id)
        REFERENCES scheduled_tasks(id, user_id) ON DELETE CASCADE,
    CONSTRAINT fk_stt_token_owner FOREIGN KEY (token_id, user_id)
        REFERENCES game_tokens(id, user_id) ON DELETE CASCADE
);
CREATE INDEX idx_scheduled_task_targets_token ON scheduled_task_targets(token_id);

CREATE TABLE scheduled_task_runs (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id       UUID NOT NULL REFERENCES scheduled_tasks(id) ON DELETE CASCADE,
    scheduled_for TIMESTAMPTZ NOT NULL,
    status        VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    worker_id     VARCHAR(64),
    lease_owner   VARCHAR(64),
    lease_until   TIMESTAMPTZ,
    started_at    TIMESTAMPTZ,
    finished_at   TIMESTAMPTZ,
    CONSTRAINT uk_runs_idempotent UNIQUE (task_id, scheduled_for),  -- 调度幂等锚点
    CONSTRAINT ck_scheduled_task_runs_status
        CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'TIMEOUT', 'CANCELED'))
);
CREATE INDEX idx_runs_claim ON scheduled_task_runs(status, scheduled_for);

CREATE TABLE task_run_steps (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    run_id     UUID NOT NULL REFERENCES scheduled_task_runs(id) ON DELETE CASCADE,
    step_no    INT  NOT NULL,
    name       VARCHAR(128) NOT NULL,
    status     VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    checkpoint JSONB,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uk_run_steps UNIQUE (run_id, step_no),
    CONSTRAINT ck_task_run_steps_status
        CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'UNKNOWN', 'CANCELED'))
);

CREATE TABLE task_logs (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    run_id     UUID NOT NULL REFERENCES scheduled_task_runs(id) ON DELETE CASCADE,
    seq        BIGINT NOT NULL,
    level      VARCHAR(8)  NOT NULL DEFAULT 'INFO',
    message    TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uk_task_logs UNIQUE (run_id, seq),
    CONSTRAINT ck_task_logs_level CHECK (level IN ('TRACE', 'DEBUG', 'INFO', 'WARN', 'ERROR'))
);
```

### V7__user_storage.sql（T8）

```sql
CREATE TABLE user_storage (
    user_id    UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    key        VARCHAR(128) NOT NULL,
    value      JSONB NOT NULL,
    version    BIGINT NOT NULL DEFAULT 1,   -- 服务端乐观锁
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, key)
);
```

> Phase 2 已建 users/user_roles/user_user_roles（V2），本阶段不改动其结构。

---

## 2. Token 保险箱（T2~T3，本阶段安全核心）

### 2.1 加密基座（T2）

| 件 | 设计 |
|---|---|
| `security/TokenCipher` | 全项目**唯一**加解密入口。AES-256-GCM（256 位密钥、12 字节随机 nonce、16 字节 tag）；密文格式 `version(1B, 当前 0x01) || nonce(12B) || ciphertext || tag(16B)` |
| AAD 绑定 | `AAD = userId || tokenId || fieldName`（实现中需定义无歧义编码，如 UTF-8 字符串加分隔符/长度前缀），密文与归属强绑定，换行/换列/换用户均解密失败 |
| 主密钥 | 环境变量注入（`XYZW_TOKEN_MASTER_KEY`，Base64 32B），启动时校验长度；轮换预案：version 字节标识密钥版本（当前仅 V1，多版本列 [P2]） |
| 主键与加密顺序 | `game_tokens.id` 是 AAD 的一部分且列上有默认值，但必须先由应用生成 UUID，再用该 id 加密并显式插入 id；`SELECT *` 只允许持久层内部使用，业务投影一律显式列名 |
| 禁止事项 | 密钥不得入日志/配置文件/前端；`credential` 列禁止出现在任何 SELECT 的业务投影中（除 reveal 单点） |

### 2.2 接口契约（T3）

统一前缀 `/api/v1/game-tokens`，全部带归属过滤：

| 方法与路径 | 说明 |
|---|---|
| `GET /` | 掩码列表：仅返回 `id/platform/accountName/maskedHint/status/lastUsedAt`，**永不返回** credential 相关字段 |
| `POST /import/preview` | 解析导入内容 → 返回预览（平台/账号/判重结果），**不入库** |
| `POST /import/confirm` | 确认导入 → TokenCipher 加密入库；重复指纹返回 `TOKEN_DUPLICATE` |
| `POST /{id}/reveal` | 明文揭示：**单独限流**（建议 10 次/小时/用户）+ 强制审计；响应不缓存 |
| `PUT /{id}` / `DELETE /{id}` | 更新与删除（删除为软删：status=REVOKED） |
| `GET/POST/DELETE /groups...` | 分组 CRUD 与成员调整 |

新增错误码（追加 `ErrorCode`，沿用枚举名即响应 `code`、HTTP 状态与 `GlobalExceptionHandler` 映射）：`TOKEN_NOT_FOUND(404)`、`TOKEN_DUPLICATE(409)`、`TOKEN_REVEAL_RATE_LIMITED(429)`、`FORBIDDEN_OWNER(403)`。

语义定稿（消除 IDOR 探测面，同时保留绑定场景的 403）：

- **按 id 访问资源**（token / 分组 / 角色 / 模板 / 计划 / run）：查询条件带 `id + user_id`；不存在或属于他人一律返回 `TOKEN_NOT_FOUND(404)`（其他模块用各自 `*_NOT_FOUND(404)`），响应不区分两种情况。
- **引用他人资源做绑定**（把 token 加入分组、设为计划目标、模板引用等）：资源存在但归属不符时返回 `FORBIDDEN_OWNER(403)`；此时用户已提交该 id，属于显式绑定动作而非枚举入口。数据库复合外键兜底同一语义。
- `GlobalExceptionHandler` 对 `BusinessException` 固定返回 `data: null`；需要携带 payload 的错误（如 user_storage 409 最新版）用专门分支实现，不复用 `BusinessException`。

### 2.3 [P2] 重认证

`reveal` 增加近 15 分钟内密码确认要求（复用登录限流与会话校验），首版先以限流 + 审计兜底。

---

## 3. 审计日志（T4）

| 项 | 设计 |
|---|---|
| 记录方式 | `support/AuditRecorder` 组件手动记录（不引入 AOP 魔法，遵循工程约定）；requestId 从 MDC 取 |
| 强制审计动作 | `TOKEN_IMPORT` / `TOKEN_REVEAL` / `TOKEN_DELETE` / `PASSWORD_CHANGE` / `KICK_USER` / `LOGIN_FAILURE_LOCKED` |
| 查询接口 | `GET /api/v1/admin/audit-logs`（ADMIN，分页 + user/action/时间过滤） |
| 权限收口 | `SecurityConfig` 目前仅 `DELETE /api/v1/admin/users/*/sessions` 配了 `hasRole("ADMIN")`，其余落入 `anyRequest().authenticated()`；T4 必须为 `GET /api/v1/admin/audit-logs` 显式加 ADMIN 规则并补普通用户 403 用例 |
| 红线 | detail 中禁止出现任何凭据明文与 Refresh/Access Token |

---

## 4. 任务域：模板 / 计划 / Run 状态机（T5~T7）

### 4.1 接口契约

| 模块 | 路径 |
|---|---|
| 任务模板 | `GET/POST /api/v1/task-templates`、`PUT/DELETE /{id}` |
| 计划任务 | `GET/POST /api/v1/scheduled-tasks`、`PUT/DELETE /{id}`、`POST /{id}/pause`、`POST /{id}/resume` |
| Run 查询 | `GET /api/v1/task-runs?taskId=&page=&size=`、`GET /{id}`（含 steps）、`POST /{id}/cancel`、`GET /{id}/logs?afterSeq=&limit=`；`POST /api/v1/scheduled-tasks/{id}/runs` 生成 Run |
| 实时日志 | `GET /api/v1/task-runs/{id}/events`（SSE）——**T7 已做表、归属校验与 501 骨架；SSE 实装放 Phase 5 与 Worker 同步** |

### 4.2 Run 状态机

```
PENDING ──claim──> RUNNING ──┬──> SUCCEEDED
   │                │        ├──> FAILED
   │                │        └──> TIMEOUT（lease 过期由回收器标记）
   ├──> CANCELED    └──> CANCELED（PENDING / RUNNING 均可取消）
   └──(调度对账跳过→CANCELED)
   步骤级：副作用结果未知 → 步骤标 UNKNOWN（不盲目重发，等待人工/下轮判定）
```

- 调度器按 `UNIQUE(task_id, scheduled_for)` 幂等生成 Run（Phase 3 只做生成与状态流转 API；**领取执行归 Phase 5 Java Worker**）。
- 本阶段 T7 的交付物：状态流转的原子 UPDATE（乐观条件更新 `WHERE status = 期望值`）、取消接口、Run/steps/logs 查询。非法流转返回 `RUN_STATE_TRANSITION_INVALID(409)`。

---

## 5. 版本化 user_storage 云同步（T8）

| 项 | 设计 |
|---|---|
| 接口 | `GET /api/v1/user-storage/{key}`、`PUT /{key}`（带 `If-Match: version`，冲突返回 409 + 服务端最新版）、`GET /`（键列表，仅元数据） |
| 冲突解决 | 服务端 version 乐观锁；客户端拉到 409 后自行合并重提（last-writer 决策在前端设置页完成） |
| 敏感键拦截 | 服务端维护敏感键黑名单（含 `token`/`password`/`secret`/`credential` 子串命中即 422）；游戏 Token 一律禁止入云同步 |

实现约定：

- `If-Match` 取**裸十进制整数** version（如 `If-Match: 3`），缺失→`BAD_REQUEST(400)`，格式非法→`VALIDATION_FAILED(422)`；不合法/过期→409。
- 409 响应 `data` 为服务端最新 `{key, value, version, updatedAt}`，响应码 `STORAGE_VERSION_CONFLICT(409)`；因现有 `GlobalExceptionHandler.onBusiness` 固定 `ApiResponse<Void>`，在 Controller 返回 `ResponseEntity<ApiResponse<UserStorageView>>`（或新增带 payload 的异常与处理器）实现，不改公开响应结构。

---

## 6. 旧浏览器数据迁移工具（T9）

| 项 | 设计 |
|---|---|
| 位置 | `scripts/migration/`（Node 脚本），映射文档落 `docs/migration/` |
| 输入 | 旧仓库浏览器导出数据（localStorage/IndexedDB 键值、批量托管配置、模板、cron、日志摘要） |
| 流程 | 导出快照 → 字段映射清洗 → 调用 `POST /import/preview` 预览 → 用户确认 → `confirm` 导入 → 生成**对账报告**（条数/判重/失败/跳过明细） |
| 红线 | 迁移脚本不得把明文凭据写入任何日志与临时文件；不打印、不落盘，凭据只保留在进程内存，进程退出释放；日志/报告输出做 Token 模式扫描 |
| 验收 | 对账报告与旧数据条数一致；导入后掩码列表可见、reveal 可解密还原（抽样新旧值对拍一致） |

---

## 7. 任务拆解与顺序（T0~T10）

| 任务 | 内容 | 验收标准 |
|---|---|---|
| T0 | Phase 2 收尾（见 §0） | 跨页签用例入 CI；种子密码合规；ops 记录落盘 |
| T1 | Flyway V4 建模 + 实体/Mapper | Testcontainers：迁移重入、外键级联、唯一约束、归属索引各 1 项 |
| T2 | TokenCipher + 主密钥配置 | 单测：AAD 绑定解密失败用例（换 user/换 id/换字段）、篡改 tag 失败、nonce 唯一性 |
| T3 | 保险箱 API + 分组 + reveal | IDOR 用例：用户 A 按 id 访问 B 的 token → 404 `TOKEN_NOT_FOUND`；跨用户绑定进分组 → 403 `FORBIDDEN_OWNER`；列表投影无 credential 列；reveal 限流生效 |
| T4 | 审计日志 + 管理端查询 + SecurityConfig ADMIN 规则 | 强制审计动作清单逐项验证；detail 无敏感字段（正则扫描测试）；普通用户访问 audit-logs → 403 |
| T5 | game_roles API | 归属过滤用例 |
| T6 | Flyway V6 + 模板/计划/目标 CRUD | cron 校验、目标必须是本人 token（跨用户绑定 403）；模板被计划引用时删除按 RESTRICT 拒绝 |
| T7 | Run 状态机 + steps/logs 骨架 | 非法流转 409；`UNIQUE(task_id, scheduled_for)` 幂等重复生成被拒；取消只对 PENDING/RUNNING 生效 |
| T8 | Flyway V7 + user_storage 同步 | 乐观锁冲突 409（data 含最新版）；敏感键拦截 422 |
| T9 | 迁移工具 + 对账报告（V7 已在 T8 落地） | §6 验收全过 |
| T10 | OpenAPI 定型 + `api.gen.ts` + G3 汇总 | `docs/api/openapi-v1.json` 生成；前端类型接入；G3 三项（IDOR 100% / 零泄露 / 契约定型）全部通过并记录 |

> Phase 4（React 页面）可在 T3 契约定型后并行启动 Token 管理页。

---

## 8. 安全红线（贯穿 T0~T10）

1. 所有业务查询带 `user_id` 归属过滤；按 id 访问他人/不存在资源统一 404 不泄露存在性，引用他人资源做绑定时 403 `FORBIDDEN_OWNER`，复合外键在数据库层兜底。
2. `credential` 明文只存在于：加密入参、reveal 响应、迁移对拍内存——三处之外即违规。
3. 日志（应用日志/审计 detail/任务日志）禁止出现凭据、Token、密钥。
4. reveal 是唯一明文出口，必须限流 + 审计 + 不缓存。
5. 数据库无 Token/凭据明文列（沿用 Phase 2 红线）。
6. CI 门禁：后端 `./mvnw verify` 全绿、前端四件套全绿，缺一不得合入。

---

## 9. 执行记录

| 任务 | 日期 | 完成内容 | 踩坑 | 验收结果 |
|---|---|---|---|---|
| T0 收尾 | 2026-12-16 | 跨页签刷新 Playwright 用例（`frontend/e2e/cross-tab-refresh.e2e.ts`）入 CI；admin 种子改 `Admin123456`；Redis 处置记录落 `docs/ops/`；新增 `JwtAuthenticationFilterTest`；本文档修订至 v1.1 | Playwright 1.66.0 浏览器下载无进展 → 切 1.65.2 匹配本地缓存 chromium-1255；e2e 用例命名 `*.e2e.ts` 避开 Vitest 默认收集；TS 对页面内动态 import 绝对路径报错 → 改为变量路径导入；本地 Redis 服务停用无提权失败，待管理员终端执行 | 后端定向测试 8 项通过；前端 lint/typecheck/单测 3 项通过；`pnpm test:e2e` 1 项通过并 `--repeat-each=5` 稳定；Redis 端口隔离生效，原生服务仍 Running/Automatic |
| T1 | 2026-12-16 | 落地 `V4__token_vault.sql`（game_tokens/token_groups/token_group_members/game_roles；复合外键防跨用户绑定、`uk_game_tokens_user_fingerprint`、状态/指纹/非空 CHECK、归属索引）；实体 4 个 + Mapper 4 个（GameToken/TokenGroup/GameRole/TokenGroupMember，按 id 查询均带 user_id 归属过滤）；`AdminSeedMigrationTest` 迁移计数断言 3→4 | `token_group_members` 采用 `user_id` 冗余列 + 两侧复合外键，依赖父表 `UNIQUE(id,user_id)`；游戏角色归属通过 join game_tokens 过滤 | `TokenVaultPersistenceTest` 7 项通过（迁移重入与归属索引、用户删除级联、用户内指纹唯一/跨用户可复用、跨用户绑定被拒、角色唯一与归属查询、分组名唯一、CHECK 约束）；后端全量 88 项通过 |
| T2 | 2026-12-16 | `TokenCipher`（AES-256-GCM，信封 `version(1B)||nonce(12B)||ciphertext||tag(16B)`，AAD=`userId:tokenId:fieldName`，随机 12B nonce）；`XyzwTokenCryptoProperties` 绑定 `xyzw.token.master-key`（`XYZW_TOKEN_MASTER_KEY`，Base64 32B，启动校验）；local/test 配置提供开发/测试专用密钥，生产默认空值启动失败 | AAD 字符串采用固定格式分隔编码（UUID 定长，无双义）；解密失败统一 `TokenDecryptionException`，不泄露底层原因 | `TokenCipherTest` 7 项通过（往返与信封长度/版本、AAD 换用户/换 id/换字段失败、tag/密文/版本篡改失败、nonce 唯一、畸形信封、密钥长度/Base64 校验、空参数）；后端全量 95 项通过 |
| T3 | 2026-12-16 | 落地 `GameTokenController` + `TokenVaultService`：掩码列表、导入预览/确认（SHA-256 指纹判重、应用生成 UUID 后 TokenCipher 加密）、reveal（`Cache-Control: no-store` + `Pragma: no-cache`）、更新/软删、分组 CRUD 与成员增删；`TokenRevealRateLimiter`（10 次/小时/用户，复用 rate_limit Lua）；`V5__audit_logs.sql` + `AuditRecorder`（TOKEN_IMPORT/TOKEN_REVEAL/TOKEN_DELETE，与业务同事务），新增 `TOKEN_NOT_FOUND/TOKEN_DUPLICATE/TOKEN_REVEAL_RATE_LIMITED/FORBIDDEN_OWNER/TOKEN_GROUP_NOT_FOUND/TOKEN_GROUP_NAME_TAKEN` 错误码；pom 加 `spring-boot-starter-webmvc-test` | Boot 4 模块化后 `AutoConfigureMockMvc` 位于 `spring-boot-webmvc-test`，starter-test 不包含，必须显式加 test 依赖；Spring 上下文需 `xyzw.token.master-key`，test/local 配置已补齐；分组接口路径 `literal /groups` 优先于 `/{id}` 匹配；跨用户绑定用 `findOwnerById` 区分不存在(404)与归属不符(403) | 新增 `GameTokenApiIntegrationTest` 7 项全过（真实 PG17 + Redis8.2 + 完整 Security 链 + Bearer JWT）：预览不写库/确认加密与去重、列表无 credential/fingerprint、跨用户 IDOR 统一 404 且本人可揭示、reveal 10 次后 429 + 审计 10 条 + no-store、软删与审计、凭据轮换与重复 409、分组 CRUD/幂等加入/404/403；后端全量 102 项通过 |
| T4 | 2026-12-16 | `AuditLogController` + `AuditLogService`（`GET /api/v1/admin/audit-logs`，分页 size≤100 + userId/action/from/to 过滤，detail 以 JsonNode 返回）；`SecurityConfig` 改为 `/api/v1/admin/**` 统一 `hasRole("ADMIN")`；`AuthService` 接入 `PASSWORD_CHANGE`、`LOGIN_FAILURE_LOCKED`（锁定触发时记录，userId=null、targetId=规范化用户名截断 64），`KICK_USER` 改为带操作者 `kickUser(actorUserId, targetUserId)` 并写 target_id；`AuthServiceTest` 构造参数补 `AuditRecorder` mock | 用测试自行构造的 43 位重复字符 sid 调改密会触发 `RefreshToken.renewSecret` 的 canonical Base64URL 校验（500）；测试应使用 `RefreshToken.generate().sid()`；`@Validated` 控制器参数非法（page=0/size=1000）经异常处理返回 422 | 新增 `AuditLogIntegrationTest` 4 项全过：登录锁定审计（无密码明文）、改密审计（detail 为空 + 全量审计无密码/JWT 正则命中）、踢人审计（actor/target 正确 + 普通用户 403）、管理端查询（普通用户 403、action/userId/时间过滤、分页、反向时间范围 400、size/page 非法 422）；后端全量 106 项通过 |
| T5 | 2026-12-16 | `GameRoleController`（`/api/v1/game-tokens/{tokenId}/roles`：GET/POST/PUT/DELETE）+ `GameRoleService`；每次操作先以 `GameTokenMapper.findOwnedMetaById` 校验 token 归属与 ACTIVE 状态，角色读写一律限定 `(roleId, tokenId)`；新增 `GAME_ROLE_NOT_FOUND(404)`、`GAME_ROLE_DUPLICATE(409)`；`GameRoleMapper` 增加 `findInToken/updateRole/deleteRole` | 角色归属过滤依赖 token 归属投影，避免加载 credential；跨用户 token 路径返回 `TOKEN_NOT_FOUND`，本用户 token + 他人 roleId 返回 `GAME_ROLE_NOT_FOUND`，不泄露存在性 | `GameTokenApiIntegrationTest` 扩至 8 项全过：角色创建/列表/更新/删除、同 token 重复 roleKey 409、跨用户 token 404、跨 token roleId 404、删除后二次删除 404；后端全量 107 项通过 |
| T6 | 2026-12-16 | 落地 `V6__task_domain.sql`（task_templates / scheduled_tasks / scheduled_task_targets / scheduled_task_runs / task_run_steps / task_logs；复合外键约束模板与目标 token 同属一个用户，模板删除 RESTRICT，状态/日志级别 CHECK，`uk_runs_idempotent` 与 `idx_runs_claim`）；`TaskTemplateController/Service`（模板 CRUD + 被引用删除 409 `TASK_TEMPLATE_IN_USE`）；`ScheduledTaskController/Service`（列表/创建/更新/删除/pause/resume，cron 用 `CronExpression.isValidExpression` 校验，目标去重后校验：不存在 404 `TOKEN_NOT_FOUND`、他人 403 `FORBIDDEN_OWNER`、非 ACTIVE 404，模板归属不符 404 `TASK_TEMPLATE_NOT_FOUND`，非法启停 409 `TASK_STATE_TRANSITION_INVALID`）；新增实体 3 个 + Mapper 3 个 + DTO 4 个；`AdminSeedMigrationTest` 计数 5→6 | JSONB config 用 `CAST(... AS jsonb)` 写入、`config::text` 读出再解析为 JsonNode；`task_templates`/`scheduled_tasks` 增加 `(id,user_id)` 唯一约束供子表复合外键引用；V6 同时预建 T7 所需 runs/steps/logs 表 | 新增 `TaskDomainIntegrationTest` 4 项全过：V6 迁移重入/六表存在/索引/CHECK、模板 CRUD 与被引用删除 409、非法 cron 422 与跨用户目标 403/模板 404/token 404、计划任务生命周期/IDOR 404/pause-resume 409/目标整体替换/删除级联；后端全量 111 项通过 |
| T7 | 2026-12-16 | `TaskRunController/Service`（`GET /api/v1/task-runs?taskId=&page=&size=`、`GET /{id}` 含 steps、`POST /{id}/cancel`、`GET /{id}/logs?afterSeq=&limit=`；`GET /{id}/events` SSE 骨架先校验归属再返回 501 `SSE_NOT_IMPLEMENTED`）；`POST /api/v1/scheduled-tasks/{id}/runs` 生成 Run（`uk_runs_idempotent` 重复 → 409 `TASK_RUN_DUPLICATE`）；乐观条件 UPDATE 原语 `start(PENDING→RUNNING)/finish(RUNNING→SUCCEEDED/FAILED)/timeout(RUNNING→TIMEOUT)`，非法流转 409 `RUN_STATE_TRANSITION_INVALID`；cancel 仅 PENDING/RUNNING 且带 task 归属子查询；Run 详情 JOIN scheduled_tasks 做 userId 过滤；新增实体 3 个 + Mapper 3 个 + DTO 6 个 + 错误码 4 个 | `scheduled_task_runs` 无 user_id，归属统一经 run → task JOIN；取消用单条原子 UPDATE（`status IN ('PENDING','RUNNING') AND EXISTS(owned task)`），0 行时再区分 404 与 409；GET logs/events 先 `ensureOwned`；SSE 实装留 Phase 5 | 新增 `TaskRunIntegrationTest` 3 项全过（PG17 + MockMvc + Bearer）：Run 生成与重复 409/列表分页/详情/跨用户 404、cancel 对 PENDING/RUNNING 生效且终态 409、重复 start/finish/timeout 非法流转 409、steps 含 checkpoint JSONB 与日志 afterSeq 增量查询、非法 limit/afterSeq 422、SSE 501 骨架与跨用户 404；后端全量 114 项通过 |
| T8 | 2026-12-16 | 落地 `V7__user_storage.sql`（`(user_id,key)` 主键、value JSONB、version CHECK≥1、key 非空 CHECK）；`UserStorageController/Service`：`GET /api/v1/user-storage`（仅元数据）、`GET /{key}`、`PUT /{key}`（`If-Match` 裸整数：0=创建、>0=基于该版本更新并自增；缺头 400、格式错 422；冲突/重复创建返回 409 `STORAGE_VERSION_CONFLICT` 且 `data` 为服务端最新版）；敏感键子串 `token/password/secret/credential`（大小写不敏感）命中 → 422 `STORAGE_SENSITIVE_KEY`；key 格式 `[A-Za-z0-9_.:-]{1,128}`；新增 `STORAGE_NOT_FOUND(404)`；`AdminSeedMigrationTest` 计数 6→7 | `If-Match: 0` 创建走 `INSERT ... ON CONFLICT DO NOTHING`；更新走 `UPDATE ... WHERE version=#{expectedVersion}` 原子条件；409 由于 `BusinessException` 管道只能返回 `data:null`，改为 Controller 直接返回 `ResponseEntity<ApiResponse<UserStorageView>>`；并发更新由行锁 + 条件更新保证一个成功一个冲突 | 新增 `UserStorageIntegrationTest` 3 项全过（PG17 + MockMvc + Bearer）：缺头 400/格式 422/创建 v1/重复创建 409 带最新版/乐观锁 v2/旧版本 409 带最新版/GET 与元数据列表不含值；敏感键与坏 key 422 且库为空；跨用户隔离与两线程并发同版本更新仅一个成功；后端全量 117 项通过 |
| T9 | 2026-12-16 | 新增 `scripts/migration/`（纯 Node 24 ESM，无依赖）：`lib/normalize.mjs`（canonical 快照 + localStorage/IndexedDB 兼容提取）、`lib/migrate.mjs`（preview 分批 → confirm 回调 → confirm → 模板/计划/存储迁移 → reveal 抽样对拍 → 对账 → 报告密钥扫描 → 落盘）、`bin/migrate.mjs`（`--snapshot/--base-url/--out/--yes/--verify-samples`，token 仅从 `XYZW_ACCESS_TOKEN` 读取）；`docs/migration/README.md` 映射规则/红线和退出码；新增 `.github/workflows/migration-tool-ci.yml`（`node --test`）；计划任务按 `selectedTasks` 拆分为多个新计划，模板按 `(name,kind)` 复用或自动创建 `legacy:<kind>`，`enabled:false` 创建后 pause；storage 敏感键本地预跳过；日志只计数不迁移 | 无旧仓库与真实导出样本：以规范化快照 + 假后端测试验证；Node 无法清零字符串内存，红线改为不落盘/不打印/进程退出释放；报告写入前用快照凭据与 access token 集合做文本扫描，命中即中止不写盘；confirm 被拒时只做过 preview，其它写接口均不调用 | 新增 `migration.test.mjs` 2 项通过（node --test）：迁移全流程计数对账（tokens old3=imported1+duplicate1+skipped1；templates created1；scheduledTasks migrated1/new1 且 enabled=false 被 pause；storage migrated2/skipped敏感1；logs skipped2）、仅一次 confirm 且只含非重复条目、reveal 抽样 1/1 一致、报告与落盘文件不含 token/access token/敏感值、拒绝确认时无 confirm 与其它写调用；真实后端联调 NOT RUN（服务端 mask/list/reveal 已由 T3 集成测试覆盖） |
| T10 | 2026-12-16 | 启动 local 后端并以认证态 `GET /v3/api-docs` 导出 `docs/api/openapi-v1.json`（OpenAPI 3.1.0，35 path / 59 schema）；新增 `frontend/scripts/generate-api-types.mjs` + `pnpm generate:api`（临时目录用 TS 5.9.3 + openapi-typescript 7.13.0 生成 `frontend/src/types/api.gen.ts`，避开项目 TS 7 的 peer 不兼容）；`frontend/src/api/auth.ts` 的 `RegisterPayload/RegisterResult/LoginPayload` 改接生成类型 `components['schemas'][...]`；新增 `docs/api/G3-VERIFICATION.md` 汇总 G3 三项证据与边界 | `/v3/api-docs` 受 Security 保护，匿名访问 401；导出需先 CSRF+登录取 Bearer，再带 Authorization 请求；本地 devDependency 版 openapi-typescript 在 TS 7 下 `ts.factory` 未定义，npx 也会优先本地 bin，须在非 frontend 目录用 npx 固定 TS5 组合；`pnpm remove -D openapi-typescript` 改用脚本封装 | G3 三项全部通过并记录：归属隔离（GameToken/TaskDomain/TaskRun/UserStorage/Audit 集成用例全过，后端全量 117 项 0 失败）、脱敏（列表无 credential/fingerprint、审计无明文/密码/JWT、reveal no-store + 限流、迁移报告密钥扫描 0 泄露）、契约（OpenAPI 3.1.0 生成、api.gen.ts 生成并接入、前端 lint 0/typecheck/3 单测/build/E2E 1 项全过）；遗留：原生 Redis 服务待管理员停用、T9 真实后端联调 NOT RUN、SSE 501 骨架留 Phase 5 |
| 复审整改 | 2026-12-17 | 按 `05a-PHASE3-REVIEW-FIX-PLAN.md` 分两步落地全部 R1～R10：第一步落地 R3（改密事务边界与 afterCommit 会话重建）、R5（JSONB 64KB 上限）、R6（分组/计划过滤已删 Token）、R7（create 回读时间戳）、R8（更新 0 行/回读空按 404）、R9（抽取 `ConstraintViolations`）；第二步落地 R1/R4（`V3__seed_admin.sql` 原样迁至 `db/seed-local/`，default/prod 仅加载 `db/migration`，local/test 加载双 location）、R2（新增 `V8__token_fingerprint_reimport.sql` 部分唯一索引 + `countByUserAndFingerprint` 过滤 `REVOKED`）、补齐 R1～R8 定向回归用例并完成 R10 文档同步 | 移动 V3 后需 `clean` 清除 `target/classes/db/migration/V3__seed_admin.sql` 避免 classpath 残留；本机旧 jar 进程停掉后重打包恢复正常 | `.\mvnw.cmd clean verify -B -ntp` 20 类 138/138 全绿且 JAR 打包成功；本地开发库实测 V3 校验通过且 V8 部分唯一索引生效；前端与迁移脚本门禁全绿（详见 05a §8） |
