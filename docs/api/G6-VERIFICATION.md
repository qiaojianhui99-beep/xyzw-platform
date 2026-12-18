# G6 验收记录：Phase 6 容器化部署、Nginx 反代与迁移/恢复演练

日期：2026-12-18

结论：**G6 通过**（多阶段镜像可重复构建、生产 `compose.yaml` 6 容器健康运行、Nginx 同源反代与 SSE 无缓冲推送验证通过、生产文档入口返回 404、T9 真实后端与容器栈迁移对账及 `secretScan.leaks=0` 通过、备份恢复演练实测 RTO `16.49s`、灰度与回滚手册及脚本就位；边界见 §3）。

## 1. 自动化门禁与演练总览

| 门禁 / 演练 | 命令 / 场景 | 结果 |
|---|---|---|
| 后端全量 | `backend> .\mvnw.cmd clean verify -B -ntp` | `BUILD SUCCESS`；`game-protocol` **7/7**、`app` **160/160**（新增 `ProdProfileStartupTest` 1 + `UserPersistenceTest#lockFirstUserRegistrationReturnsRowWithoutVoidMappingError` 1），共 **167/167** 通过 |
| 前端四件套 | `frontend> pnpm lint && pnpm typecheck && pnpm test && pnpm build` | lint 0 warnings / 0 errors；typecheck 通过；单测 8 文件 **39/39**；build 成功 |
| 主流程 E2E | `frontend> pnpm exec playwright test --repeat-each=3` | 5 用例 × 3 = **15/15** 通过 |
| 迁移工具单测 | `scripts/migration> node --test` | **3/3** 通过 |
| 编排配置校验 | `docker compose -f compose.dev.yaml config --quiet`；`docker compose -f compose.yaml --env-file .env.example config --quiet` | 两条均 exit 0 |
| 多阶段镜像构建 | `docker compose -f compose.yaml --env-file .env.example build` | `xyzw-helper-backend:local`、`xyzw-helper-frontend:local` 均构建成功；`docker image inspect` 确认环境变量无明文密钥 |
| T9 真实后端联调（local） | 对运行于 `127.0.0.1:18081` 的真实后端执行 `migrate.mjs`（拒绝确认 → `--yes --verify-samples 3` → 重复执行幂等） | 拒绝确认退出码 `3`；正式导入退出码 `0`（4 条旧 Token：2 导入 / 1 重复 / 1 跳过；1 分组；1 模板；2 计划；2 云设置 / 5 跳过；2 抽样 `reveal` 全匹配）；4 类对账不变量全部为 `true`；`secretScan.leaks=0`；复跑 `imported=0 / duplicate=3` |
| 生产栈隔离演练 | `docker compose -f compose.yaml -p xyzw-prod-drill --env-file <tmp> up -d --wait`（2 × Worker） | 6 容器全部 `healthy`（`postgres`、`redis`、`api`、`worker-1`、`worker-2`、`nginx`）；仅 `nginx` 绑定 `127.0.0.1:18088->80`，PG/Redis/API/Worker 不暴露宿主机端口 |

## 2. Phase 6 逐项证据

### 2.1 P6-1 多阶段镜像与生产编排

