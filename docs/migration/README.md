# 旧浏览器数据迁移（T9）

工具位置：`scripts/migration/`（纯 Node 24 ESM，无第三方依赖）。

## 批量日常旧计划

先使用包含 V10 和 `startPaused` 接口的新后端。导入前按服务端时区预览执行顺序、参数和未来三次时间；一次旧计划只生成一个有序的 `batch_daily` 模板及一个暂停中的计划。保留旧启用状态用于对账，确认当天进度并停用旧计划后，再在新版手动启用。

旧计划 ID 和版本共同确定导入标识。重复导入跳过，对应的动作、参数或目标冲突时留待人工检查。未知功能、缺少必要参数、账号无法映射、购买赠送等需人工确认的操作均不自动激活。不可安全转换的组合整条挂起。只支持已核实的每日固定时间和数字 Cron 表达式，预览时间用 UTC 输出，时区另列。仅批量模式不会运行任何计划。

已取消的足球竞猜、逐鹿盐山竞猜与月赛助威会返回 `retired_action`，包含这些动作的整个计划会跳过。当前范围见[新版开发交接手册](../12-ENGINEERING-HANDOFF.md)。

## 输入快照（canonical）

```json
{
  "version": 1,
  "tokens": [
    { "id": "旧 token id", "name": "显示名/账号名", "token": "游戏凭证明文", "platform": "wechat?" }
  ],
  "templates": [
    { "id": "旧模板 id", "name": "模板名", "kind": "任务类型", "config": {} }
  ],
  "scheduledTasks": [
    {
      "id": "旧任务 id", "name": "任务名",
      "cronExpr": "0 0 12 * * *",
      "selectedTokens": ["旧 token id"],
      "selectedTasks": ["任务类型"],
      "enabled": false
    }
  ],
  "userStorage": [
    { "key": "theme", "value": "{\"mode\":\"dark\"}" }
  ],
  "logs": [ { "id": "旧日志 id", "summary": true } ]
}
```

兼容原始 `xyzw-helper` 导出：顶层可提供 `localStorage`（支持原版 `storage.snapshot()` 平铺键值对）与 `indexedDB`（数组或 `{records: []}`），
优先识别原版真实键名：
- Token：`gameTokens`（兼容 `tokens`/`xyzw_tokens`/`tokenData`）
- 模板：`task-templates`（兼容 `templates`/`taskTemplates`）
- 计划任务：`scheduledTasks`（兼容 `scheduled_tasks`/`xyzw_scheduled_tasks`）
- Token 分组：`tokenGroups`
- 用户设置：显式 `userStorage`/`user_storage`/`xyzw_storage`，或当上述键不存在时自动提取 `localStorage` 顶层平铺设置键（自动跳过敏感键与 `NEVER_SYNC` 本机键）
- 日志：`logs`/`taskLogs`

## 字段映射与清洗

| 旧数据 | 新 API / 目标 | 规则 |
|---|---|---|
| `TokenData.token` | `POST /game-tokens/import/confirm` 的 `credential` | 必填；长度 1~2048；仅内存与请求体，不上报 `server/wsUrl/remark/importMethod/sourceUrl/upgraded*` |
| `TokenData.name` | `accountName` | trim 后必填，≤128；为空跳过 `missing_name` |
| `TokenData.platform`（新增可选） | `platform` | trim，缺省 `wechat`（对齐 D7），≤32；超长跳过 |
| `TokenData.id` | 迁移对账 `oldId` | 用于映射 `selectedTokens` 与 `tokenGroups.tokenIds` |
| `tokenGroups` | `POST /game-tokens/groups` + `/members` | 按 `name`（≤64）创建或复用分组，并将已导入的 `tokenIds` 映射为新 UUID 绑定成员 |
| `template.name/kind/config` | `POST /task-templates` | name ≤128、kind ≤32，重复 `(name,kind)` 跳过并复用已有 id |
| `scheduledTasks.cronExpr`（兼容 `cron_expression`） | `scheduled_tasks.cron` | 必填，trim；合法性由后端校验，失败计入 failed |
| `scheduledTasks.selectedTokens[]` | `targetTokenIds[]` | 逐一映射到本次导入的新 token id；任一未映射则整条跳过 `unmapped_target` |
| `scheduledTasks.selectedTasks[]` | 拆分计划任务 | 每个任务类型生成一条新计划；按 kind 复用已有模板或自动创建 `legacy:<kind>` |
| `enabled: false` | `POST /scheduled-tasks/{id}/pause` | 创建后置为 PAUSED |
| `userStorage.key` | `PUT /user-storage/{key}` | 格式 `[A-Za-z0-9_.:-]{1,128}`；含 `token/password/secret/credential` 或 `apiKey/registeredUsers/user/userId` 跳过 `sensitive_key`；原版 `NEVER_SYNC` 本机键跳过 `local_only_key` |
| `userStorage.value` | `value` | 字符串先尝试 `JSON.parse`，失败按 JSON 字符串迁移；以 `If-Match: 0` 创建，409 记 `already_exists` |
| `logs` | 不迁移 | 目标 `task_logs` 必须挂在 Run 下；报告仅记录 old/skipped 数量与原因 `not_migrated_requires_run_context` |

