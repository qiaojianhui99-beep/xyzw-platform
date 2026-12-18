# 生产容器化部署、备份与恢复手册（Phase 6）

> 适用范围：`xyzw-helper-v2` 容器化生产栈（`compose.yaml` + `docker/nginx/*` + `scripts/ops/*`）。  
> 所有命令均基于 2026-12-18 实际演练验证，严禁将包含真实密钥的 `.env` 或 `backups/` 提交到仓库。

## 1. 拓扑与端口隔离

| 服务 | 镜像 | Profile / 关键参数 | 网络与端口 | 持久化 |
|---|---|---|---|---|
| `nginx` | `xyzw-helper-frontend:local`（多阶段 Node 24 → Nginx 1.27） | 挂载 `docker/nginx/{nginx.conf,default.conf,security-headers.conf}` | 仅暴露 `${XYZW_HTTP_BIND:-127.0.0.1}:${XYZW_HTTP_PORT:-8088}->80` | 无状态 |
| `api` | `xyzw-helper-backend:local`（多阶段 JDK 21 → JRE 21 非 root） | `SPRING_PROFILES_ACTIVE=prod,api`，`SPRING_FLYWAY_ENABLED=true`，`XYZW_API_DOCS_ENABLED=false`，`XYZW_WORKER_ENABLED=false` | 仅 `xyzw-internal` 内部网络 | 无状态 |
| `worker` | 复用 `xyzw-helper-backend:local` | `SPRING_PROFILES_ACTIVE=prod,worker`，`SPRING_FLYWAY_ENABLED=false`，`XYZW_WORKER_ENABLED=true`；默认副本数 `${XYZW_WORKER_REPLICAS:-1}` | 仅 `xyzw-internal` 内部网络 | 无状态 |
| `postgres` | `postgres:17-alpine` | `TZ=UTC`，初始化扩展脚本只读挂载 | 仅 `xyzw-internal`（**不暴露宿主机端口**） | 命名卷 `pgdata` |
| `redis` | `redis:8.2-alpine` | `docker/redis/redis.conf`（AOF + `noeviction`）+ `--requirepass` | 仅 `xyzw-internal`（**不暴露宿主机端口**） | 命名卷 `redisdata` |

## 2. 首次部署步骤

### 2.1 准备环境与密钥

```powershell
# 1. 复制模板并填入高强度随机密钥（切勿使用示例占位值）
Copy-Item .env.example .env

# 2. 建议在 PowerShell 生成 4 个独立密钥（JWT ≥ 32 字节；Master Key 为 Base64 32 字节）
#    - XYZW_PG_PASS         : 24 字节十六进制
#    - XYZW_REDIS_PASSWORD  : 24 字节十六进制
#    - XYZW_JWT_SECRET      : 48 字节 Base64
#    - XYZW_TOKEN_MASTER_KEY: 32 字节 Base64（妥善离线备份，丢失将无法解密已入库游戏 Token）

# 3. 校验编排配置
docker compose -f compose.yaml --env-file .env config --quiet
```

> **TLS 要求**：对外上线须启用 HTTPS（参考 `docker/nginx/tls.conf.example` 或前置 TLS 网关）并保持 `XYZW_COOKIE_SECURE=true`、`XYZW_TRUST_FORWARDED_FOR=true`、`XYZW_API_DOCS_ENABLED=false`。

### 2.2 构建并启动

```powershell
docker compose -f compose.yaml --env-file .env build
docker compose -f compose.yaml --env-file .env up -d --wait
docker compose -f compose.yaml --env-file .env ps
```

### 2.3 初始化首个生产管理员

生产 `prod` Profile **禁止**加载 `db/seed-local` 且关闭 `bootstrap-admin-first-user`，数据库初始 `users` 为空。

1. 通过前端页面 `/login` 的「注册」页签或 `POST /api/v1/auth/register` 注册运维账号（使用强密码）。
2. 执行授权脚本授予 `ROLE_ADMIN`：

```powershell
pwsh -NoProfile -File .\scripts\ops\grant-admin.ps1 -Username <ops_username> -EnvFile .env
```

3. 重新登录后验证「系统管理 → 审计日志 / 会话管控」可正常访问。

### 2.4 上线后即时核检

```powershell
# 文档与 Actuator 在 Nginx 层必须返回 404
foreach ($p in @("/doc.html", "/v3/api-docs", "/swagger-ui/index.html", "/actuator/health")) {
    $code = curl.exe -s -o NUL -w "%{http_code}" "http://127.0.0.1:8088$p"
    Write-Output "$p -> $code"
}

# 健康探针与安全响应头
curl.exe -sS http://127.0.0.1:8088/api/v1/meta/health
curl.exe -sI http://127.0.0.1:8088/
```

## 3. 备份与恢复（RPO / RTO）

SLO 基线（见 `docs/01-REFACTOR-ARCHITECTURE.md`）：每日 `pg_dump` 备份，**RPO ≤ 24h、RTO ≤ 4h**。

### 3.1 执行 PostgreSQL 逻辑备份

```powershell
pwsh -NoProfile -File .\scripts\ops\backup-postgres.ps1 -ComposeFile compose.yaml -EnvFile .env -OutputDir backups
```

脚本行为：在 `postgres` 容器内执行 `pg_dump -Fc --no-owner --no-privileges`，导出至宿主机 `backups/xyzw_helper_<UTC>.dump` 并生成 `.sha256` 校验文件。运维应将 `.dump`、`.sha256` 及加密离线保管的 `XYZW_TOKEN_MASTER_KEY` 同步至异机/对象存储。

### 3.2 执行恢复（含一致性停写与健康验证）

```powershell
pwsh -NoProfile -File .\scripts\ops\restore-postgres.ps1 `
  -DumpPath .\backups\xyzw_helper_<timestamp>.dump `
  -ComposeFile compose.yaml -EnvFile .env
```

脚本行为：校验 SHA-256 → 停止 `worker` 与 `api` 阻止写入 → 断开残留连接并重建目标库 → `pg_restore --exit-on-error` → 拉起 `api` / `worker` 并轮询等待 `api` 达到 `healthy` → 输出实测 `RtoSeconds`。

> **关键约束**：恢复后必须使用与备份时一致的 `XYZW_TOKEN_MASTER_KEY`，否则 `game_tokens` 密文无法解密（`reveal` 与 Worker 解密会失败）。

### 3.3 2026-12-18 演练实测数据

在隔离栈（`xyzw-prod-drill`，含 1 管理员、2 加密 Token、1 分组、2 模板、2 计划、1 已完成 Run、5 条日志、2 条云同步设置）实测：

| 指标 | 基线要求 | 实测结果 |
|---|---|---|
| 备份耗时与体积 | 每日可完成 | `7.34 s`，`41,423 bytes`（附 SHA-256 校验） |
| 灾难恢复 RTO（含停写 + 重建库 + `pg_restore` + 拉起 `api`/`worker` 至 healthy） | ≤ 4 h（14,400 s） | **`16.49 s`** |
| 恢复后业务校验 | 数据与密文可用 | 登录、`ROLE_ADMIN`、2 Token、2 计划、2 存储键、`reveal` AES-256-GCM 解密 100% 匹配 |
| 容器重建持久卷验证（`down` 无 `-v` → `up -d --wait`） | 卷数据零丢失 | `34.05 s`，全部表行数与重启前完全一致 |
| 计划 RPO（按每日定时任务执行 `backup-postgres.ps1`） | ≤ 24 h | ≤ 24 h（可按业务量加密至每 6 h） |
