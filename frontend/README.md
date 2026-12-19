# xyzw-helper-v2 前端开发手册

本目录是 `xyzw-helper-v2` 的 React 前端。技术栈为 React 19、TypeScript、Vite、Ant Design 6、TanStack Query、Zustand 与 Tailwind CSS；生产构建由 Nginx 同源托管，并通过 `/api/v1/` 反代后端。

## 1. 环境要求

- Node.js 24 LTS
- pnpm 10（仓库 CI 使用 `pnpm/action-setup` 的 `10` 与 `frontend/pnpm-lock.yaml`）
- 首次安装依赖：

```powershell
pnpm install --frozen-lockfile
```

## 2. 常用命令

在 `frontend/` 目录执行：

```powershell
pnpm dev                 # 启动 Vite 开发服务，默认 http://localhost:5173
pnpm lint                # oxlint
pnpm typecheck           # tsc -b
pnpm test                # Vitest 单测（run）
pnpm test:watch          # Vitest watch
pnpm build               # tsc -b && vite build
pnpm test:e2e            # Playwright E2E
pnpm generate:api        # 从 docs/api/openapi-v1.json 生成 src/types/api.gen.ts
pnpm preview             # 预览生产构建
```

G7 基线（`97e7421`）的实际验收口径为：`pnpm lint` 0 warnings/0 errors，`pnpm typecheck` 通过，`pnpm test` 当前 11 个文件 `49/49`，`pnpm build` 通过，`pnpm exec playwright test --repeat-each=3` 当前 6 个用例三轮 `18/18`。Phase 8 会增加 P8 用例，届时以实际运行结果更新文档，不预先写通过。

## 3. 本地联调与 Vite 代理

- Vite 开发服务器端口 `5173`。
- `vite.config.ts` 将 `/api` 代理到 `http://localhost:8080`；本地后端需以 local profile 启动并启用 Worker（`XYZW_WORKER_ENABLED=true`）。
- 浏览器始终访问 `http://localhost:5173`，不要直接打开后端 `8080` 的前端路径。
- 本地种子管理员（仅 `local`/`test` profile）为 `admin` / `Admin123456`，首次登录后改密；生产不会自动创建该账号。

## 4. 目录职责

| 路径 | 职责 |
|---|---|
| `src/app/` | 路由、Provider、QueryClient 配置 |
| `src/api/` | 后端 API 客户端与查询键；类型优先从 `src/types/api.gen.ts` 复用 |
| `src/components/` | 布局、路由守卫、状态标签与通用组件 |
| `src/pages/auth/`、`pages/dashboard/`、`pages/tokens/`、`pages/tasks/`、`pages/admin/`、`pages/settings/` | 业务页面：登录、工作台、Token 保险箱/微信扫码、模板/计划/Run/日志、管理端审计与会话管控、个人设置 |
| `src/stores/` | Auth/UI 等 Zustand 状态；Access Token 只存内存 |
| `src/utils/` | 请求、格式化、日志缓冲/筛选/SSE、任务模板表单与预设工具 |
| `src/types/api.gen.ts` | 由 OpenAPI 生成的类型，禁止手改 |
| `e2e/` | Playwright 端到端场景 |
| `scripts/generate-api-types.mjs` | 固定版本生成 API 类型的脚本，不应改成手工复制类型 |

## 5. OpenAPI 与类型同步

`pnpm generate:api` 会读取仓库根的 `docs/api/openapi-v1.json`，在临时目录固定使用 `typescript@5.9.3` 与 `openapi-typescript@7.13.0` 生成 `src/types/api.gen.ts`。后端改动 REST 接口时按以下顺序执行：

1. 启动 local 后端并完成认证，重新导出 `GET /v3/api-docs` 到 `docs/api/openapi-v1.json`；
2. 在 `frontend/` 执行 `pnpm generate:api`；
3. 检查并一起提交 `docs/api/openapi-v1.json` 与 `frontend/src/types/api.gen.ts` 的 diff；
4. 运行 `pnpm lint && pnpm typecheck && pnpm test && pnpm build`。

只改文档或前端内部实现时不要无意义重生成 OpenAPI；如果新增接口（包括 P8 的可选 Token 探活），必须同步契约和类型。

## 6. 安全红线（前端硬约束）

- **Token 唯一获取入口是微信扫码**：不得新增手动粘贴 Token、URL 导入、手机号验证码、BIN 文件导入或 `/api/hortor-ucenter` 入口；`WechatQrModal` 是唯一扫码 UI，P8 原地续期复用该弹窗并携带 `targetTokenId`。
- **Access Token 不持久化**：只放内存与请求头；不得写入 `localStorage`、`sessionStorage`、Cookie、URL 查询参数、日志或控制台。
- **Refresh Token 只由服务端 HttpOnly Cookie 管理**：前端不得读取或保存其明文。
- **凭据零泄露**：Token 列表只显示掩码；`reveal` 响应不得进入 Query 缓存，只在局部组件内存短暂持有并在关闭/卸载后清空；不得把完整响应、`wxCode`、`combUser`、`?p=` 写到页面、埋点或日志。
- **不绕过服务端状态**：计划时区/未来触发时间、Token 状态、Run `UNKNOWN` 与 `EXPIRED` 均以 API 为准；`UNKNOWN` 不提供“自动重试写命令”的一键入口。
- **筛选不重连 SSE**：Run 日志的级别/关键词/账号筛选只在客户端内存日志上进行，不因筛选新建 SSE 连接，不丢失 `Last-Event-ID`/`seq` 补齐语义。
- **不提前展示未实现能力**：Phase 8 控件只有在后端契约与测试完成后才上线；未完成的页面不得假装可用。

## 7. 验证清单

提交前端改动前至少执行：

```powershell
pnpm lint
pnpm typecheck
pnpm test
pnpm build
```

涉及页面交互或 SSR/路由行为时再执行 Playwright；涉及真实游戏页面时，按 `docs/ops/LIVE-GAME-DEBUG-GUIDE.md` 使用 Kettu 浏览器核验并确认 Console 0 报错。所有命令实际执行后再在记录中写通过，禁止把未运行命令写成通过。