# 灰度切换与回滚手册（Phase 6 P6-4）

> 目标：在保留旧仓库/旧后端**只读回滚窗口**的前提下，按小流量逐步把用户与定时任务切换到 `xyzw-helper-v2`，任何关键指标越界时可在分钟级切回旧链路。Phase 8 的 P8-1/P8-3 准入项是待实施契约，见 `docs/09-PHASE8-PRODUCTION-HARDENING-PLAN.md`。

## 1. 切换前准入检查（全部满足方可放量）

- [x] **G5 通过**：`game-protocol` 黄金对拍、双 Worker `SKIP LOCKED`、租约回收、SSE 重连与降级轮询均有自动化证据（`docs/api/G5-VERIFICATION.md`）。
- [x] **T9 真实后端联调通过**：对真实后端完成 `preview → confirm → reveal 抽样对拍 → 对账`，对账不变量成立且 `secretScan.leaks = 0`。
- [x] **容器栈与备份恢复演练通过**：`compose.yaml` 6 容器 healthy、Nginx 屏蔽文档返回 404、SSE 无缓冲实时推送、实测恢复 RTO = `16.49s`（远低于 4h 基线）。
- [x] **G7 已通过（`97e7421`）**：真实游戏 WSS 会话、`role_sync` / `hang_up_claim` 真机首测与零凭据泄露核验通过（`docs/api/G7-VERIFICATION.md`）；其余 17 类动作须按 Phase 8 分批完成真机记录。
- [ ] **P8-1（上线阻断，待实施）**：Cron 显式 `Asia/Shanghai`、生产 `XYZW_GAME_*` 透传、跨 Worker 同账号 Redis 互斥锁、`200760` 写回 `EXPIRED` 与微信扫码原地续期均通过测试。
- [ ] **P8-3（上线阻断，待实施）**：Prometheus 指标与脱敏 Webhook 可观测、历史 Run/Audit 保留清理与 Dashboard `UNKNOWN`/`EXPIRED` 提醒通过验证。
- [ ] **生产上线前人工项**：
  1. 目标主机完成 `.env` 随机密钥注入与 HTTPS 证书挂载（`XYZW_COOKIE_SECURE=true`）；
  2. 完成旧系统全量只读备份快照；
  3. 明确本次发布值班人（**发布负责人 / 运维值班 / 回滚决策人**）。

## 2. 角色与职责

| 角色 | 职责 |
|---|---|
| 发布负责人（Release Owner） | 按阶段执行迁移与扩量，核对每阶段观察窗指标并签字确认进入下一档 |
| 运维值班（Ops On-Call） | 维护 `compose.yaml`、Nginx/TLS、每日 `pg_dump` 备份与容器日志采集 |
| 回滚决策人（Incident Commander） | 任意回滚阈值触发时立即宣布回滚，无需二次审批 |

## 3. 灰度放量阶段与观察窗

| 阶段 | 流量 / 用户范围 | 定时任务策略 | 最小观察窗 | 放量准出条件 |
|---|---|---|---|---|
| **Stage 0（内部验证）** | 仅运维与测试账号（1～3 人） | 手动触发 Run + 少量 `PAUSED→ENABLED` 计划 | 24 小时 | 0 个 P0/P1 错误；登录/刷新/微信扫码/SSE 正常；`pg_dump` 首轮备份成功 |
| **Stage 1（10% 首批用户）** | 约 10% 活跃用户（按用户分组白名单） | 旧系统冻结新增写操作并置只读；已迁用户在 v2 启用计划 | 48 小时 | 5xx < 0.5%；Refresh 重放 = 0；Worker 无异常租约超时；无用户数据缺失反馈 |
| **Stage 2（50% 扩量）** | 约 50% 活跃用户 | 分批跑 `migrate.mjs --yes --verify-samples 3` 并归档对账报告 | 48 小时 | 全部 SLO 指标达标；API p95 < 300ms；队列积压 < 50 |
| **Stage 3（100% 全量切换）** | 全部用户 | 旧链路停止定时任务调度，保持**只读回滚窗口 7 天** | 7 天 | 连续 7 天无回滚触发后，归档旧库快照并下线旧链路 |

## 4. 监控指标与自动/人工回滚阈值

