# 用户认证与双 Token 鉴权接口设计（Phase 2 实施设计）

| 项目 | 内容 |
|---|---|
| 文档版本 | v1.1 |
| 编制日期 | 2026-12-15 |
| 依据文档 | `01-REFACTOR-ARCHITECTURE.md` §3.3（统一 API）、§3.4（Cookie/CSRF）、§3.5（双 Token）、§3.6（核心表）、§2.2/2.3（后端栈与避坑） |
| 执行手册 | `02-SCAFFOLD-EXECUTION-PLAN.md`（Phase 0 已通过；本文档覆盖 Phase 1 未完成骨架件 T0 与 Phase 2 主体） |
| 实施方式 | 按 T0~T9 任务顺序执行；每步「实现 → 测试 → 验收」后再进入下一步 |
| 修订记录 | v1.1：refresh 轮换校验会话 av、av 校验回源 DB、前端 bootstrap 静默恢复、跨页签刷新锁提前进 MVP、登录防枚举、错误码/CSRF/Cookie 契约补全（详见 §8） |

> 目标：实现注册、登录、无感刷新、安全退出、改密全端失效、管理员踢人。PostgreSQL `users` 是用户与 `auth_version` 的事实源；Redis 托管 Refresh 会话与限流；**前端 localStorage/IndexedDB 中不落任何平台 Token**。

---

## 0. 前置补齐项（T0，Phase 1 未完成的骨架件）

Phase 0 只验证了四件套共存启动；`02-SCAFFOLD-EXECUTION-PLAN.md` 的 S5~S10 尚未执行，以下骨架件在 T1 之前必须就位（约 0.5 天）：

| 件 | 说明 |
|---|---|
| `common/ApiResponse<T>` | `{code, message, data, requestId}`；静态 `ok(data)` / `fail(code, message)` |
| `common/ErrorCode` | `OK` + §4 全部 `AUTH_*` 与业务错误码 |
| `common/RequestIdFilter` | 最高优先级（在 Security 过滤链之前）：入口生成/透传 `X-Request-Id`（无入站头则生成 `req_` + UUID），写入 MDC 与响应头；`finally` 中清理 MDC |
| `exception/GlobalExceptionHandler` | `BusinessException`→对应 ErrorCode 与 HTTP 状态；`MethodArgumentNotValidException`→显式 `422 VALIDATION_FAILED`；兜底→`500 INTERNAL_ERROR` |
| `controller/MetaController` | `GET /api/v1/meta/health` → `ApiResponse.ok("UP")`（冒烟联调用） |
| `controller/AuthController` 壳 + `config/SecurityConfig` | 放行 `POST /api/v1/auth/register|login|refresh|logout`、`GET /api/v1/auth/csrf`、`/api/v1/meta/health`、`/actuator/health`；其余 authenticated；关闭默认 logout 表单；`/api/v1/auth/**` 的 POST 启用 CSRF（Cookie 双提交）；CSRF 失败在 `AccessDeniedHandler` 输出统一 JSON `AUTH_CSRF_INVALID` |
| `config/JacksonConfig`、`Knife4jConfig` | Jackson 3 统一配置（时间 ISO-8601 UTC）；Knife4j 全局 Bearer 调试 |
| 前端壳 | router（`/login` 占位）、providers、authStore、request.ts 骨架、`package.json` scripts（`test: vitest run`） |

---

## 1. 数据库建模（Flyway V2）

`V2__users_and_roles.sql`：

```sql
-- 用户表
CREATE TABLE users (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    username      VARCHAR(64)  NOT NULL,          -- 入库前统一转小写
    password_hash VARCHAR(100) NOT NULL,          -- BCrypt cost 10
    display_name  VARCHAR(64),
    auth_version  BIGINT       NOT NULL DEFAULT 0, -- 改密/踢人/禁用/角色变更递增
    status        VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',  -- ACTIVE / DISABLED
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),   -- 应用层更新
    CONSTRAINT uk_users_username UNIQUE (username)
);

-- 角色表与用户-角色关联（MVP：ROLE_USER / ROLE_ADMIN）
CREATE TABLE user_roles (
    id   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name VARCHAR(32) NOT NULL UNIQUE
);

CREATE TABLE user_user_roles (
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role_id UUID NOT NULL REFERENCES user_roles(id) ON DELETE CASCADE,
    PRIMARY KEY (user_id, role_id)
);

CREATE INDEX idx_users_status ON users(status);
CREATE INDEX idx_user_user_roles_role_id ON user_user_roles(role_id);

INSERT INTO user_roles (name) VALUES ('ROLE_USER'), ('ROLE_ADMIN');
```

