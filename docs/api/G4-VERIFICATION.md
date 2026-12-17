# G4 验收记录：Phase 4 控制面与微信扫码收口

日期：2026-12-17

结论：**G4 通过**（基于后端全量集成测试、前端四件套、迁移工具单测与 Playwright 主流程 E2E；边界见 §5）。

## 1. 自动化门禁结果

| 门禁 | 命令 | 结果 |
|---|---|---|
| 后端全量 | `backend> .\mvnw.cmd clean verify -B -ntp` | `BUILD SUCCESS`；23 个测试类 **150/150** 通过，0 failures / 0 errors；JAR 重打包成功 |
| 前端 lint | `frontend> pnpm lint` | 0 warnings / 0 errors |
| 前端 typecheck | `frontend> pnpm typecheck` | 通过 |
| 前端单测 | `frontend> pnpm test` | 7 个测试文件 **32/32** 通过 |
| 前端构建 | `frontend> pnpm build` | 构建成功；保留既有 chunk 体积与 `INEFFECTIVE_DYNAMIC_IMPORT` 非阻断提示 |
| 主流程 E2E | `frontend> pnpm exec playwright test --repeat-each=3` | **15/15** 通过（5 个用例 × 3 轮，1.9 min） |
| 迁移工具 | `scripts/migration> node --test` | **3/3** 通过 |

后端 150 个用例中包含 Phase 4 微信扫码收口新增/加固用例：

- `WechatProtocolCodecTest`：4/4，黄金样本逐字节对拍；
- `WechatQrApiIntegrationTest`：3/3，归属隔离、过期、重导与审计无明文；
- `HttpWechatGameGatewayTest`：3/3，真实 `HttpServer` 回归 Spring Framework 7.1 压缩协商与无 charset 中文响应解码。

## 2. G4 主流程 E2E 覆盖

新增 `frontend/e2e/g4-main-flow.e2e.ts`，使用状态化 API Mock 按真实调用顺序串起控制面主链路：

| 步骤 | 验证内容 |
|---|---|
| 登录与刷新恢复 | 未登录启动进入 `/login`；登录成功后进入控制台；刷新页面仅通过 Refresh Cookie 恢复会话，受保护请求携带恢复后的内存 Access Token |
| 双主题切换 | 刷新后切换到深色主题并贯穿 Token、任务、设置、审计页；登出前切回浅色，确认双向切换生效 |
| 微信扫码入库 | 从概览进入 Token 保险箱并自动打开扫码弹窗；轮询进入 `CONFIRMED`，解析两个角色并确认加密入库 |
| 分组、软删、受限查看 | 新建分组并绑定角色；软删第二个角色；受限查看明文后关闭弹窗即从页面内存清除 |
| 模板、计划与 Run | 创建任务模板；创建定时计划并按分组快捷勾选目标 Token；手动触发 Run 进入详情并加载步骤与日志 |
| 改密与云同步 | 改密后会话保持可用，后续请求使用轮换后的内存 Token；`userPreferences` 首次写入触发 409，基于服务端 v3 重试覆盖成功 |
| 管理员审计 | 查看 `TOKEN_IMPORT`、`TOKEN_REVEAL` 审计记录并展开脱敏 detail |
| 登出 | 用户菜单退出登录回到 `/login`，再次刷新仍保持未登录 |
| 持久化红线 | 登录/恢复/改密 Token、密码与游戏明文均不出现在 `localStorage`、`sessionStorage`、IndexedDB |

既有 E2E 同时保留并重复 3 轮通过：

- `cross-tab-refresh.e2e.ts`：双页签并发 401 只触发一次 refresh；
- `tokens-wechat-qr.e2e.ts`：主布局、深色主题、扫码导入/分组/揭示/删除；
- `tasks-settings-admin.e2e.ts`：模板冲突、计划触发、Run 日志增量/取消、云同步 409/重置、审计过滤、踢人。

## 3. 安全红线与微信扫码加固

- 游戏 Token 唯一获取途径仍为微信扫码登录（D7）；浏览器不接触 `combUser` 与游戏明文凭据。
- 列表与审计响应仅含掩码摘要；`reveal` 明文仅在弹窗局部内存存在，关闭即清空，并写强制审计。
- `HttpWechatGameGateway` 关闭 Spring `JdkClientHttpRequestFactory` 的自动压缩协商，避免微信返回 `Content-Encoding: deflate` 但实际为 gzip 流导致 `ZipException`。
- 微信文本响应按响应头 charset 优先解码；缺少 charset 时严格 UTF-8 解码，失败回退 GB18030，避免中文昵称乱码。
- 前端扫码 create/poll/confirm 分别放宽超时，轮询成功后清除旧错误提示，超时期间显示自动重试提示。

## 4. T7 GameFrame 兼容岛决策

按 `docs/adr/0005-gameframe-island-deferral.md` 执行：Phase 4 不迁入 `public/game/**`，不新增 `/game` 路由、菜单或占位页；保留 D2 兼容岛方向，待 Phase 5 Java `game-protocol` 与 Worker 就绪后再评估一次性短时效游玩凭据与 iframe 隔离边界。

## 5. 边界与遗留

- Playwright 主流程使用状态化 Mock 验证前端控制面；真实 PostgreSQL/Redis/微信上游链路由后端集成测试与真实 HTTP 栈单测覆盖，未执行“浏览器 + 真实后端 + 真实微信扫码”的端到端联调。
- 深色主题切换已在 Token 保险箱 E2E 与 G4 主流程中验证（后者在深色主题下遍历 Token、任务、设置、审计页并切回浅色）；本阶段未引入截图型视觉回归。
- `pnpm build` 保留既有大 chunk 与 `INEFFECTIVE_DYNAMIC_IMPORT` 提示，不影响产物生成与 G4 通过。
- SSE `GET /api/v1/task-runs/{id}/events` 仍为 Phase 5 骨架；实时游戏功能与 GameFrame 兼容岛不在本阶段范围。
- 迁移工具真实后端联调沿用 G3 边界记录；本次仅重跑假后端单测（3/3）。

## 复现

```powershell
# 后端全量
cd backend; .\mvnw.cmd clean verify -B -ntp

# 前端四件套与重复 E2E
cd ..\frontend; pnpm lint; pnpm typecheck; pnpm test; pnpm build
pnpm exec playwright test --repeat-each=3

# 迁移工具单测
cd ..\scripts\migration; node --test
```