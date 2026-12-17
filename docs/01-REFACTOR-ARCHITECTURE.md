# xyzw-helper 前后端分离重构架构设计文档

| 项目 | 内容 |
|---|---|
| 文档版本 | v1.1（落地优化稿） |
| 编制日期 | 2026-12-15 |
| 旧基线仓库 | `qiaojianhui99-beep/xyzw-helper`（分支 `refactor/java-react-shadow`，提交 `4f198ff`，仅作只读对照与迁移来源） |
| 目标新仓库 | 独立新仓库（建议命名 `xyzw-helper-v2`，采用方案 A 彻底规避新旧目录冲突） |
| 目标架构 | Monorepo：React 19 SPA 控制台 + Spring Boot 4.2 模块化单体 + 独立任务 Worker + PostgreSQL + Redis |
| 目标读者 | 架构评审、前端、后端、测试、运维 |

> 本文以旧仓库当前代码与 `docs/PROJECT-OVERVIEW.md`、`AGENTS.md`、`backend/sql`、`services/api` 的实际状态为依据编写。旧仓库当前主线前端为 Vue 3，另有 Fastify 可选后端和一个处于演进中的 Java 服务；正文明确区分“现状”与“目标”，并区分 **MVP（最小可用版）** 与 **P2（后期增强项）**，便于个人或小团队渐进落地。

## 目录