要点：
- 全表 UUID 主键 + `timestamptz` + snake_case，对齐架构 §3.6 核心表规范。
- `username` 在注册校验后统一 `toLowerCase(Locale.ROOT)` 再入库，登录同规则规范化；唯一索引天然保证大小写唯一。规则写入 §3.1。
- `auth_version` 是「全端下线」唯一事实源：**JwtAuthenticationFilter 每次请求直接查 `users` 主键**（`auth_version`、`status`），不经过 Redis 缓存，改密/踢人提交后即生效。这是对架构 §3.5.1「av 缓存」的收紧（去掉 `auth:user:av`），对应 ADR 在 T9 记录。
- 首用户授 ROLE_ADMIN 仅在 `xyzw.auth.bootstrap-admin-first-user=true`（local profile 默认 true，prod 默认 false）时启用，在注册事务内先取 `SELECT pg_advisory_xact_lock(hashtext('xyzw:first-user'))` 串行化，再判断 `NOT EXISTS(users)`；默认管理员种子 `V3__seed_admin.sql` 位于 `db/seed-local/`，仅 `local` / `test` profile 加载，`prod` 默认仅加载 `classpath:db/migration`（不自动建号）。生产首个管理员由运维在完成 V1/V2 迁移后手工执行带独立强密码 BCrypt(cost=10) 哈希的 SQL 插入 `users` 与 `user_user_roles`（如升级自曾应用过旧 V3 的历史库，上线前执行一次 `flyway repair` 或临时配置 `spring.flyway.ignore-migration-patterns: "*:missing"`）。
- 注册的并发用户名冲突（`DuplicateKeyException`）映射为 `USERNAME_TAKEN` 409。

## 2. Redis 数据模型（MVP 集合，全部落地）

字段类时间值统一为 **epoch 毫秒十进制字符串**。

| Key | 类型 | TTL | 内容 |
|---|---|---|---|
| `auth:rt:{sid}` | Hash | `min(7 天, absoluteExpiresAt 剩余)` | `userId`、`tokenHash`(SHA-256(secret))、`av`（会话建立时的 auth_version）、`status`=VALID、`createdAt`、`absoluteExpiresAt`、`generation` |
| `auth:user:sessions:{userId}` | Set | 无 TTL | 活跃 sid 集合；登录/登出/撤销/轮换在同一 Lua 内与 `auth:rt` 同步维护；撤销遍历时 `EXISTS auth:rt:{sid}` 为假则直接 SREM 并跳过 |
| `rate:login:user:{username}` | String | 15 分钟（自首次失败起） | 登录失败计数（按规范化用户名）；登录成功清零 |
| `rate:login:ip:{ip}` | String | 15 分钟 | 按来源 IP 的登录失败计数；登录成功清零 |
| `rate:register:ip:{ip}` | String | 1 小时 | 注册请求计数 |

Refresh Token 形态：`<sid>.<secret>`；`sid` 与 `secret` 各自 256 位随机，base64url 无填充编码（字符集不含 `.`）。Cookie 中存原值，Redis 只存 `SHA-256(secret)`；单设备绝对过期 30 天（`absoluteExpiresAt`，固定不随轮换延长），7 天滑动窗口（轮换时重设 TTL 与 Cookie `Max-Age`）。

## 3. 接口清单与契约

统一前缀 `/api/v1`；统一响应体 `{code, message, data, requestId}`；`requestId` 与响应头 `X-Request-Id` 一致；HTTP 状态与 `code` 语义一致（由 ControllerAdvice / EntryPoint / AccessDeniedHandler 显式设置 `ResponseEntity`）；时间为 ISO-8601 UTC。

### 3.1 POST /auth/register 注册

请求（DTO record + Bean Validation）：

```json
{ "username": "abc", "password": "Str0ng!Pass", "displayName": "阿超" }
```

- 校验：username 4~64 位 `[a-zA-Z0-9_.-]`（校验后转小写）；password 8~64 字符、UTF-8 编码后 ≤72 字节、必须含字母与数字；displayName ≤64 位。
- 限流：`rate:register:ip:{ip}` 超过阈值（默认 10 次/小时）返回 429 `RATE_LIMITED` + `Retry-After`。
- 逻辑：用户名唯一性检查 → BCrypt(强度 10) 入库（唯一约束兜底，冲突映射 `USERNAME_TAKEN`）→ 首用户授 ROLE_ADMIN（见 §1 开关与锁）。
- 响应：`data: { "userId": "...", "username": "abc", "roles": ["ROLE_ADMIN"] }`（不直接发 Token，引导登录）。
- 错误：`USERNAME_TAKEN`（409）、`VALIDATION_FAILED`（422）、`RATE_LIMITED`（429）。

### 3.2 POST /auth/login 登录

请求：`{ "username": "...", "password": "..." }`（须带 `X-XSRF-TOKEN`）

