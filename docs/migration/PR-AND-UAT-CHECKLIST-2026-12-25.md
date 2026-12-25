# XYZW 迁移合流 PR 审阅、隔离真机 UAT 与旧快照预演清单（2026-12-25）

本清单用于衔接第一阶段代码收口（`migrate/integration-20261225`）到 PR 合并、真机分批验收、脱敏旧快照预演与 G8 签收。所有需人工审批的操作（`git push`、开 PR、清理主工作区、真机写入）均标明为**待人工确认执行**。

---

## 1. PR 审阅与合流命令（待批准后执行）

- **源分支**：`migrate/integration-20261225`（worktree：`C:\TSCode\My\xyzw-worktrees\migrate-integration-20261225\xyzw-helper-v2`）
- **目标分支**：`origin/main`（合流底座 `d55dc7c`）
- **合流亮点摘要（可直接作 PR Body）**：
  1. 结束三线分叉：以 `origin/main` 为底座完整合入产线 C 净增量（47 预设、581 题库、批量日常/主线/游戏功能/盐场页面、`schedules.mjs`、12-24 `_sys/fatal` 与跳过码修复），保留 `RedisAccountLockService`、两段式 Cocos CDN 抓取、`targetTokenId` 微信扫码原地续期与 P8-3 运维能力；
  2. 消除双 V10 与数据断层：`V10__batch_runs.sql` 改名 `V12__batch_runs.sql`（保留 `V10`/`V11`），修复 `DashboardMapper` 与 `NotificationEventService` 对 `task_id IS NULL` 的统计与告警盲区；
  3. 补齐 `SettingsPage` Webhook 端点 CRUD 管理 UI（脱敏主机/尾号、不回显明文 URL）+ E2E；
  4. 统一 `docs/api/openapi-v1.json`（43 paths / 77 schemas）与 `api.gen.ts`，补齐 `compose.yaml` `api` 时区透传，新增 `V13__retention_indexes.sql` 并接入 OpenAPI 快照、`api.gen.ts` 漂移与 Compose CI 门禁；
  5. 刷新 `docs/07-NEXT-STEPS.md` 与 `docs/09-PHASE8-PRODUCTION-HARDENING-PLAN.md` 真实状态。

```powershell
# 审阅本地提交与 diff 统计（只读）
$integ = "C:\TSCode\My\xyzw-worktrees\migrate-integration-20261225\xyzw-helper-v2"
git -C $integ log --oneline origin/main..HEAD
git -C $integ diff --stat origin/main..HEAD

# 【需你明确批准后再执行】推送并创建 PR
# git -C $integ push -u origin migrate/integration-20261225
# gh pr create --base main --head migrate/integration-20261225 --title "feat(migration): unify Line B & Line C with batch runs, Webhook UI, V12/V13 and CI gates"
```

### 合流进 `main` 后的本机清理顺序
1. 确认 `C:\TSCode\My\xyzw-snapshots\main-wip-20261224` 离线封存完好（含 `MANIFEST.sha256`）。
2. 将根目录散落的 `xyzw-v2-研发交接源码.zip` 移至离线归档目录，避免后续误用。
3. 备份主工作区本地 5432 开发库后，切回新 `origin/main` 并重建开发库卷（旧开发库曾应用产线 C 旧版 `V10__batch_runs.sql`，切勿手改 `flyway_schema_history`）。
4. 签收根目录 `旧版页面保留清单.md` 的 13 项勾选结论，正式定稿退出/延后边界。

---

## 2. 隔离环境启动与授权测试号真机验收顺序（P0-4）

使用新脚本在独立端口（PG `15432`、Redis `26379`）启动单 Worker 后端，**绝不触碰主工作区 5432 库**：

```powershell
# 终端 A（在合流 worktree 根目录）
.\scripts\ops\start-isolated-uat.ps1 -Action start

# 终端 B（前端）
cd frontend
pnpm dev
```

打开 `http://localhost:5173`，按风险从低到高逐批用**授权测试小号**验收（每批完成后在终端 C 执行零泄露扫描 `.\scripts\ops\start-isolated-uat.ps1 -Action leak-scan`，必须全部输出 `0`）：