### 原版 33 个 `localStorage` 键映射清单（对照 `xyzw-helper/architecture.contract.json`）

| 分类 | 旧键名 | 处理策略 |
|---|---|---|
| **结构化领域迁入专用表** | `gameTokens` | 迁入 `game_tokens`（AES-256-GCM 加密） |
| | `tokenGroups` | 迁入 `token_groups` + `token_group_members` |
| | `task-templates` | 迁入 `task_templates` |
| | `scheduledTasks` | 拆分为 `scheduled_tasks` + `scheduled_task_targets` |
| | `gameRoles` | 由 Phase 4 扫码重新拉取或按需在角色页维护（不入 `user_storage`） |
| **敏感 / 旧鉴权键（禁止上云）** | `token`、`userToken`、`apiKey`、`registeredUsers`、`user`、`userId`（及含 `token` 子串的旧 UI 键 `tokenViewMode`、`tokenSortConfig`） | 本地跳过 `sensitive_key`，值纳入密钥扫描零泄露集合；Phase 4 前端 UI 偏好统一改存于 `userPreferences`（避开敏感子串规则） |
| **本机进程 / 运行时键（`NEVER_SYNC`）** | `activeConnections`、`bin_file_list`、`current_bin_id`、`selectedTokenId`、`selectedRole`、`selectedRoleInfo`、`test`、`xyzw_chat_msg_list`、`bin_data_*`、`ws_connection_*`、`daily-settings:*`、`multi-game:*`、`__storageLastWriteAt` | 本地跳过 `local_only_key`（后端 `UserStorageService` 同步拒绝） |
| **业务偏好与展示配置（迁入 `user_storage`）** | `batchSettings`、`theme`、`userPreferences`、`changelogs`、`last_read_changelog_version`、`changelog_subscribed`、`club_battle_records_style`、`club_month_battle_records_style`、`club_warrank_style`、`peach_battle_records_style`、`peach_info_style`、`ws_debug_level`、`ws_debug_verbose` | 经 `PUT /api/v1/user-storage/{key}`（`If-Match: 0`）迁入用户云存储 |

## 执行

```powershell
$env:XYZW_ACCESS_TOKEN = '<登录后的 Access Token>'
node scripts/migration/bin/migrate.mjs --snapshot old-browser-export.json `
  --base-url http://localhost:8080 --out migration-report.json
# 非交互/已确认：追加 --yes
# 预览确认后仅导入；默认抽样 3 条 reveal 对拍（--verify-samples N，上限 3）
```

流程：读取快照（不落盘副本）→ 归一化与校验 → 分批 `POST /game-tokens/import/preview` →
交互确认或 `--yes` → 分批 `confirm`（仅非重复条目）→ 模板/计划/存储迁移 →
reveal 抽样对拍（内存比较）→ 对账检查 → 报告密钥扫描 → 写报告。

## 对账报告

报告只包含：各类 old/imported/duplicate/skipped/failed 计数、模板 created/skipped/failed、
旧计划迁移结果与新 id、storage 键与结果、抽样对拍计数、`oldId/newId/maskedHint/reason`。
不包含凭据明文、access token、旧存储值或日志内容。

写盘前会把快照中出现过的全部 token 凭据与 access token 作为敏感集合扫描报告文本，命中即抛错不写盘。
对账不变量：`tokens.old == imported + duplicate + skipped + failed`，templates/scheduledTasks/userStorage 同理。

## 红线与退出码

- 不在任何 `console.*`、报告、临时文件中输出凭据；`Value` 不进入响应日志；错误只记录错误码。
- 拒绝确认（`--yes` 未给且交互输入 N / 非 TTY）时只执行过 preview，不改库，退出码 3。
- 失败计数 > 0 或抽样对拍不匹配/失败 → 退出码 1；成功 0；参数/环境缺失 2。
- Node 无字符串内存清零能力：通过不落盘、不打印、进程退出释放满足红线；运行期间凭据仅存在于进程内存。