逻辑链：
1. 规范化 username；取来源 IP。
2. 检查 `rate:login:user:{username}`（阈值 5）与 `rate:login:ip:{ip}`（阈值 20）是否超限；超限返回 423 `LOGIN_LOCKED` + `Retry-After`（剩余 TTL 秒）。
3. 查 users。**用户不存在时对固定 dummy BCrypt 哈希执行一次校验**，保持时序一致。
4. BCrypt 校验失败（含用户不存在）→ 原子递增两个计数键（首次失败设置 15 分钟 TTL）→ 返回 401 `BAD_CREDENTIALS`（用户不存在与密码错同一响应）。
5. 校验通过后再判断 `status=DISABLED` → 403 `ACCOUNT_DISABLED`；否则清零两个失败计数。
6. 生成 sid + secret → 写 `auth:rt:{sid}`（`av` = DB 当前 `auth_version`，`generation`=1）+ `SADD auth:user:sessions:{userId}`；
7. 签发 Access Token（15 分钟）。
8. 下发 Refresh Cookie 与 XSRF-TOKEN Cookie（确保存在）。

响应：

```json
{
  "code": "OK", "data": {
    "accessToken": "eyJ...",
    "expiresIn": 900,
    "user": { "userId": "...", "username": "abc", "roles": ["ROLE_USER"], "displayName": "阿超" }
  }
}
```

Cookie（仅 local profile 关闭 Secure）：

```
Set-Cookie: xyzw_refresh=<sid>.<secret>; Path=/api/v1/auth; HttpOnly; Secure; SameSite=Lax; Max-Age=604800
Set-Cookie: XSRF-TOKEN=<随机值>; Path=/; Secure; SameSite=Lax
```

XSRF-TOKEN Cookie 非 HttpOnly（供前端读取后放入 `X-XSRF-TOKEN` 头）；`/api/v1/auth/**` 的全部 POST 强制双提交校验（含 register/login/refresh/logout）。前端使用 Axios 默认 `xsrfCookieName: 'XSRF-TOKEN'` / `xsrfHeaderName: 'X-XSRF-TOKEN'`（同源生效），或在拦截器显式读取。校验失败由 `AccessDeniedHandler` 识别 `InvalidCsrfTokenException` 返回 403 `AUTH_CSRF_INVALID`（保留 `requestId`）。

### 3.3 POST /auth/refresh 刷新（Lua 原子轮换）

- 入参：仅 Cookie（+ `X-XSRF-TOKEN` 双提交 CSRF 头），不走 Bearer。
- 先由 Java 读 DB `users`（`status`、`auth_version`），再调用 Lua：HGETALL `auth:rt:{sid}` → 依次校验：
  - status=VALID、`tokenHash` 匹配、`now < absoluteExpiresAt`、`av == DB 当前 auth_version`（DB 值作为脚本参数传入）。
- Lua 分支：
  - 全部通过 → `generation+1`、新 tokenHash（新 secret）、TTL=`min(7 天, absoluteExpiresAt 剩余)`、返回 OK；
  - `tokenHash` 不符（重放旧值/猜测）→ 删除该 sid 并从 sessions Set 移除（整会话撤销）→ INVALID；
  - rt 不存在/过期 → INVALID（无需删除）；
  - `av` 不符或用户 DISABLED/不存在 → 删除该 sid 并 SREM → REVOKED。
- Java 处理：
  - OK → 用 DB 当前 av 签发新 Access Token、下发新 secret 的 Refresh Cookie（**sid 不变**）；
  - INVALID → 401 `AUTH_REFRESH_INVALID`，同时 `Set-Cookie` `xyzw_refresh=` `Max-Age=0` 清 Cookie；
  - REVOKED → 401 `AUTH_SESSION_REVOKED`，同时清 Cookie。
- Access Token Claims：`sub(userId), sid, jti, roles, av(auth_version), iss, aud, iat, exp`。`iss=xyzw-helper-api`、`aud=xyzw-helper-web`；HS256 且验签只接受 HS256（算法白名单）；密钥 ≥32 字节，由环境变量 `XYZW_JWT_SECRET` 注入，启动时校验不达标则启动失败；TTL 固定 15 分钟（配置项 `xyzw.security.access-token-ttl`，默认 `15m`）。
- 多标签页：前端通过 `navigator.locks`（锁名 `xyzw-auth-refresh`）+ `BroadcastChannel('xyzw-auth')` 串行刷新并广播登录态（见 §5）。

### 3.4 POST /auth/logout 退出