| 监控项 | 查询 / 观测方式 | 预警阈值 | **强制回滚阈值** |
|---|---|---|---|
| 控制面 5xx 比例 | Nginx `access.log`（状态码 `5xx / total`） | > 0.5%（5 分钟） | **> 1% 持续 5 分钟** |
| Refresh Token 重放告警 | `audit_logs` 中 `AUTH_REFRESH_REPLAY` 或 401 异常激增 | > 0（触发排查） | **批量误杀（非单账号异常，> 5 独立用户/10 分钟）** |
| 任务队列积压 | `SELECT count(*) FROM scheduled_task_runs WHERE status = 'PENDING';` | > 50 | **> 100 且持续 10 分钟不下降** |
| Worker 租约超时回收 | `SELECT count(*) FROM scheduled_task_runs WHERE status = 'TIMEOUT' AND finished_at > now() - interval '15 minutes';` | > 3 / 15m | **> 10 / 15m 或连续 3 次同任务超时** |
| 凭据解密 / 审计异常 | `api`/`worker` 容器日志 `ERROR` 级别告警 | 任意 `TokenCipher` 解密失败 | **出现密文解密失败或凭据泄露风险（立即止血）** |
| 任务队列/Worker 会话 | 内网 Prometheus：`xyzw_task_queue_pending`、`xyzw_game_sessions_active`；应用指标由 `api`/`worker` 内网 `/actuator/prometheus` 提供 | 队列持续 > 50 或活跃会话异常升高 | **PENDING > 100 持续 10 分钟不下降**；结合 Worker 日志判断是否停止 worker |
| 游戏命令异常 / UNKNOWN | 内网 Prometheus：`xyzw_game_command_errors_total`、`xyzw_game_command_duration_seconds`、`xyzw_task_step_unknown_total`；对照 Webhook 事件 `TASK_RUN_FAILED`/`STEP_UNKNOWN` | 出现任一非零 `UNKNOWN` 或错误码突增 | **连续 `UNKNOWN`、同账号反复 200760 或凭据失效扩散：立即停止放量并回滚** |
| Refresh 重放 / Token 过期 | Prometheus `xyzw_refresh_replay_total`；Webhook/审计 `TOKEN_EXPIRED`、`AUTH_REFRESH_REPLAY`（脱敏事件） | 任意重放告警或批量 Token 过期 | **批量 Refresh 误杀或凭据泄露风险：立即止血并回滚** |

## 5. 标准回滚步骤（RTO 目标 ≤ 10 分钟）

触发任意强制回滚阈值时，按以下顺序执行：

```powershell
# 1. 立即停止 v2 后台 Worker，防止与旧链路并发执行同一游戏账号任务
docker compose -f compose.yaml --env-file .env stop worker

# 2. 对当前 v2 数据库留存现场备份（用于事后复盘，禁止直接删卷）
pwsh -NoProfile -File .\scripts\ops\backup-postgres.ps1 -ComposeFile compose.yaml -EnvFile .env -OutputDir backups

# 3. 上游入口（LB / DNS / 宿主机反代）将流量切回旧版只读回滚实例，并解除旧版只读模式

# 4. 验证旧版健康与用户登录恢复，并在群/公告同步回滚状态

# 5. 若需回退 v2 应用版本（同库结构无破坏性变更时）：
#    拉取上一稳定镜像标签 -> 更新 .env 或镜像 tag -> 重新 up -d --wait
docker compose -f compose.yaml --env-file .env up -d --wait api nginx
```

> **数据一致性提醒**：
> - 在 Stage 1～Stage 3 期间，旧仓库/旧后端保留只读副本与切换前全量快照；
> - 切回旧链路期间，**严禁**同时启动新旧两套系统的定时任务调度器对同一批游戏 Token 并发下发命令；
> - 如因数据库迁移或误写需恢复 v2 数据库，执行 `scripts/ops/restore-postgres.ps1` 回到切换前快照。

## 6. 2026-12-18 演练记录

- **Worker 止血与停写演练**：在 `xyzw-prod-drill`（2 × Worker + API + Nginx + PG + Redis）执行 `stop worker api` → `pg_restore` → `up -d api worker`，全程 `16.49s` 恢复健康，无残留租约冲突。
- **全栈重建演练**：执行 `docker compose down`（保留命名卷）→ `docker compose up -d --wait`，`34.05s` 全部 6 容器恢复 `healthy`，PostgreSQL 业务表（`users=1, game_tokens=2, scheduled_tasks=2, scheduled_task_runs=1, task_logs=5, user_storage=2`）完整保留。
- **浏览器端到端核验**：通过 Nginx `http://127.0.0.1:18088` 验证登录、深层路由 `/tasks/runs` 刷新自动续期（同源 Refresh Cookie）、Run 详情页与 SSE 实时流展示，控制台 0 报错、0 CSP 拦截。