- **后端镜像（`backend/Dockerfile` + `backend/.dockerignore`）**：`eclipse-temurin:21-jdk-alpine` 构建 `game-protocol` + `app` → `eclipse-temurin:21-jre-alpine` 非 root 用户 `xyzw` 运行，内置 `/actuator/health` `HEALTHCHECK`。
- **前端镜像（`frontend/Dockerfile` + `frontend/.dockerignore`）**：`node:24-alpine` + `pnpm@10.33.0 --frozen-lockfile` 构建静态产物 → `nginx:1.27-alpine` 托管 `/usr/share/nginx/html`，内置 `/nginx-health` `HEALTHCHECK`。
- **API / Worker 进程分离**：新增 `application-api.yml`（`xyzw.worker.enabled=false`）与 `application-worker.yml`（`spring.flyway.enabled=false`、`xyzw.worker.enabled=true`）；更新 `application-prod.yml` 移除默认 PG 密码、支持 `SPRING_FLYWAY_ENABLED` / `XYZW_API_DOCS_ENABLED` / `XYZW_COOKIE_SECURE` / `XYZW_TRUST_FORWARDED_FOR`，同步关闭 `springdoc` 与 `knife4j`（实测验证避免 `Knife4jConfigController` 在 `springdoc` 关闭时启动失败，已补充 `ProdProfileStartupTest` 锁定）。
- **编排与模板（`compose.yaml`、`.env.example`）**：`postgres:17-alpine` + `redis:8.2-alpine`（AOF + `noeviction` + `--requirepass`）仅接入内部桥接网络 `xyzw-internal` 并挂载命名卷 `pgdata` / `redisdata`；全密钥经环境变量注入（`compose.yaml` 使用 `:?` 强制校验）。
- **演练实测**：
  - `api` 以 `prod,api` 启动并执行 8 个生产 Flyway 迁移（V1、V2、V4～V9，不含 `db/seed-local/V3`），启动后 `users = 0`；
  - `worker-1` / `worker-2` 以 `prod,worker` 启动且无 Flyway 日志，均打印 `Task worker started`；
  - 容器重建演练（`down` 保留命名卷 → `up -d --wait`）耗时 **`34.05s`**，全部表数据完整保留（`users=1, tokens=2, tasks=2, runs=1, logs=5, storage=2`）。

### 2.2 P6-2 Nginx 同源反代、SSE 无缓冲与安全头

- 新增 `docker/nginx/nginx.conf`、`docker/nginx/default.conf`、`docker/nginx/security-headers.conf`、`docker/nginx/tls.conf.example`：
  - `/doc.html`、`/v3/api-docs`、`/swagger-ui/index.html`、`/actuator/health` 在 Nginx 层全部实测返回 **HTTP `404`**；
  - `/` 与 `/api/v1/**` 响应均携带 `X-Content-Type-Options: nosniff`、`X-Frame-Options: DENY`、`Referrer-Policy: strict-origin-when-cross-origin`、`Permissions-Policy`、`Content-Security-Policy`；隐藏上游重复头与 `Server` 版本号；
  - 同源 Refresh Cookie 实测包含 `HttpOnly; Secure; SameSite=Lax; Path=/api/v1/auth`，经 `POST /api/v1/auth/refresh` 轮换通过；
  - **SSE 无缓冲实测**：通过 `http://127.0.0.1:18088` 触发含 2 个 `600ms` 延迟步骤 + 1 个 `protocol(heart_beat)` 步骤的 Run，由 Docker `worker-2` 领取执行，实时收到 5 条 SSE 事件到达偏移 `[186ms, 741ms, 753ms, 1362ms, 1366ms]`（总跨度 `1180ms` 逐步流式抵达，确认未缓冲）；携带 `Last-Event-ID: 2` 重连返回 `[3, 4, 5]` 无丢无重；
  - **浏览器实测**：在 Kettu 浏览器打开 `http://127.0.0.1:18088/login` 登录 `prodops_admin`，访问控制台概览、深层路由 `/tasks/runs`（整页导航自动 Refresh 续期成功）与 Run 详情页，页面展示 3 步骤 checkpoint 与 5 条日志，`/api/v1/task-runs/{id}/events` HTTP 200，控制台 0 报错、0 CSP 拦截。

### 2.3 P6-3 真实迁移与备份恢复演练

- 新增运维脚本 `scripts/ops/backup-postgres.ps1`、`scripts/ops/restore-postgres.ps1`、`scripts/ops/grant-admin.ps1`。
- **生产栈迁移**：对 `http://127.0.0.1:18088` 注册 `prodops_admin` → `grant-admin.ps1` 授 `ROLE_ADMIN` → 执行 `migrate.mjs --yes --verify-samples 3`，2 条加密 Token、1 分组、1 模板、1 计划、2 云设置成功入库，抽样 `reveal` 匹配，`secretScan.leaks=0`。
- **备份 → 灾难模拟 → 恢复演练**：
  1. `backup-postgres.ps1` 导出自定义格式备份 `41,423 bytes`（耗时 `7.34s`，生成 SHA-256 校验）；
  2. 模拟灾难执行 `TRUNCATE users CASCADE;`（`users` 与全部级联业务表归零）；
  3. `restore-postgres.ps1` 校验 SHA-256 → 停 `worker`/`api` → 重建库 + `pg_restore --exit-on-error` → 拉起 `api`/`worker` 至 `healthy`，实测 **RTO = `16.49s`**（远低于基线 `RTO ≤ 4h`）；
  4. 恢复后重新登录 `prodops_admin`、核对 `ROLE_ADMIN` / 2 Token / 2 计划 / 2 存储键，并调用 `POST /api/v1/game-tokens/{id}/reveal` 验证 AES-256-GCM 密文解密 100% 还原。