- 需 CSRF；从 Bearer Access Token 的 `sid` 取会话（验签通过且未过期时），或从 Refresh Cookie 解析 sid；Cookie 路径必须先用 Lua 校验 `tokenHash` 匹配才允许删除（sid 泄露不足以删除他人会话）。
- Lua/事务：`DEL auth:rt:{sid}` + `SREM auth:user:sessions:{userId}`；
- [P2] jti/sid 黑名单（MVP 靠 Access 短时效自然过期）；**已知权衡**：登出后旧 Access Token 在剩余 exp（≤15 分钟）内仍可用于受保护接口；
- 下发同名同属性 `xyzw_refresh=; Max-Age=0` 清除浏览器凭证；`XSRF-TOKEN` 保留供后续登录复用；
- 响应 `OK`（幂等）：CSRF 校验通过且无有效会话时同样返回 OK 并清 Refresh Cookie。

### 3.5 POST /users/me/password 改密（Bearer 认证）

请求：`{ "oldPassword": "...", "newPassword": "..." }`

- 旧密码校验失败 → 400 `OLD_PASSWORD_INCORRECT`（用 400，避免前端 401 刷新拦截误触）；新旧相同 → 400 `PASSWORD_UNCHANGED`。
- 事务内：`UPDATE users SET password_hash=?, auth_version=auth_version+1, updated_at=now() WHERE id=?`；提交。
- 提交后：读取 `auth:user:sessions:{userId}` 全部 sid，逐个 `DEL auth:rt:{sid}` 并 `DEL` 该 Set；随后为**当前会话**重建（sid 沿用当前 Access Token 的 `sid`，新 secret，`av` = 新 auth_version，更新 `generation`）并重新签发。
- **响应体**：`{ "code":"OK", "data": { "accessToken": "...", "expiresIn": 900, "user": { ... } } }`，并下发新 Refresh Cookie；前端据此更新 authStore，当前页签继续可用。
- 其余设备：旧 Access Token 因 av 不符在过滤器返回 401 `AUTH_SESSION_REVOKED`；旧 Refresh Cookie 因 rt 已删/av 不符在刷新时返回 401。清理失败的兜底由 DB av 校验与 rt.av 校验闭合（残留 rt 刷新时 `av` 不等 → 撤销）；清理失败重试 3 次并记日志告警。

### 3.6 DELETE /admin/users/{userId}/sessions 管理员踢人（Bearer + ROLE_ADMIN）

- 逻辑与改密的会话清理部分一致：目标用户 `auth_version + 1`，清全部 `auth:rt:{sid}` 与 sessions Set；不重签当前会话（允许踢自己）。
- 错误：目标不存在 → 404 `USER_NOT_FOUND`；非 ADMIN → 403 `AUTH_FORBIDDEN`。成功返回 `OK`。

### 3.7 GET /users/me 当前用户

校验 Access Token 后返回 `userId/username/roles/displayName`；用于刷新页面后的会话补偿查询（主恢复路径为 §5 的 refresh）。

### 3.8 GET /auth/csrf 获取 CSRF Cookie

- 无认证、幂等；触发并确保 `XSRF-TOKEN` Cookie 存在（`CookieCsrfTokenRepository`），返回 `ApiResponse.ok({headerName:"X-XSRF-TOKEN", cookieName:"XSRF-TOKEN"})`。
- 前端在首次提交任何 `/auth/**` POST 前，若 `XSRF-TOKEN` Cookie 不存在，先调用本接口。

## 4. 错误码与 401/403 分级（对齐 §3.3）

| HTTP | code | 前端行为 |
|---|---|---|
| 401 | `AUTH_ACCESS_EXPIRED` | 触发单飞刷新队列（仅此码触发） |
| 401 | `AUTH_REFRESH_INVALID` | 清 authStore 与 Query 缓存，跳 /login |
| 401 | `AUTH_SESSION_REVOKED` | 同上，提示「会话已失效，请重新登录」 |
| 401 | `AUTH_UNAUTHENTICATED` | 同上（无 Token 访问受保护接口） |
| 401 | `BAD_CREDENTIALS` | 登录页提示账号或密码错误（**不触发刷新**） |
| 403 | `AUTH_FORBIDDEN` | 不触发刷新，提示权限不足 |
| 403 | `AUTH_CSRF_INVALID` | 不触发刷新；重新获取 CSRF Cookie 后重试一次 |
| 403 | `ACCOUNT_DISABLED` | 登录页提示账号已禁用 |
| 423 | `LOGIN_LOCKED` | 登录页提示（带 `Retry-After`） |
| 429 | `RATE_LIMITED` | 通用限流提示（带 `Retry-After`） |
| 400 | `OLD_PASSWORD_INCORRECT` / `PASSWORD_UNCHANGED` | 改密表单内联错误 |
| 409 | `USERNAME_TAKEN` | 注册表单提示 |
| 422 | `VALIDATION_FAILED` | 表单内联错误 |
| 404 | `USER_NOT_FOUND` | 管理端提示 |
| 500 | `INTERNAL_ERROR` | 通用错误 |