1. **优先项 1（CDN 两段式抓取验真）**：微信扫码入库测试小号 → 执行 `role_sync` → 执行 `daily_routine` **B1 全关只读模板**（见 `docs/09` §3.3），确认不再出现 `/data/{version}/config.json` 404，且零写命令。
2. **优先项 2（微信扫码原地续期验真）**：把测试小号加入 1 个分组、绑定 1 条暂停中的定时计划 → 在隔离库将该 Token 标为 `EXPIRED`（或在遇到真实 `200760`/`_sys/fatal` 后）→ 在 `/tokens` 点击「微信扫码续期」完成扫码 → 验证原 `tokenId` 不变、分组与计划绑定不丢、可直接提交批量任务。
3. **优先项 3（Webhook 告警闭环验真）**：在 `/settings` 新增测试 Webhook 端点（确认列表仅显示主机与尾号），触发一次失败测试 Run，确认收到脱敏告警且正文无明文 `tokenId`/账号名/凭据。
4. **批次 B2（免费日常/领奖）**：逐项单勾 `game_sign_in`、`club_sign_in`、`claim_mail`、`collection_free`、`legacy_claim`、`bottle_collect`、`bottle_reset`、`study_quiz`（先关闭 `claimRewards`）、`peach_claim`、`xuanwu_blessing`。
5. **批次 B3（阵容切换与战斗）**：`climb_tower`、`climb_weird_tower`、`boss_tower`、`camp_challenge`、`push_levels`（火把关闭、最小次数），逐项核对 `finally` 阵容恢复与 `club_getinfo.siege` 字段。
6. **批次 B4（消耗型，须单独获准）**：小额度 `open_box`（1 个）、`batch_fish`（1 次）、`batch_recruit`（1 次）、`black_market_sync`、`redeem_codes` → 单独审批后再测购买/升星/申请俱乐部/赠送残卷。

---

## 3. 脱敏老用户快照迁移预演步骤（P1-3）

1. 在隔离 UAT 环境中登录并获取 Access Token：
   ```powershell
   $base = 'http://127.0.0.1:8080'
   $csrf = Invoke-RestMethod -Uri "$base/api/v1/auth/csrf" -SessionVariable s
   $xsrf = ($s.Cookies.GetCookies([uri]$base) | Where-Object Name -eq 'XSRF-TOKEN').Value
   $login = Invoke-RestMethod -Method Post -Uri "$base/api/v1/auth/login" -WebSession $s `
     -Headers @{'X-XSRF-TOKEN' = $xsrf} -ContentType 'application/json' `
     -Body '{"username":"admin","password":"Admin123456"}'
   $env:XYZW_ACCESS_TOKEN = $login.data.accessToken
   ```
2. **先交互预览且输入 `N`（验证零写入、核对转换率与挂起原因）**：
   ```powershell
   node scripts/migration/bin/migrate.mjs --snapshot <离线脱敏快照路径.json> `
     --base-url http://127.0.0.1:8080 --out $env:TEMP\uat-migration-preview.json
   # 提示确认时输入 N（退出码应为 3，库中零写入）
   ```
3. **对账通过后再确认导入隔离库**：
   - 验证新建的定时计划全部为 `PAUSED`（`startPaused: true`）；
   - 验证对账不变量：`old == migrated + skipped + failed`、`secretScan.leaks == 0`；
   - 验证已下线动作（足球竞猜、逐鹿盐山、月赛助威）整条挂起 `retired_action`，无半条写入；
   - 绝不将明文快照放入仓库或共享目录。

---

## 4. G8 验收与灰度上线门禁

完成第 2、3 节并留存证据后，按 `docs/09` §6.2 生成 `docs/api/G8-VERIFICATION.md`：
- 保持 `XYZW_WORKER_REPLICAS=1` 进入 **Stage 0（24h 内部号观察）**；
- 完成双 Worker 互斥实测后，再按 `docs/ops/CANARY-AND-ROLLBACK.md` 推进 Stage 1（10%）→ Stage 2（50%）→ Stage 3（100%）。