- [0. 执行摘要](#0-执行摘要)
- [1. 现状分析与重构目标](#1-现状分析与重构目标)
- [2. 技术栈选型](#2-技术栈选型)
- [3. 系统架构规划](#3-系统架构规划)
  - [3.1 整体架构](#31-整体架构)
  - [3.2 后端分层设计](#32-后端分层设计)
  - [3.3 统一 API 规范](#33-统一-api-规范)
  - [3.4 跨域与 Cookie 策略](#34-跨域与-cookie-策略)
  - [3.5 双 Token 鉴权与安全退出设计](#35-双-token-鉴权与安全退出设计)
  - [3.6 核心业务重构要点](#36-核心业务重构要点)
- [4. 项目目录结构规划](#4-项目目录结构规划)
- [5. 分阶段重构实施路线图](#5-分阶段重构实施路线图)
  - [阶段门禁与非功能基线（SLO）](#阶段门禁与非功能基线slo)
- [附录 A：关键落地检查清单](#附录-a关键落地检查清单)
- [附录 B：版本与兼容性依据](#附录-b版本与兼容性依据)

---

## 0. 执行摘要

当前项目的核心价值是“游戏凭证管理 + 游戏协议会话 + 任务编排”，但身份、凭证、连接、任务、日志和云同步同时存在于浏览器、Node 后端和部分 Java 服务中。浏览器既是 UI，又是长时间任务的执行宿主；游戏 Token 以明文进入 `localStorage`/IndexedDB；所谓登录是本地模拟；可选后端使用共享 API Key，云端存储还是全局单用户。这些因素决定了重构的重点不是“把 Vue 换成 React”，而是重新划定数据所有权与执行边界。

### 核心架构主线

1. **控制面统一到 Java API**：账号、会话、游戏凭证保险箱、任务配置、运行记录、云同步、审计全部经 `/api/v1` 访问，PostgreSQL 是业务数据的最终事实源。
2. **执行面与页面生命周期解耦**：定时任务由 Java Worker 通过数据库队列领取并执行；浏览器关闭后任务仍可调度。游戏 BON 协议需要以黄金样本为准迁入 Java，并在 Phase 5 设置上线闸门。
3. **双 Token 与最小暴露**：Access Token 仅存前端内存，Refresh Token 只进 `HttpOnly` Cookie；Redis 管理刷新会话、轮换与 `authVersion`。游戏 Token 在服务端以 AEAD 信封加密保存，不下发到普通列表接口。
4. **兼容岛渐进迁移**：现有 `public/game/**` 游戏运行时依赖本地 Token 与 iframe，是第三方运行时边界。短期保留为隔离的兼容岛，通过短时效、最小权限的游玩凭据工作；服务端任务和普通管理功能先完成解耦，再评估 WebSocket 网关，避免一次性重写全部实时游戏逻辑。

### 落地策略（方案 A + MVP 优先）

- **仓库策略（方案 A）**：新建独立仓库 `xyzw-helper-v2`，将本文档迁入 `xyzw-helper-v2/docs/REFACTOR-ARCHITECTURE.md`，从零搭建干净的 `frontend/` 与 `backend/` 目录；旧仓库 `xyzw-helper` 保持原样作为只读对照和历史数据迁移来源，彻底避免与旧 Fastify `backend/` 和实验性 `services/api/` 产生目录与依赖冲突。
- **MVP 优先原则**：正文将高安全合规与重型运维能力标注为 **[P2]**（如 `jti`/`sid` 黑名单、Web Locks 跨标签页锁、`reveal` 15 分钟重认证、30 天注销冷静期、ArchUnit、Trivy/OWASP/gitleaks、WAL 归档等）。个人或小团队落地时，**Phase 1~4 优先跑通 MVP 主链路**，主流程稳定后再按需补齐 P2 增强项。

---

## 1. 现状分析与重构目标

### 1.1 旧仓库当前状态核查

| 维度 | 当前事实 |
|---|---|
| 前端 | `package.json` 为 `xyzw-token-manager@2.0.0`；Vue 3.5 + Vite 5.4 + Pinia + Vue Router + Naive UI + Arco Design + UnoCSS；语言为 JS/TS 混合 |
| 页面 | 架构契约记录 18 条路由、22 个视图文件；页面包括 Token 导入、控制台、单角色日常、批量日常、主线推关、实时盐场、游戏功能、单开/多开游戏等 |
| 浏览器存储 | 存储门面 `src/api/storage.js` 管理 33 个历史键；大对象走 IndexedDB；游戏 Token 以明文存在浏览器持久化层 |
| 游戏协议 | 浏览器直接通过 WebSocket 连游戏服；`src/utils/bonProtocol.js` 实现 BON 编解码与 `lx`/`x`/`xtm` 三种加密通道 |
| 游戏运行 | `/game`、`/multi-game` 使用 iframe 加载 `public/game/**` 的 Cocos 打包产物，页面通过本地存储桥接 Token |
| 可选后端 | `backend/` 为 Fastify 5 + PostgreSQL：Token、定时任务、日志、云存储；API 进程与 Worker 进程分离但共用镜像 |
| 实验性 Java 服务 | `services/api/` 已有 Spring Boot 3.5.16 + JDBC + Spring Security Resource Server + Flyway 的 Java API，实现用户、Token、存储、定时任务等接口；它已有 JWT 与刷新 Cookie，但会话仍存 PostgreSQL，尚未使用 MyBatis-Flex 与 Redis，生命周期和撤销语义与本文目标不同 |
| 测试与契约 | Node 侧以 `node --test`、架构契约 `architecture.contract.json`、协议对拍与 E2E 为主；Java 服务使用 JUnit 5 + Testcontainers |
| 部署 | Cloudflare Pages、Docker、Nginx、Agents 等多套形态并存；数据库与静态站点主要落在 `deploy/` |

**关键判断**：旧仓库同时存在浏览器执行面、Node 后端和实验性 Java 后端。采用**方案 A 新建独立仓库**，明确以 Java 服务作为唯一目标后端；旧 `services/api` 中成熟的领域边界、基础表结构与测试骨架按 Phase 0 清单选择性复用，旧 Fastify 服务仅作对照基准。

### 1.2 当前功能模块

| 业务域 | 当前实现入口 | 核心能力 | 主要数据 |
|---|---|---|---|
| 账号与会话 | `src/stores/auth.js`；可选后端 API Key | 本地模拟注册/登录、兼容旧登录页 | 浏览器 `token`、`user`、`registeredUsers` |
| 游戏 Token 管理 | `tokenStore.ts`、`localTokenManager.js`、`tokenDb.js`、`views/TokenImport/**` | 手动、URL、微信扫码、手机号验证码、BIN 文件导入；选择、分组、备份、过期升级 | `TokenData`、Token 分组、IndexedDB 大对象 |
| 游戏身份与协议 | `utils/bonProtocol.js`、`xyzwWebSocket.js`、`wsAgent.js`、`utils/gameCommands.js` | Token 解析、角色信息、100+ 命令、心跳、重连、发送队列 | Token、角色信息、连接状态、游戏数据 |
| 单角色任务 | `utils/dailyTaskRunner.js`、`dailyTaskState.js`、各 `*Runner.js` | 日常步骤、状态与锁、活动窗口判断 | 任务配置、步骤状态、日志 |
| 批量托管 | `utils/batch/**` | 账号选择、模板、连接池、cron、重试、批量日志 | 批量设置、任务模板、任务队列、日志 |
| 游戏运行与 iframe | `views/GamePlayer.vue`、`views/GameMultiPlayer.vue`、`public/game/**` | 单开/多开游戏页面、本地存储桥接 | 本地 Token、会话 scoped 键 |
| 专项玩法 | `components/**`、`utils/batch/tasks*`、`legionWarStore.js`、`utils/apexRules.js` 等 | 盐场/军团战、爬塔、黑市、钓鱼、营地挑战、Apex、玄武祝福等 | 游戏响应、前端派生状态 |
| 云同步与设置 | `src/api/storage.js`、`storageSync.js`、可选 `/api/storage` | 浏览器键值云镜像、防抖写穿、跨设备同步 | `user_storage`（当前为全局单用户） |
| 定时任务与日志 | `backend/src/api/routes/tasks.js`、`worker/**`；Java `TaskController` | 任务 CRUD、cron 注册、立即运行、执行日志 | `cron_tasks`、`task_logs`、运行记录 |
| 运维与诊断 | `leader` 日志、`WebSocketTester`、`MessageTester` | 日志查看、连接与报文调试 | 运行日志、调试配置 |

### 1.3 当前数据流

```mermaid
flowchart LR
    U[用户] --> V[Vue 页面 / 组件]
    V --> S[Pinia Store 与事件插件]
    S --> T[Token 生命周期与角色选择]
    S --> Q[批量连接队列 / 任务 Runner]
    T --> L[(localStorage / IndexedDB)]
    Q --> W[XyzwWebSocketClient]
    W --> P[BON 编解码与加密]
    P <-->|WebSocket| G[游戏服务器]
    V --> F[iframe 游戏运行时]
    F --> L
    F <-->|WebSocket| G
    S -. 可选 .-> A[Fastify / API]
    A --> D[(PostgreSQL)]
    A --> WK[Node Worker]
    WK --> G
```

### 1.4 当前核心数据结构

以下字段按旧代码基线整理，作为迁移输入，不代表目标表结构。

```typescript
interface TokenData {
  id: string;
  name: string;
  token: string;                 // 当前为可直接使用的游戏凭证
  wsUrl: string | null;
  server: string;
  remark?: string;
  importMethod?: "manual" | "bin" | "url" | "wxQrcode" | "mobile" | "wxForceLogout";
  sourceUrl?: string;
  upgradedToPermanent?: boolean;
  upgradedAt?: string;
  updatedAt?: string;
}

interface ScheduledTask {
  id: string;
  name: string;
  cronExpr: string;              // 新字段；兼容旧字段 cron_expression
  selectedTokens: string[];
  selectedTasks: string[];
  enabled: boolean;
  lastRunAt?: string;
  createdAt: string;
}

interface TaskLog {
  id: string;
  taskId?: string;
  tokenName?: string;
  taskType: string;
  status: "success" | "error" | "skipped";
  message?: string;
  durationMs?: number;
  createdAt: string;
}

interface UserStorageEntry {
  value: string;
  updatedAt: string;
}
```

### 1.5 现有架构痛点

| 优先级 | 问题 | 影响 |
|---|---|---|
| P0 | 游戏 Token 明文进入 localStorage、IndexedDB，并经多个 API 返回 | 任意 XSS、浏览器扩展、共享设备都可能取得长期游戏凭证 |
| P0 | 前端登录是本地模拟，后端仅共享 API Key | 缺少真实用户隔离、会话撤销、审计与最小权限 |
| P0 | 云存储表按全局 key 保存，不区分用户 | 多用户使用会发生读写覆盖 |
| P0 | 长时间任务依赖浏览器页面存活，Node Worker 与浏览器任务各有一套执行语义 | 断网、休眠、关闭标签页会让任务中断 |
| P1 | 存在两份 BON 协议实现和 JS/TS 混合业务代码 | 协议漂移风险高；迁入 Java 需字节级回归基线 |
| P1 | 数据模型保留新旧两套列名、JSON 数组引用约束弱、查询与索引差；Token 删除后产生悬挂引用 | 数据一致性差，统计与维护成本高 |
| P1 | 定时任务与 API 共享进程，Worker 通过 advisory lock 保证单实例 | 难以水平扩容；调度、执行、接口故障互相拖累 |
| P1 | 前端 UI 同时使用 Naive UI、Arco、UnoCSS，Pinia/页面/协议逻辑耦合 | 组件与样式体系不统一 |
| P2 | 缺少统一的接口错误模型与可生成的类型契约 | 前端联调成本高，401/403/422 处理不一致 |

### 1.6 重构目标与非目标

| 目标 | 目标可验收的描述 |
|---|---|
| 职责解耦 | 浏览器只负责展示、交互、路由和局部状态；定时任务、凭证使用、权限判断在服务端完成 |
| 数据归属清晰 | 每条用户业务数据都有 user_id；所有普通查询都带所有者条件；PostgreSQL 是业务事实源 |
| 接口标准化 | REST + `/api/v1`；统一响应体；OpenAPI 3.1 可生成前端类型；错误码区分“重新登录”与“权限不足” |
| 鉴权可撤销 | 短效 Access Token + HttpOnly Refresh Cookie；刷新轮换；登出、改密、管理员踢人立即生效 |
| 凭证最小化 | 列表与日志不返回原始 Token；数据库只存 AEAD 密文；解密入口收敛到单个领域服务 |
| 可扩展 | 新任务类型只新增定义与执行器；新游戏动作沿用统一会话/队列；不修改调度器核心 |
| 可部署 | 前端、API、Worker、PostgreSQL、Redis 均可用 Docker Compose 一键拉起 |

**非目标**：不在本次重构中重写游戏规则或改变现有命令的语义。不先拆微服务，不引入 Kafka、Elasticsearch、独立认证中心。模块化单体 + 独立 Worker 足以支撑当前规模。不把游戏 iframe 的第三方运行时改写成 React；它作为边界被隔离和包装。不在同一期实现 SSR/SEO；管理控制台继续采用 SPA。

### 1.7 关键决策与待确认点

| 编号 | 决策项 | 本文推荐方案 | 待确认/触发条件 |
|---|---|---|---|
| D1 | 任务在哪里执行 | 最终由 Java Worker 执行；Phase 5 前浏览器批量任务保持可用 | Java BON 协议必须通过黄金报文对拍，未通过不得切换 |
| D2 | 游戏 iframe 的 Token 边界 | 保留为兼容岛；凭据只在 iframe 生命周期内驻留，不进入云同步 | 若要求完全由服务端代理，另立 WebSocket 网关 ADR |
| D3 | 辅助平台登录方式 | 用户名 + 密码；验证码、OAuth 作为后续扩展 | 游戏微信/手机号导入不等同于平台登录 |
| D4 | 历史浏览器数据迁移 | 登录后由前端一次性上传，服务端脱敏返回映射，用户确认后删除本地副本 | 需确认旧版并存期间的回滚窗口 |
| D5 | 多实例部署 | API 可水平扩展；Worker 用数据库队列 + 租约支持多实例 | 并发配额与单游戏服连接限制需运营确认 |
| D6 | iframe 网络层 | 短期不代理；保留直接连接 | 评估中转成本后以 Spike 结果决定 |
| D7 | 游戏 Token 获取方式 | **仅允许微信扫码登录获取**（舍弃手动粘贴、URL、手机号验证码、BIN 文件导入）；`platform` 统一为 `wechat` | 代理仅保留微信扫码与 Hortor 登录所需前缀（`/api/weixin`、`/api/hortor`，舍弃 `/api/hortor-ucenter`）；`scripts/migration/` 仅用于一次性历史存量迁移 |

## 2. 技术栈选型

> 版本建议基于 2026-12 稳定基线。生产环境以 lockfile 和 Spring Boot BOM 固定实际版本。

### 2.1 前端技术栈

| 技术领域 | 推荐方案 | 版本建议 | 选型理由与兼容说明 |
|---|---|---|---|
| 运行时与包管理 | Node.js 24 LTS + pnpm | Node 24.x；pnpm 10.19.x | 与现代前端工程化及 Monorepo 依赖管理匹配 |
| 核心框架 | React + React DOM | 19.3.x | 满足目标栈；不混用 Vue 运行时 |
| 构建工具 | Vite + @vitejs/plugin-react | Vite 8.4.x；插件 6.3.x | HMR 快、配置简洁 |
| 类型系统 | TypeScript 严格模式 | 7.0.x | 编译期捕获接口漂移；若生态插件滞后则按 2.3.0 降级 |
| UI 组件 | Ant Design + @ant-design/icons | antd 6.7.x；icons 6.3.x | antd 6 原生支持 React 19，无需 @ant-design/v5-patch-for-react-19；静态提示统一走 App.useApp() |
| 主题与样式 | ConfigProvider 主题 Token + Tailwind CSS + CSS Modules | Tailwind 4.3.x | AntD 管组件主题，Tailwind 管布局，CSS Modules 管局部样式；注意控制 Tailwind Preflight 避免覆盖 AntD 基础样式 |
| 客户端状态 | Zustand | 5.1.x | 仅存 accessToken、当前用户、UI 偏好；accessToken 禁止持久化 |
| 服务端状态 | TanStack Query + Axios | Query 5.108.x；Axios 1.22.x | Axios 负责拦截器与双 Token 刷新队列，Query 负责缓存与失效 |
| 路由 | React Router（包名 react-router） | 8.5.x | 使用 createBrowserRouter + 懒加载；v8 统一从 react-router 导入 |
| 表单与校验 | Ant Design Form；复杂表单可选 Zod | Zod 4.x（可选） | 简单表单直接用 AntD Form，最终以后端 Bean Validation 为准 |
| 接口类型 | OpenAPI 3.1 → openapi-typescript | 随契约同步生成 | 生成 src/types/api.gen.ts，禁止手改 |
| 代码规范 | ESLint Flat Config + Prettier | ESLint 10.x；Prettier 3.10.x | 零 warning 门禁 |
| 测试 | Vitest + React Testing Library + MSW + Playwright | 稳定版 | 单测验队列与 store，MSW 验 401 刷新，Playwright 验主流程 |

### 2.2 后端技术栈

| 技术领域 | 推荐方案 | 版本建议 | 选型理由与兼容说明 |
|---|---|---|---|
| JDK | Eclipse Temurin 21 LTS | 21.x | 满足目标栈；按需为外部游戏连接启用虚拟线程 |
| 应用框架 | Spring Boot | 4.2.x（起始 4.2.0） | 模块化单体；Spring Framework 7.1 / Spring Security 7.2 生态 |
| Web 层 | Spring MVC | 随 Boot BOM | 请求/响应型 API + SSE 日志流；不引入 WebFlux |
| 安全框架 | Spring Security + Nimbus JOSE（spring-security-oauth2-jose） | 随 Boot BOM（7.2.x） | 自定义 JwtAuthenticationFilter + NimbusJwtEncoder/Decoder；不再额外引入 jjwt |
| API 文档 | Knife4j Boot 4 Starter（Knife4j Next fork） | com.baizhukui:knife4j-openapi3-boot4-spring-boot-starter 5.9.5 | 保留 /doc.html 与全局 Bearer 调试。注意：Knife4j Next 的 groupId 为 com.baizhukui（原版 com.github.xiaoymin 无 Boot 4 starter）；其兼容矩阵 smoke test 实测至 Boot 4.1.3 + springdoc 3.1.1，Boot 4.2 未经官方验证，需 Phase 0 Spike 实测，不兼容时按 2.3.0 降级为官方 springdoc UI |
| ORM / SQL 映射 | MyBatis-Flex | mybatis-flex-spring-boot4-starter + mybatis-flex-processor 1.11.8 | SQL 可控、轻量；排除 MyBatis-Plus、PageHelper 等冲突依赖 |
| 数据库 | PostgreSQL | 17-alpine | jsonb、timestamptz、FOR UPDATE SKIP LOCKED 支撑任务队列 |
| 缓存与会话 | Redis + Spring Data Redis（Lettuce） | Redis 8.2.x | Refresh 会话、轮换、限流、authVersion 缓存、SSE 事件分发；开启 AOF |
| 数据迁移 | Flyway | spring-boot-starter-flyway | 所有表结构与索引走版本化 SQL，禁止自动建表 |
| 任务调度 | Spring Scheduling + 数据库任务队列 | 随 Boot BOM | 数据库是重试与幂等的唯一事实源 |
| 工具库 | Lombok + MapStruct；按需 Hutool | Lombok 1.18.x；MapStruct 1.6.x | Entity 用 Lombok，DTO/VO 转换用 MapStruct |
| 构建与测试 | Maven 3.9 + Wrapper；JUnit 5 + Testcontainers | 随 Boot BOM | 集成测试使用真实 PostgreSQL/Redis 容器 |

### 2.3 版本兼容性与避坑要点

#### 2.3.0 兼容性止损与降级兜底规则（Fallback）

本项目选用了多项最新大版本（Boot 4.2、MyBatis-Flex 1.11.8、Knife4j Next 5.9.x、Vite 8、TS 7）。Phase 0 兼容性验证设硬性时间盒：0.5～1 天。超时仍无法解决依赖冲突时，立即触发以下降级兜底，不阻塞主线开发：

1. Knife4j Next 报错（如 doc.html 白屏、NoSuchMethodError）→ 立刻移除 Knife4j，切回官方 springdoc-openapi-starter-webmvc-ui（Swagger UI），保证 OpenAPI 3.1 契约生成不受影响。
2. MyBatis-Flex 与 Boot 4.2 存在 mybatis-spring 冲突 → 明确将 Spring Boot 退回 4.0.x 或 4.1.x 稳定线，不手改底层自动装配。
3. 前端前沿大版本插件链断裂（如 TS 7 / ESLint 10 / Vite 8 某插件不兼容）→ 退回对应上一个稳定主版本并记录 ADR。

#### 2.3.1 Spring Boot 4.2 的构建与 API 变化

| Boot 3 习惯 | Boot 4.2 建议 | 说明 |
|---|---|---|
| spring-boot-starter-web | spring-boot-starter-webmvc | Boot 4 按技术模块拆分并重命名 starter |
| flyway-core 自动装配 | spring-boot-starter-flyway + flyway-database-postgresql | Flyway 变为显式 starter |
| @MockBean / @SpyBean | @MockitoBean / @MockitoSpyBean | Boot 4 测试 Mock 注解迁移 |
| Jackson 2（com.fasterxml.jackson.*） | Jackson 3（tools.jackson.*，注解仍主要来自 com.fasterxml.jackson.annotation） | 禁止在业务代码中混用 Jackson 2 与 3 |
| Spring Security 旧式链式写法 | SecurityFilterChain + Lambda DSL | Boot 4 / Security 7 移除旧式写法 |

#### 2.3.2 MyBatis-Flex 与 Spring Boot 4.2

```xml
<properties>
  <java.version>21</java.version>
  <mybatis-flex.version>1.11.8</mybatis-flex.version>
</properties>

<dependency>
  <groupId>com.mybatis-flex</groupId>
  <artifactId>mybatis-flex-spring-boot4-starter</artifactId>
  <version>${mybatis-flex.version}</version>
</dependency>
<dependency>
  <groupId>com.mybatis-flex</groupId>
  <artifactId>mybatis-flex-processor</artifactId>
  <version>${mybatis-flex.version}</version>
  <scope>provided</scope>
</dependency>
<dependency>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-jdbc</artifactId>
</dependency>
```

避坑点：

- 必须选 `mybatis-flex-spring-boot4-starter`，并显式引入 `spring-boot-starter-jdbc`。严禁同时引入 MyBatis-Plus、mybatis-spring-boot-starter 或 PageHelper。
- APT 顺序建议：Lombok → lombok-mapstruct-binding → MapStruct → MyBatis-Flex Processor。
- 不要用 Entity 做 API 返回：Controller 只接 DTO、只返 VO。
- model.entity 禁止使用 Java record：MyBatis-Flex 反射映射依赖无参构造与 setter，Entity 统一使用普通 Class + Lombok @Data；Java record 仅用于 model.dto 和 model.vo。

#### 2.3.3 Knife4j、JWT 与 Redis 要点

- Knife4j：生产环境通过 `XYZW_API_DOCS_ENABLED=false` 关闭文档入口，Nginx 层对 `/doc.html` 与 `/v3/api-docs` 返回 404。
- JWT：使用 NimbusJwtEncoder/Decoder + HS256（密钥至少 32 字节，环境变量注入）；Access Token Claims 仅包含 `sub、sid、jti、roles、av、iss、aud、iat、exp`，严禁放入游戏 Token 或敏感信息。
- Redis：统一使用 StringRedisTemplate；Refresh Token 仅存 SHA-256 哈希；`maxmemory-policy` 设为 `noeviction`；Refresh 轮换必须使用 Lua 脚本保证原子性。

### 2.4 部署与运维技术栈

- 同源部署（默认）：Nginx 托管前端静态文件，并将 `/api/v1/**` 反代至 `api:8080`，使 Refresh Cookie 处于同源环境，无需 SameSite=None。
- API 与 Worker 分离：共用后端镜像，通过 `SPRING_PROFILES_ACTIVE=prod,api` 与 `prod,worker` 区分；Worker 设置 `SPRING_FLYWAY_ENABLED=false`，仅由 API 启动时执行 Flyway。
- 持久化：PostgreSQL 挂载独立数据卷，Redis 开启 `appendonly yes` 与 `appendfsync everysec`。
- Nginx SSE：对 `/api/` 配置 `proxy_buffering off` 与 `proxy_read_timeout 3600s`。

## 3. 系统架构规划

### 3.1 整体架构

```mermaid
flowchart TB
    subgraph Client["前端层（Browser）"]
        SPA["React 19 SPA<br/>Router · TanStack Query · Zustand"]
        REQ["Axios<br/>单飞刷新 · 请求队列"]
        ISLAND["兼容岛<br/>public/game iframe"]
    end

    subgraph Edge["接入层"]
        NGINX["Nginx<br/>TLS · 静态资源 · /api/v1（含 SSE）"]
    end

    subgraph App["后端应用层"]
        API["Spring Boot API<br/>Security · Controller · Service"]
        WORKER["Java Worker<br/>Scheduler · Executor · Game Session"]
        PROTO["游戏协议模块<br/>BON 编解码 · 命令注册表 · 会话管理"]
    end

    subgraph Data["数据与状态层"]
        PG[("PostgreSQL 17<br/>业务数据事实源")]
        REDIS[("Redis 8<br/>刷新会话 · 限流 · 事件")]
    end

    GS[("游戏服务器<br/>WebSocket")]

    SPA --> REQ
    REQ -->|"HTTPS /api/v1"| NGINX
    NGINX --> API
    API -->|"业务数据 / 任务 Run 写入"| PG
    API --> REDIS
    WORKER -->|"SKIP LOCKED 领取/回写"| PG
    WORKER --> PROTO
    PROTO <-->|"WSS / BON 二进制帧"| GS
    WORKER -->|"发布日志事件"| REDIS
    API -->|"SSE 订阅"| REDIS
    ISLAND -. "兼容模式：短期凭据直连" .-> GS
    SPA -. "启动 iframe" .-> ISLAND
```

### 3.2 后端分层设计

| 层 | 职责 | 禁止事项 |
|---|---|---|
| controller | 路由、参数校验、读取 LoginUser、调用 Service、返回 VO；OpenAPI 注解 | 不写 SQL、不操作 Mapper、不承载事务、不返回 Entity |
| service | 业务规则、事务边界、资源归属校验（id + user_id）、编排领域组件 | 不读取 Servlet 对象、不打印敏感字段 |
| mapper | MyBatis-Flex Mapper、QueryWrapper、必要 XML SQL | 不做业务判断、不拼接用户输入 |
| model.entity | 表映射（普通 Class + Lombok @Data） | 不使用 record、不直接序列化返回前端 |
| model.dto / vo | 请求入参（Java record + Bean Validation）/ 响应模型 | 不接收前端传入的 userId 作为所有权依据；VO 严禁包含密文与原始 Token |
| security | JWT、刷新会话、过滤器、当前用户上下文 | 不承载游戏业务 |
| integration.game | 游戏协议、WebSocket 会话、命令注册表、重试分类 | 不绕过 TokenCipher |
| task | 任务定义、调度、Run 队列、Worker 执行 | 不用 Redis 做任务真相源 |

### 3.3 统一 API 规范

- 路径与版本：固定 `/api/v1`，资源用复数名词（`/game-tokens`、`/scheduled-tasks`、`/task-runs`），列表采用游标分页 `?limit=20&cursor=...`，时间统一 ISO-8601 UTC（timestamptz）。
- 统一响应体：

```json
{ "code": "OK", "message": "成功", "data": "...", "requestId": "req_..." }
```

- 错误码分级：401 细分为 `AUTH_ACCESS_EXPIRED`（触发前端刷新）、`AUTH_REFRESH_INVALID`、`AUTH_SESSION_REVOKED`、`AUTH_UNAUTHENTICATED`；403 返回 `AUTH_FORBIDDEN`（不触发刷新）。
- 全局异常：GlobalExceptionHandler（加 @Hidden）统一捕获业务与校验异常；Security 过滤链的 401/403 由 AuthEntryPoint 与 AccessDeniedHandler 输出同结构 JSON。

### 3.4 跨域与 Cookie 策略

- 同源部署：生产由 Nginx 反代，本地由 Vite `server.proxy['/api']` 代理，无需开启宽泛 CORS。
- Refresh Cookie：`Set-Cookie: xyzw_refresh=<sid>.<secret>; Path=/api/v1/auth; HttpOnly; Secure; SameSite=Lax; Max-Age=604800`（仅 local profile 关闭 Secure）。
- CSRF：`POST /api/v1/auth/**` 启用双提交 CSRF 校验（XSRF-TOKEN Cookie + X-XSRF-TOKEN 请求头）；其余业务接口使用 Authorization: Bearer，不依赖 Cookie 认证。

### 3.5 双 Token 鉴权与安全退出设计

**MVP 与 P2 分层落地说明**：

- MVP（Phase 2 必做）：短效 Access Token（10~15 分钟，存前端内存/Zustand）+ 长效 HttpOnly Refresh Cookie（7 天，Redis 托管）+ Lua 原子轮换 + 退出登录（删 Redis 会话 + 清 Cookie）+ 改密/管理员踢人（递增 authVersion 立即全端下线）+ 单标签页 Axios 刷新队列。
- P2（主流程稳定后增强）：jti/sid 毫秒级黑名单、Web Locks 跨标签页刷新锁、reveal 15 分钟近期重认证、30 天账号注销冷静期。

#### 3.5.1 Redis 数据模型

| Key | 类型 | TTL | 用途 | 阶段 |
|---|---|---|---|---|
| auth:rt:{sid} | Hash | 7 天 | userId、tokenHash（SHA-256）、status、createdAt、absoluteExpiresAt、generation | MVP |
| auth:user:sessions:{userId} | Set | 随会话 | 该用户活跃 sid 集合，用于改密/踢人批量清理 | MVP |
| auth:user:av:{userId} | String | 10 分钟 | auth_version 缓存（事实源在 PostgreSQL） | MVP |
| rate:login:{subject} | String | 1~15 分钟 | 登录失败限流 | MVP |
| auth:revoked:jti:{jti} | String | Access 剩余 TTL | 单 Token 毫秒级撤销黑名单 | P2 |
| auth:revoked:sid:{sid} | String | Access TTL | 会话级撤销黑名单 | P2 |

#### 3.5.2 无感刷新与安全退出流程

```mermaid
sequenceDiagram
    autonumber
    participant P as 页面/Query Client
    participant X as Axios 拦截器
    participant A as AuthController
    participant R as Redis
    participant API as 业务 API

    P->>X: 并发请求 1..N（旧 Access Token）
    API-->>X: 401 {code: AUTH_ACCESS_EXPIRED}
    X->>X: 首个 401 发起刷新，其余进入等待队列
    X->>A: POST /api/v1/auth/refresh（HttpOnly Cookie + X-XSRF-TOKEN）
    A->>R: Lua 原子校验 tokenHash 并轮换
    alt 轮换成功
        A-->>X: 200 {accessToken,expiresIn} + Set-Cookie 新 Refresh Token
        X->>X: 更新 authStore，重放等待队列请求
    else 失效或重放
        A->>R: 撤销会话
        A-->>X: 401 AUTH_REFRESH_INVALID
        X->>X: 清空 authStore 与 Query 缓存，跳转 /login
    end
```

**安全退出**（POST /api/v1/auth/logout）：关闭 Spring Security 默认 logout 表单行为；自定义接口依次执行：

1. 删除 Redis 中 `auth:rt:{sid}` 并从 `auth:user:sessions:{userId}` 移除；
2. [P2] 将当前 jti/sid 写入黑名单；
3. 响应头下发同名同属性 Max-Age=0 Cookie 清除浏览器凭证；
4. 前端清空 Zustand 与 Query 缓存并跳转登录页。

**改密与管理员踢人**：在 PostgreSQL 事务中将 `users.auth_version + 1`，提交后删除 `auth:user:av:{userId}` 及该用户全部 Redis 会话；JwtAuthenticationFilter 校验 av 时，Redis 缓存未命中必须回源 PostgreSQL 读取（不能把"缓存不存在"当作"校验通过"），旧 Access Token 在 av 不匹配时立即返回 401 `AUTH_SESSION_REVOKED`。

**前端刷新队列**：使用独立的 refreshClient（不经过 401 拦截器），仅对 401 + `AUTH_ACCESS_EXPIRED` 触发一次重试；[P2] 通过 `navigator.locks.request` + BroadcastChannel 扩展跨标签页串行刷新与登出同步。

### 3.6 核心业务重构要点

- **Token 保险箱**：**游戏 Token 仅通过微信扫码登录获取**（舍弃原版手动/URL/手机号/BIN 导入入口），扫码获取角色凭据后统一以 `platform=wechat` 入库；入库采用 AES-256-GCM 加密（AAD 绑定 userId + tokenId + 字段名），TokenCipher 为唯一加解密入口；普通列表与日志仅返回脱敏摘要；`POST /game-tokens/{id}/reveal` 单独审计与限流（[P2] 增加 15 分钟近期重认证）。
- **定时任务与 Worker**：调度器按 `UNIQUE(task_id, scheduled_for)` 幂等生成 Run；Worker 用 `SELECT ... FOR UPDATE SKIP LOCKED` 领取并维护 lease_owner/lease_until 租约；副作用步骤执行前检查状态或检查点，未知结果标记 unknown 不盲目重发。
- **SSE 实时日志**：`GET /api/v1/task-runs/{id}/events` 先订阅 Redis Pub/Sub，再从 PostgreSQL 补齐 Last-Event-ID 之后的增量并去重；不可用时前端降级为 2 秒轮询。
- **云同步**：user_storage 按 (user_id, key) 隔离，使用服务端 version 乐观锁解决冲突，服务端拦截敏感键，禁止同步游戏 Token。
- **iframe 兼容岛**：原 `public/game/**` 放入新仓库 `frontend/public/game/**`，通过 GameFrame 与 play-session 短期凭据隔离运行。
- **PostgreSQL 核心表**：users、user_roles、game_tokens、token_groups、token_group_members、game_roles、task_templates、scheduled_tasks、scheduled_task_targets、scheduled_task_runs、task_run_steps、task_logs、user_storage、audit_logs（全表采用 snake_case、UUID 主键、timestamptz、显式外键与业务索引）。

## 4. 项目目录结构规划

采用 **方案 A（独立新仓库 xyzw-helper-v2）** 的 Monorepo 结构；旧仓库 `xyzw-helper/` 保持不动，仅用于代码对照与数据迁移参考。

### 4.1 新仓库根目录

```text
xyzw-helper-v2/
├── frontend/                    # React 19 + Vite + TypeScript + Ant Design 前端应用
├── backend/                     # Java 21 + Spring Boot 4.2 + MyBatis-Flex 后端（Maven 父工程）
├── docker/
│   ├── nginx/                   # 同源反代、SSE、安全头配置
│   ├── postgres/init/           # 仅本地开发扩展初始化；表结构全走 Flyway
│   └── redis/redis.conf         # AOF、noeviction 策略
├── docs/
│   ├── REFACTOR-ARCHITECTURE.md # 本文档
│   ├── adr/                     # 架构决策记录
│   ├── api/openapi-v1.json      # CI 生成的 OpenAPI 契约
│   ├── migration/               # 旧数据迁移映射与切换清单
│   └── ops/                     # 运行手册与兼容性报告
├── scripts/                     # OpenAPI 类型生成、旧数据迁移脚本
├── .github/workflows/           # frontend-ci.yml / backend-ci.yml
├── compose.yaml                 # 生产完整栈
├── compose.dev.yaml             # 本地开发依赖（PostgreSQL + Redis）
├── .env.example
└── README.md
```

### 4.2 前端目录（frontend/）

```text
frontend/
├── public/
│   └── game/                    # 兼容岛：从旧仓库复制的第三方游戏运行时（只读保护）
├── src/
│   ├── main.tsx
│   ├── app/                     # router.tsx、providers.tsx、ProtectedRoute.tsx、queryClient.ts
│   ├── api/                     # http.ts、auth.ts、gameTokens.ts、tasks.ts、storage.ts、admin.ts
│   ├── pages/                   # auth/、tokens/、dashboard/、daily/、batch/、game/、legion/、admin/
│   ├── components/              # layout/、common/、tokens/、task/、game/（含 GameFrame）
│   ├── hooks/                   # useAuth.ts、useTaskRun.ts、useStorageSync.ts
│   ├── stores/                  # authStore.ts（不持久化 Token）、uiStore.ts、gameFrameStore.ts
│   ├── types/                   # api.gen.ts（自动生成）、auth.ts
│   ├── utils/                   # request.ts（双 Token 刷新队列）、format.ts、validation.ts
│   └── styles/                  # globals.css、tokens.css、*.module.css
├── e2e/                         # Playwright 端到端测试
├── vite.config.ts               # 代理 /api、分包配置
├── tsconfig.json
├── eslint.config.js
└── package.json
```

### 4.3 后端目录（backend/）

```text
backend/
├── pom.xml                      # 父 POM：Spring Boot 4.2 BOM、Java 21、插件版本
├── mvnw / mvnw.cmd
├── game-protocol/               # 独立模块：BON 编解码、三通道加密、命令注册表（不依赖 Spring Web）
└── app/
    ├── pom.xml
    └── src/
        ├── main/java/com/xyzw/helper/
        │   ├── XyzwHelperApplication.java
        │   ├── config/
        │   │   ├── SecurityConfig.java          # 统一收口 SecurityFilterChain、CORS、CSRF、密码编码器
        │   │   ├── RedisConfig.java             # StringRedisTemplate、Lua 脚本 Bean
        │   │   ├── MyBatisFlexConfig.java
        │   │   ├── Knife4jConfig.java           # OpenAPI、分组、Bearer 调试配置
        │   │   ├── JacksonConfig.java
        │   │   └── TaskConfig.java
        │   ├── security/
        │   │   ├── JwtTokenProvider.java        # Nimbus 签发/验签
        │   │   ├── JwtAuthenticationFilter.java # Bearer 提取、authVersion（及 P2 黑名单）校验
        │   │   ├── AuthSessionService.java      # Redis 会话、Lua 轮换、撤销、限流
        │   │   ├── LoginUser.java
        │   │   ├── AuthEntryPoint.java
        │   │   └── AccessDeniedHandler.java
        │   ├── controller/                      # Auth / User / GameToken / Task / Storage / Admin
        │   ├── service/                         # auth / token / role / task / storage / admin
        │   ├── mapper/                          # MyBatis-Flex Mapper
        │   ├── model/
        │   │   ├── entity/                      # 普通 Class + @Data（禁用 record）
        │   │   ├── dto/                         # Java record + Bean Validation
        │   │   ├── vo/                          # 响应模型，严禁密文
        │   │   └── converter/                   # MapStruct
        │   ├── common/                          # ApiResponse、PageResult、ErrorCode、RequestIdFilter、MaskingUtil
        │   ├── exception/                       # BusinessException、GlobalExceptionHandler
        │   ├── integration/                     # game/、import/、sse/
        │   ├── task/                            # TaskDispatcher、TaskWorker、TaskRunStateMachine、StepExecutor
        │   └── crypto/                          # TokenCipher（唯一加解密入口）、KeyRing
        └── main/resources/
            ├── application.yml
            ├── application-local.yml            # 本地开发（仅此 profile 关闭 Secure Cookie）
            ├── application-prod.yml             # 生产配置（关闭文档，开启 Secure Cookie）
            ├── db/migration/                    # V1~V5 Flyway SQL
            ├── lua/                             # refresh_rotate.lua、rate_limit.lua
            ├── mapper/                          # 复杂查询 XML
            └── logback-spring.xml
```

## 5. 分阶段重构实施路线图

### Phase 0：基线冻结、资产盘点与风险 Spike（约 1 周）

1. 兼容性 Spike（时间盒 0.5~1 天）：在新仓库验证 Boot 4.2 + MyBatis-Flex 1.11.8 + Knife4j Next 5.9.x 最小启动与 Flyway 执行；超时触发 2.3.0 降级规则。
2. 旧仓库 services/api/ 资产复用与废弃清单：

| 资产类别 | 旧 services/api/ 现状 | 新仓库处理策略 |
|---|---|---|
| 领域边界与基础 SQL | 已有用户、Token、存储、定时任务的 Flyway 迁移 | 思路复用：参考表字段与业务约束，升级为 V1~V5 规范迁移 |
| 集成测试骨架 | JUnit 5 + Testcontainers 配置 | 复用：直接迁入新仓库作为数据库/Redis 测试基线 |
| 会话与鉴权实现 | Spring Boot 3.5 + JDBC + PostgreSQL 存刷新会话 | 废弃：新仓库全面改为 Redis 托管 + Lua 轮换 + authVersion |
| 持久层与 Starter 坐标 | Boot 3.5 + 原生 JDBC | 废弃：新仓库统一使用 Boot 4.2 + MyBatis-Flex |

3. 协议与数据基线：导出旧 `bonProtocol.js` 黄金报文样本（明文、三通道密文、响应解析）与 33 个本地存储键映射表。

### Phase 1：新仓库脚手架与 CI（约 1 周）

- 初始化 xyzw-helper-v2 的 frontend/、backend/、compose.dev.yaml（PostgreSQL 17 + Redis 8）。
- 跑通前端空壳页与后端 /actuator/health、统一响应、全局异常与 Knife4j/springdoc。
- MVP CI 门禁：前端 `pnpm lint && pnpm typecheck && pnpm test && pnpm build`；后端 `./mvnw verify`。
- [P2] 增强门禁：接入 pnpm audit、OWASP Dependency-Check、gitleaks、ArchUnit。

### Phase 2：PostgreSQL 建模与双 Token 鉴权（约 2 周）

- 执行 Flyway V1~V5；实现注册、登录、刷新（Lua 轮换）、登出、改密、管理员踢人。
- 前端实现登录页、路由守卫、authStore、request.ts 单飞刷新队列与静默恢复。
- 验收：登录/刷新/登出/改密全端失效通过测试；localStorage/IndexedDB 中无任何平台 Token。
- [P2]：补齐 jti/sid 黑名单、Web Locks 跨标签页锁与 30 天账号注销流程。

### Phase 3：核心业务 API 与旧数据迁移工具（约 3 周）

- 实现 Token 保险箱（加密入库、掩码列表、导入预览/确认、分组）、角色、任务模板、计划、Run 状态机、版本化 user_storage、审计日志。
- 编写旧浏览器数据导入迁移脚本与对账报告。
- 验收：跨用户越权（IDOR）测试拦截率 100%；列表与日志零原始 Token 泄露；OpenAPI 生成前端 api.gen.ts。

### Phase 4：React 页面、状态管理与联调（约 3 周，可与 Phase 3 后半并行）

- 完成核心页面迁移（Token 管理、模板与计划、Run 时间线与 SSE 日志、设置同步、管理员页）及 GameFrame 兼容岛包装。
- 验收：刷新页面静默恢复会话；401 刷新失败清空缓存无死循环；Playwright 跑通主流程 E2E。

### Phase 5：Java Worker 与 BON 协议迁移（约 3 周）

- 将 BON 编解码、三通道加密、命令注册表迁入 game-protocol 模块，与旧 JS 实现完成逐字节对拍。
- Worker 落地 PostgreSQL SKIP LOCKED 队列领取、租约续租、步骤检查点与取消机制。
- 验收：高频命令对拍 100% 一致；关闭浏览器后定时任务正常执行；多 Worker 实例无重复执行。

### Phase 6：容器化部署与切换（约 1~2 周）

- 编写前后端多阶段 Dockerfile、compose.yaml 与 Nginx 同源反代配置。
- 执行旧数据迁移、对账与灰度切换；保留旧仓库与旧后端只读回滚窗口。
- [P2]：接入 Trivy 镜像扫描、PostgreSQL WAL 归档与 500 并发压测。

### 阶段门禁与非功能基线（SLO）

- 门禁：G0（兼容性 Spike 与协议样本）→ G1（脚手架 CI 全绿）→ G2（认证验收通过）→ G3（归属隔离与脱敏通过）→ G4（前端 E2E 通过）→ G5（协议对拍与 Worker 多实例通过）→ G6（容器部署与备份恢复通过）。
- 初始 SLO 基线：控制面 API p95 < 300ms；月度可用性 99.5%；每日 pg_dump 备份（RPO ≤ 24h，RTO ≤ 4h）；告警覆盖 5xx > 1%、Refresh 重放 > 0、队列积压 > 100。

## 附录 A：关键落地检查清单

- [ ] 仓库与兼容：独立新仓库 xyzw-helper-v2 初始化完成；Phase 0 兼容性验证（或降级兜底）已落盘。
- [ ] 鉴权与前端：Refresh Cookie 带 `HttpOnly; Secure; SameSite=Lax; Path=/api/v1/auth`；refreshClient 与业务 Axios 分离；authStore 不持久化 Access Token。
- [ ] 后端与安全：SecurityConfig 统一收口 CORS/CSRF/关闭默认 logout；model.entity 未使用 record；所有普通查询带 user_id；数据库无 Token 明文列；日志无敏感字段。
- [ ] 部署：Nginx 同源反代、SSE 关闭缓冲、生产关闭文档入口；PostgreSQL 与 Redis 卷持久化且不暴露公网端口。

## 附录 B：版本与兼容性依据

1. Spring Boot 4.2 官方发布与系统要求文档：https://github.com/spring-projects/spring-boot/wiki
2. MyBatis-Flex 官方文档与 Maven 依赖（mybatis-flex-spring-boot4-starter）：https://mybatis-flex.com / https://central.sonatype.com/artifact/com.mybatis-flex/mybatis-flex-spring-boot4-starter
3. Knife4j Next（Boot 4 适配 fork，groupId 为 com.baizhukui）：https://knife4jnext.com ；兼容矩阵：https://github.com/songxychn/knife4j-next/blob/master/docs/reference/compatibility.md ；官方 springdoc-openapi-starter-webmvc-ui 兜底方案：https://springdoc.org
4. Ant Design v5 到 v6 迁移说明：https://ant.design/docs/react/migration-v6 ；React Router 文档：https://reactrouter.com
5. Jackson 3（tools.jackson）迁移说明：https://github.com/FasterXML/jackson-core