JwtAuthenticationFilter 校验顺序：提取 Bearer（无则继续匿名，由 AuthorizationFilter 决定是否 401）→ 验签（HS256 白名单）→ exp（过期 → `AUTH_ACCESS_EXPIRED`）→ 解析 `sub/sid/av/roles` → **按主键回源 DB 查 `users(id, status, auth_version)`**：用户不存在或 DISABLED → `AUTH_SESSION_REVOKED`；`av != DB.auth_version` → `AUTH_SESSION_REVOKED`；通过则写入 SecurityContext（roles 取自 Token，角色变更同样要求递增 av）。每次请求一次主键单行查询，满足控制面 P95 < 300ms 预算。

401/403 JSON 由 AuthEntryPoint / AccessDeniedHandler 输出，结构与 GlobalExceptionHandler 一致（含 requestId）。

## 5. 前端配套（Phase 2 范围）

| 件 | 设计 |
|---|---|
| `stores/authStore.ts` | 仅内存保存 `accessToken/expiresAt/currentUser/authStatus`（`initializing`/`authenticated`/`unauthenticated`）；**禁止 persist 中间件**；`setAuth/clearAuth` |
| `utils/request.ts` | Axios 实例：请求拦截器带 Bearer；响应拦截器只对 `401 + AUTH_ACCESS_EXPIRED` 触发单飞刷新：`navigator.locks.request('xyzw-auth-refresh')` 内调用独立 `refreshClient`（不经拦截器，带 Cookie 与 XSRF 头），成功后更新 authStore 并经 `BroadcastChannel('xyzw-auth')` 广播，重放等待队列；重放请求若再次 401 则不再触发刷新；`AUTH_REFRESH_INVALID/SESSION_REVOKED/UNAUTHENTICATED` → `clearAuth + queryClient.clear() + 跳 /login` |
| `api/auth.ts` | register/login/logout/refresh/me/csrf 封装；`ensureCsrf()`（Cookie 缺失时调 `GET /auth/csrf`） |
| 会话恢复 | `ensureSession()`：`authStatus=initializing`；先确保 XSRF Cookie，再 `POST /auth/refresh`（Cookie + XSRF 头）→ 成功 `setAuth(resp.data)`（含 user）→ authenticated；失败 `clearAuth` + 清 Query 缓存 → unauthenticated |
| `ProtectedRoute` | `initializing` 时等待/触发 `ensureSession()`；authenticated 放行；unauthenticated 跳 `/login`。**刷新页面后的主恢复路径即此 refresh 调用**，`/users/me` 仅作补偿 |
| `pages/auth/LoginPage.tsx` | antd Form：登录/注册 Tab 切换；提交接 3.1/3.2 契约；登录成功后 `setAuth` 并跳转，已登录访问 /login 跳 `/` |
| `queryClient.ts` | 仅提供 QueryClient 实例，401 处理集中在 request.ts 单一入口，避免双重刷新 |
| 跨页签 | `BroadcastChannel('xyzw-auth')` 广播 `token`/`logout`；收到 logout 清本地状态；收到新 token 更新内存（不持久化） |

## 6. 任务拆解与顺序（T0~T9）

| # | 任务 | 产出 | 验收 |
|---|---|---|---|
| T0 | 前置骨架补齐（见第 0 节） | ApiResponse/ErrorCode/RequestId/异常处理/MetaController/SecurityConfig 壳/前端壳 | S9 式冒烟：`/api/v1/meta/health` 经 Vite 代理返回统一响应 + X-Request-Id |
| T1 | Flyway V2 + 实体/Mapper | users/user_roles/user_user_roles + entity/mapper（entity 用 @Data，禁 record） | Testcontainers 下 Flyway 执行成功；用户名冲突映射 USERNAME_TAKEN 有测试 |
| T2 | Redis 配置 + Lua 脚本 | RedisConfig(StringRedisTemplate)、refresh_rotate.lua（含 av 校验）、rate_limit.lua | 脚本单元测试：轮换/重放拒绝/av 不符撤销/计数原子性 |
| T3 | 注册 + 登录接口 | AuthController.register/login + AuthSessionService + 首用户 ADMIN 开关 | JUnit+Testcontainers：首用户 ADMIN（含并发）、限流锁定（用户名与 IP）、DISABLED 仅在密码正确后返回、错误密码与不存在用户响应一致 |
| T4 | JWT 签发与过滤器 | JwtTokenProvider(Nimbus HS256 + iss/aud + 算法白名单)、JwtAuthenticationFilter（回源 DB 校验 av/status）、AuthEntryPoint/AccessDeniedHandler、CSRF 失败统一 JSON | claims 完整；改密后旧 Access 立即 401 REVOKED；禁用账号立即失效 |
| T5 | 刷新 + 登出 | refresh（Lua 轮换 + av 校验）/logout（Bearer 或 Cookie sid + tokenHash 校验 + 清 Cookie） | 重放旧 Refresh 被拒且会话撤销；av 不符刷新 401 SESSION_REVOKED；Cookie Max-Age=0 |
| T6 | 改密 + 踢人 + me | password（返回新 accessToken + 新 Cookie）/sessions/me | 改密后旧 Access 401 REVOKED、当前会话凭新 Token 正常；踢人后目标全端 401 |
| T7 | 前端登录页 + 单飞刷新 + 跨页签 | LoginPage/authStore/request.ts/api/auth.ts/ensureSession | MSW：并发 3 请求只刷 1 次、全部重放成功；刷新页面后 `ensureSession` 恢复；跨页签并发刷新只产生一次轮换 |
| T8 | 全链路联调 | 真实前后端联调 | Playwright：注册→登录→刷新页面静默恢复→双页签并发刷新→改密→旧页签 401→登出；localStorage/IndexedDB 无平台 Token |
| T9 | 收尾 | 执行记录回填 + ADR（av 缓存收紧、跨页签锁提前、首用户 ADMIN 开关） | 文档与实现一致；红线检查通过 |

