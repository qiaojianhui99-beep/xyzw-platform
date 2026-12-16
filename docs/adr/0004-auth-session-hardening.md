# ADR 0004：认证会话一致性与前端刷新收敛

- 日期：2026-12-16
- 状态：已采纳

## 背景

Phase 2 认证实现（T0–T8）过程中形成了三项需要固化并记录取舍的决策：

1. `auth_version` 的一致性来源放在哪里；
2. 多标签页与页面启动恢复时的刷新如何避免正常并发被误判为重放；
3. 首个注册用户是否直接授予管理员角色，以及如何避免并发竞态。

## 决策

### 1. `auth_version` 以 PostgreSQL 为唯一事实源

- `JwtAuthenticationFilter` 每次请求携带有效 Access Token 时，按 `sub` 主键回源查询 `users` 的 `status` 与 `auth_version`，不经过 Redis 缓存。
- 改密、管理员踢人、禁用账号都会递增 `auth_version` 或修改 `status`；旧 Access Token 在下一次请求即被判定 `AUTH_SESSION_REVOKED`。
- Refresh 会话保存在 Redis `auth:rt:{sid}`，轮换 Lua 校验会话内置 `av` 与数据库当前值一致；改密/踢人后旧 Refresh 刷新同样失败并清理会话。
- Redis 会话撤销失败最多重试 3 次并记录告警；残留会话由数据库 `av` 校验兜底关闭。

**取舍：**每个受保护请求增加一次主键单行查询，换取控制面即时失效，不维护额外的 Redis `av` 缓存一致性。

### 2. 跨页签刷新提前进 MVP：Web Locks + BroadcastChannel + 内存单飞

- 同一页签内所有 401 与页面启动恢复共享一个 `refreshInFlight` Promise，并发场景只产生一次 `/auth/refresh`。
- 跨页签通过 `navigator.locks` 的 `xyzw-auth-refresh` 锁串行刷新，成功后经 `BroadcastChannel('xyzw-auth')` 广播新 Access Token 与用户信息。
- 刷新前若 Store 中 Token 已因其他页签广播而变化，则直接复用，不再重复轮换。
- Access Token 仅存内存，不写入 localStorage/sessionStorage/IndexedDB；Refresh Token 只经 HttpOnly Cookie 传递。

**取舍：**需要支持 Web Locks/BroadcastChannel 的现代浏览器；无 Web Locks 时退化为同页签单飞、跨页签各自刷新。

### 3. 首用户管理员开关与 advisory lock

- 仅当 `xyzw.auth.bootstrap-admin-first-user=true`（local profile 默认开启，生产默认关闭）时，注册流程在事务内先执行 `pg_advisory_xact_lock(hashtext('xyzw:first-user'))`，再判断 users 是否为空，为空则授予 `ROLE_ADMIN`。
- 生产管理员由运维脚本或种子迁移创建，避免生产环境首个注册者自动获得管理员权限。

**取舍：**本地开发便利性；生产必须显式注入管理员，不依赖自举。

## 影响

- 认证设计文档 §1、§3.3、§3.5、§5 的描述与实现保持一致。
- 新增 `JwtTokenProviderTest`、`AuthServiceTest` 覆盖签发验签、iss/aud/sid 校验、改密会话重建与 Redis 清理重试。
- `SourceIp` 仅在 `xyzw.security.trust-forwarded-for=true` 时采用 `X-Forwarded-For` 首跳，默认取直连地址，避免 IP 限流键被客户端伪造。