### 2.4 P6-4 / P6-5 灰度、回滚与运维文档

- 产出 `docs/ops/DEPLOYMENT-AND-BACKUP.md`（部署拓扑、密钥注入、首管理员授权、备份恢复与实测指标）与 `docs/ops/CANARY-AND-ROLLBACK.md`（Stage 0～3 灰度观察窗、5xx/Refresh 重放/队列积压/租约超时回滚阈值、角色职责与分钟级回滚命令）。
- 额外修复 1 处潜藏缺陷：`UserMapper.lockFirstUserRegistration()` 原使用 `@Select("SELECT pg_advisory_xact_lock(...)") void` 在 `local` profile（`bootstrap-admin-first-user=true`）触发 MyBatis 映射 PG `void` 报错导致注册 500，已改为 `SELECT 1 FROM (SELECT pg_advisory_xact_lock(...)) AS _lock` 并补充 `UserPersistenceTest` 回归用例。

## 3. 边界与遗留

- **原生 Windows Redis 服务**：当前会话为非管理员权限（`IsAdmin=False`），本机原生 `Redis` 服务仍处于 `Running / Automatic`；端口隔离（Docker `16379`、生产容器内网 `6379`）不受影响，彻底停用仍需维护者在管理员终端执行 `docs/ops/2026-12-16-redis-windows-service.md` 的 3 行命令并补录。
- **TLS 证书与真实公网域名**：本机演练经 `http://127.0.0.1:18088` 进行（浏览器按规范对 `127.0.0.1` 放行 `Secure` Cookie，与生产 HTTPS 行为一致）；生产部署上线时需按 `docker/nginx/tls.conf.example` 或前置 HTTPS 网关挂真实证书。
- **真实游戏 WebSocket 会话与 GameFrame 兼容岛**：仍按 `docs/api/G5-VERIFICATION.md` 与 `docs/adr/0005-gameframe-island-deferral.md` 边界处理，不在 G6 范围内。
- **生产实际流量切换**：Stage 0～3 灰度放量属于生产发布窗口期的人工运维动作，需在目标生产主机落盘 `.env` 与旧库只读快照后按 `docs/ops/CANARY-AND-ROLLBACK.md` 执行。

## 4. 复现

```powershell
# 1. 全量自动化验证
cd backend && .\mvnw.cmd clean verify -B -ntp && cd ..
cd frontend && pnpm lint && pnpm typecheck && pnpm test && pnpm build && pnpm exec playwright test --repeat-each=3 && cd ..
cd scripts\migration && node --test && cd ..\..

# 2. 编排校验与多阶段构建
docker compose -f compose.dev.yaml config --quiet
docker compose -f compose.yaml --env-file .env.example config --quiet
docker compose -f compose.yaml --env-file .env.example build

# 3. 生产部署、首管理员初始化与备份恢复（使用独立 .env）
Copy-Item .env.example .env
# 编辑 .env 填入随机强密钥后执行：
docker compose -f compose.yaml --env-file .env up -d --wait
pwsh -NoProfile -File .\scripts\ops\grant-admin.ps1 -Username <ops_user> -EnvFile .env
pwsh -NoProfile -File .\scripts\ops\backup-postgres.ps1 -EnvFile .env -OutputDir backups
pwsh -NoProfile -File .\scripts\ops\restore-postgres.ps1 -DumpPath .\backups\<file>.dump -EnvFile .env
```