**安全红线（贯穿 T0~T9）**：日志禁止打印 password/secret/token；Access Token 不落任何持久化；数据库无 Token 明文列；错误信息不泄露用户是否存在；限流键含 IP 维度；CSRF 失败返回 `AUTH_CSRF_INVALID`。

## 7. 明确不做（本阶段范围外）与已知权衡

- [P2] jti/sid 毫秒级黑名单（MVP 下登出后旧 Access 在剩余 exp ≤15 分钟内仍可用）、reveal 重认证、账号注销冷静期
- 验证码 / OAuth 登录（D3 决策：后续扩展）
- 游戏微信/手机号导入（与平台登录无关，属 Token 导入域，Phase 3）
- 审计日志（登录/改密/踢人）归入 Phase 3 `audit_logs`
- 登录 / 注册 / 刷新 / 登出的限流与锁定阈值可配置（`xyzw.security.rate-limit.*`），默认值见 §2

## 8. 修订记录（相对 v1.0）1. Refresh 轮换校验会话 `av`；改密/踢人/禁用/角色变更均递增 `auth_version`，残留会话刷新被撤销。
2. 去掉 `auth:user:av` 缓存，JwtAuthenticationFilter 每请求回源 DB 校验 `auth_version` 与 `status`（对应 ADR）。
3. 前端新增 `authStatus` 与 `ensureSession()` bootstrap，修正「刷新页面后路由守卫直接跳登录」流程矛盾；T8 验收补跨页签刷新。
4. 多标签页刷新锁从 P2 提前进 MVP（Web Locks + BroadcastChannel），避免正常并发刷新被当重放踢下线。
5. 登录：dummy BCrypt 等时校验，用户不存在与密码错统一 `BAD_CREDENTIALS`；DISABLED 仅在密码正确后返回；成功清零限流计数；限流增加 IP 维度与注册限流。
6. 补全 `GET /auth/csrf`、XSRF-TOKEN Cookie 属性、CSRF 失败错误码，以及 401/403 错误码表（`ACCOUNT_DISABLED`、`AUTH_CSRF_INVALID`、`OLD_PASSWORD_INCORRECT`、`PASSWORD_UNCHANGED`、`RATE_LIMITED`、`USER_NOT_FOUND`）。
7. 补全 logout sid 来源与 tokenHash 校验、幂等定义、Cookie 清理；补全改密响应体（新 accessToken + 新 Cookie）；刷新失败清 Cookie。
8. 数据库：user_roles 改 UUID 主键与「全表 UUID」一致；username 小写规范化；密码长度按字符与 UTF-8 字节双限制；首用户 ADMIN 加开关与 advisory lock；唯一冲突映射。
9. Token 规范：sid/secret 编码、iss/aud 具体值、HS256 白名单、密钥启动校验、TTL 配置项；时间字段统一 epoch 毫秒。
10. `auth:user:sessions` 不设 TTL 并明确同步维护与残留清理；RequestIdFilter 顺序与 MDC 清理；移除 GlobalExceptionHandler 上无效的 `@Hidden`；放行范围收窄到 `/actuator/health`。

## 9. 执行记录表（执行过程中回填）

