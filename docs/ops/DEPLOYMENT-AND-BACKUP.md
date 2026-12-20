# 生产容器化部署、备份与恢复手册（Phase 6）

> 适用范围：`xyzw-helper-v2` 容器化生产栈（`compose.yaml` + `docker/nginx/*` + `scripts/ops/*`）。Phase 8 的 P8-1.2 生产参数透传已实现并完成 Compose config 验证；指标、Webhook 与保留治理仍为待实施目标，见 `docs/09-PHASE8-PRODUCTION-HARDENING-PLAN.md`。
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

### 2.1.1 Phase 8 P8-1.2 生产环境变量（已实现）

P8-1.2 已在 `compose.yaml` 的 `worker.environment`、`.env.example` 与 `application.yml` 显式透传以下变量，避免生产容器默认 UTC 造成 Cron 相差 8 小时，并让游戏连接/节流参数无需重打镜像即可调整：

```powershell
XYZW_WORKER_CRON_ZONE=Asia/Shanghai
XYZW_GAME_WS_BASE_URL=wss://xxz-xyzw.hortorgames.com/agent
XYZW_GAME_ALLOWED_WS_HOSTS=xxz-xyzw.hortorgames.com
XYZW_GAME_MAX_SESSIONS=2
XYZW_GAME_COMMAND_DELAY=500ms
```

说明：

- 修改 `.env` 后必须重新执行 `docker compose -f compose.yaml --env-file .env config --quiet`，再滚动重建 `worker`。
- `XYZW_WORKER_CRON_ZONE=Asia/Shanghai` 是业务挂钟；不要只设置容器 `TZ` 或依赖主机时区。容器默认 UTC 下，`0 0 8 * * *` 原本会在 16:00（中国标准时间）触发；显式配置后按 08:00 触发。
- `XYZW_GAME_ALLOWED_WS_HOSTS` 是逗号分隔的受控主机白名单；禁止配置 `*`、临时私网主机或由业务请求动态覆盖。
- P8-1.3 的 Redis 同账号锁已实现；正式扩多 Worker 前仍需完成容器集成/可观测性 G8 复跑，在此之前保持 `XYZW_WORKER_REPLICAS=1`。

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

---

## 4. Phase 8 运维补充：历史保留与内网监控（待实施契约）

> 本节是 P8-3 的实施与验收清单，不代表基线 `97e7421` 已具备这些功能。Nginx 对 `/actuator(/.*)?` 的 404 屏蔽必须保持，监控端点只能从内部网络或受控端口转发访问。

### 4.1 历史数据保留清理

目标默认保留：终态 `scheduled_task_runs` 及其级联 `task_run_steps`/`task_logs` 30 天，`audit_logs` 180 天；`PENDING/RUNNING` 或未完成记录永不删除。环境变量目标：

```powershell
XYZW_RETENTION_ENABLED=false
XYZW_RETENTION_RUN_DAYS=30
XYZW_RETENTION_AUDIT_DAYS=180
XYZW_RETENTION_BATCH_SIZE=1000
XYZW_RETENTION_PAUSE_MS=100
```

清理必须在 Worker 中以批次执行，并由单个 leader/advisory lock 防重；生产大表先评估并发索引，避免长锁。分批策略与 SQL 示例见 `docs/09-PHASE8-PRODUCTION-HARDENING-PLAN.md` §4.3。验收时核对 Run 级联删除数量、审计保留边界、其他用户数据未受影响及 dry-run 记录。

### 4.2 内网 Prometheus 抓取

P8-3 目标接入 `micrometer-registry-prometheus` 并在内网提供 `GET /actuator/prometheus`；推荐监控栈仅在 `xyzw-internal` 网络中抓取：

```yaml
scrape_configs:
  - job_name: xyzw-api
    metrics_path: /actuator/prometheus
    static_configs:
      - targets: ["api:8080"]
  - job_name: xyzw-worker
    metrics_path: /actuator/prometheus
    static_configs:
      - targets: ["worker:8080"]
```

- 不要通过 Nginx 暴露 `/actuator`；现状 `docker/nginx/default.conf` 明确返回 404。
- 6 个核心指标、Tag 约束与禁止高基数/敏感字段见 `docs/09-PHASE8-PRODUCTION-HARDENING-PLAN.md` §4.1。
- Webhook 告警与 Prometheus Alertmanager 可并存；运维配置中不得打印 Webhook URL query、Token、`tokenId` 明文或账号敏感信息。

### 4.3 P8 上线前核对

1. `.env` 包含 P8-1 的 `XYZW_GAME_*` 与 `XYZW_WORKER_CRON_ZONE`，运行 `docker compose -f compose.yaml --env-file .env config --quiet` 通过。
2. `worker` 在目标时区生成的下一次 Run 时间与 UI 预览一致；`XYZW_WORKER_REPLICAS > 1` 前已通过同账号分布式锁测试。
3. 内网 Prometheus 可抓取健康与 6 个核心指标；外网 `/actuator` 仍为 404；无高基数或敏感 Tag。
4. 保留清理以 `XYZW_RETENTION_ENABLED=false` 安全部署后，按批开启并观察锁等待、删除数量与备份。
5. Webhook、Token 过期续期与 G8 记录完成前，不得把流量扩大到 Stage 1 以上。