| 任务 | 完成时间 | 实际结果 | 异常与处置 | 备注 |
|---|---|---|---|---|
| T0 前置骨架补齐 | 2026-12-15 13:26 | ✅ 后端：ApiResponse/ErrorCode(17 码)/RequestIdFilter/GlobalExceptionHandler/MetaController/AuthController(csrf)/SecurityConfig(双提交 CSRF+JSON 401-403)/Knife4jConfig 编译通过；前端：authStore/request.ts/api/auth.ts/queryClient/providers/router/ProtectedRoute/LoginPage 就位，lint 0 警告 + typecheck + 3 单测 + build 全绿 | ①Jackson 3 已移除 WRITE_DATES_AS_TIMESTAMPS，yml 显式声明导致启动失败 → 删除（默认即 ISO-8601）；②CSRF 失败误报 AUTH_FORBIDDEN（MissingCsrfTokenException 是 AccessDeniedException 直接子类，非 cause 包装）→ 修正判断；③未实现端点返回 500 → 补 NoResourceFoundException→404 映射 | 验收冒烟全过：meta/health 经 Vite 代理统一响应+X-Request-Id、/auth/csrf 下发 XSRF-TOKEN、401/403/404 分级正确。遗留：Spring Security "generated password" WARN 待 T4 排除；XSRF Cookie 属性（Secure/SameSite）待 T3 随登录 Cookie 一起定制 |

| T1 用户与角色持久层 | 2026-12-15 | Flyway V2 建立 users、user_roles、user_user_roles，预置 ROLE_USER/ROLE_ADMIN；UUID TypeHandler、Lombok 实体、Flex Mapper 与 UserRepository 就位 | 精确识别 PostgreSQL uk_users_username 约束并映射 USERNAME_TAKEN，其他冲突保留原异常 | PostgreSQL 17 Testcontainers 集成测试 7 项通过（迁移重入、读写映射、角色关联与级联删除、唯一冲突、非法状态与并发重复注册）；后端共 38 项测试通过。注册/登录接口尚未实现 |
| T2 Redis 会话与限流 | 2026-12-15 | RedisConfig/StringRedisTemplate、配置校验、RefreshToken、会话与限流服务，以及创建/轮换/退出/全端撤销/限流 Lua 已实现 | 会话采用 Redis 服务端时间，7 天滑动期限受 30 天绝对期限约束；av 用十进制字符串比较，避免 BIGINT 精度丢失；脚本面向单实例 Redis，不支持 Cluster 跨 slot | Redis 8.2 Testcontainers 19 项 + 凭证测试 10 项通过；后端共 67 项测试。T3 注册登录与 T4 JWT 仍待实现 |
| T3 注册+登录接口 | 2026-12-15 | AuthController.register/login + AuthService（限流锁定、dummy BCrypt 等时校验、DISABLED 判定、清零失败计数、建会话）；DTO Bean Validation；首用户 ROLE_ADMIN（advisory lock + 开关）；BusinessException 支持 Retry-After 头 | 应用层显式生成 UUID 主键（insert 后不依赖 keygen 回填）；selectOneById 对 UUID 主键在运行期报 primaryValues 空，改用显式 @Select findById | API 冒烟通过：admin 登录 200 OK、错误密码 BAD_CREDENTIALS、刷新/登出/Redis 会话轮换正常 |
| T4 JWT 签发与过滤器 | 2026-12-15 | JwtTokenProvider（Nimbus HS256 白名单、iss/aud、密钥 ≥32B 启动校验、claims: sub/sid/jti/roles/av）+ JwtAuthenticationFilter（Bearer 提取→验签→回源 DB 校验 status/av→SecurityContext）+ local profile 开发密钥；pom 增 nimbus-jose-jwt 10.5（Boot 4 BOM 不再托管版本，10.x 依赖 tink/gson/protobuf/error_prone 已手工补入本地仓库） | Controller 的 AuthPrincipal 参数必须加 @AuthenticationPrincipal，否则被当 ModelAttribute 绑定全 null（/users/me 曾 USER_NOT_FOUND）；过期为 AUTH_ACCESS_EXPIRED、验签失败 AUTH_UNAUTHENTICATED、av/DISABLED 为 AUTH_SESSION_REVOKED | 新增代码未跑 Testcontainers 单测（后续补）；curl 冒烟：me 200、无 Token 401 |
| T5 刷新+登出+me | 2026-12-15 | refresh（Cookie 解析→DB 回源→Lua 轮换 sid 不变→新 Access+新 Cookie；INVALID/REVOKED 清 Cookie）、logout（Bearer sid 优先，Cookie 路径 tokenHash 校验，幂等清 Cookie）、UserController GET /users/me | 无 | API 冒烟：刷新 OK 且会话 generation 递增、登出后刷新 AUTH_REFRESH_INVALID |
| T8 部分联调（ego lite E2E） | 2026-12-15 | 真实浏览器 E2E：登录页填 admin/123123123 → 登录跳 / 控制台；刷新页面静默恢复会话仍停留在控制台 | 前端 ProtectedRoute 已于当日补 ensureSession 最小 bootstrap（refresh 成功 setAuth / 失败 clearAuth 跳登录） | ✅ localStorage/sessionStorage 无平台 Token（红线）；HttpOnly xyzw_refresh Cookie 正常下发；T8 剩余项（双页签并发刷新、改密、踢人）待 T6/T7 后补测 |
| T6 改密+踢人 | 2026-12-16 | POST /users/me/password（单条 UPDATE 原子 av+1 → revokeAll → 当前会话同 sid 重建重签 + 新 Cookie）；DELETE /admin/users/{userId}/sessions（av+1 + revokeAll，DB 提交后清会话）；SecurityConfig 增加 hasRole("ADMIN") 收口 | 改密重建会话用 RefreshToken.rotateSecret() 保持 sid；旧 Access 在改密后首个请求即 401 AUTH_SESSION_REVOKED（实测） | curl 冒烟：改密 OK → 旧 Token REVOKED → 新密码登录 OK；admin 种子密码 123123123 不满足字母+数字策略，测试后已 DB 重置回种子哈希（注意事项：密码策略与种子值冲突，Phase 3 建议调整种子） |
| T7 前端单飞刷新+跨页签 | 2026-12-16 | request.ts：401+AUTH_ACCESS_EXPIRED 经 navigator.locks('xyzw-auth-refresh') 单飞刷新（Promise 复用），成功重放一次（__retried 防循环）；会话类错误码 clearAuth+queryClient.clear()+跳 /login（动态 import router 防循环依赖）；BroadcastChannel('xyzw-auth') 广播 token/logout；ConsoleHome 增加登出按钮 | 前端无 401 过期场景的稳定复现手段，单飞逻辑靠代码审查 + 后端过期未直接注入测试（Token TTL 15m） | typecheck/lint 0 警告/3 单测/build 全绿 |
| T8 补充联调（改密/登出/锁定） | 2026-12-16 | API：改密→旧 Token REVOKED→新密码登录→改回；连续错误密码累计 5 次后 423 LOGIN_LOCKED + Retry-After:900（实测正确：CHECK 在第 5 次失败前即拒绝第 5 次新尝试，语义为"5 次失败锁定"）；浏览器 E2E：登录→控制台→点登出→回 /login，localStorage 无 Token | 排障记录：本机 6379 有原生 Windows redis-server（127.0.0.1）与 docker xyzw-v2-redis 并存，后端 localhost 连接命中原生实例，限流键清错了实例导致一度误判"Redis 无键仍被锁"；清原生实例键后恢复。**长期建议：停用原生 Redis 或将 compose redis 映射到非 6379 端口，避免双实例混淆** | ✅ T8 主链路（登录/恢复/改密/登出/锁定）全部通过；跨页签并发刷新待多页签脚本补测 |
| T9 收尾（复核与一致性修复） | 2026-12-16 | 修复测试上下文缺失 JWT 密钥（新增 application-test.yml，UserPersistenceTest 7 项 Error 清零）；新增 JwtTokenProviderTest、AuthServiceTest；前端补请求拦截器 Bearer 注入、ensureSession 单飞恢复、AUTH_CSRF_INVALID 重试、登录页已登录跳转；改密改为沿用已验证 Access Token 的 sid，并对 revokeAll 重试 3 次记录告警；JwtTokenProvider 验签增加 iss/aud/sid 校验；SourceIp 仅在 `xyzw.security.trust-forwarded-for=true` 时信任 X-Forwarded-For；新增 ADR 0004 | 重启占用 target jar 的本地后端后重跑 verify 通过；前端构建仍有 chunk 过大与动态 import 无效警告 | 后端 `mvnw verify` 74 项测试 0 失败、JAR 打包成功；前端 lint/typecheck/3 单测/build 通过；重启后登录与 /users/me 冒烟通过；MSW 并发刷新与真实跨页签自动化测试仍待补 |
| T8 建议落地（Redis 双实例处置） | 2026-12-16 | compose.dev.yaml 将 Docker Redis 映射改为 `16379:6379`；application-local.yml 默认 `XYZW_REDIS_PORT=16379`（可用环境变量覆盖）；容器重建后 PING 正常。后端配置自此显式指向 Docker 实例，双实例混淆根除 | 原生 Windows Redis 是自启动服务，停用需管理员权限（`Stop-Service Redis` + `Set-Service Redis -StartupType Manual`），当前会话无提权未执行；在管理员终端执行一次即可彻底停用 | T8 排障记录中的长期建议已按"换端口"方案落地；已停止占用 target jar 的 jar 方式后端进程并重跑 verify |
