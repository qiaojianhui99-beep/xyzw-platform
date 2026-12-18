# xyzw-helper-v2 搭建执行手册（Scaffold Execution Plan）

| 项目 | 内容 |
|---|---|
| 文档版本 | v1.1（修正落地版） |
| 编制日期 | 2026-12-15 |
| 依据文档 | `docs/01-REFACTOR-ARCHITECTURE.md`（v1.1） |
| 执行范围 | Phase 0（兼容性 Spike）+ Phase 1（脚手架与 CI），即路线图的前两个阶段 |
| 新仓库位置 | `C:\TSCode\My\xyzw\xyzw-helper-v2\`（独立 git 仓库，采用方案 A） |
| 执行方式 | 按 S0~S10 步骤顺序执行，每步有「命令 → 预期结果 → 失败处置」，未达标不进入下一步 |

> 原则：本手册只覆盖「能跑起来的骨架」，不含业务代码。所有版本以 `01-REFACTOR-ARCHITECTURE.md` 第 2 章为准；遇到兼容性冲突立即触发其 2.3.0 降级规则，不恋战。

---

## 0. 环境前置条件（S0）

执行任何搭建动作前，先在本机核对工具链版本（Git Bash 中运行）：

| 工具 | 要求版本 | 检查命令 | 不满足时 |
|---|---|---|---|
| JDK | Eclipse Temurin 21.x | `java -version` | 安装 Temurin 21 并配置 `JAVA_HOME` |
| Maven | 3.9.x（后端用 Wrapper，本机可不装） | S2 就位后执行 `./mvnw -version` | 仅需 JDK；Wrapper 文件在 S2 中从旧仓库拷贝或由 Initializr 生成 |
| Node.js | 24 LTS | `node -v` | 安装 Node 24 LTS |
| pnpm | 10.x | `pnpm -v` | `corepack enable && corepack prepare pnpm@latest --activate` |
| Docker | Docker Desktop（含 compose） | `docker compose version` | 安装 Docker Desktop 并启动 |
| Git | 任意近期版本 | `git --version` | 安装 Git |

**S0 通过标准**：以上命令（Maven 除外，留待 S2）全部返回且版本达标，记录实际版本号到本手册末尾的《执行记录表》。

---

## 1. Phase 0：兼容性 Spike（S1~S3，硬性时间盒 0.5~1 天）

### S1 新仓库骨架初始化与文档归位

**目标**：建立 `xyzw-helper-v2` 目录结构、初始化 git 仓库，并将架构与执行文档归位。

```bash
mkdir -p /c/TSCode/My/xyzw/xyzw-helper-v2 && cd /c/TSCode/My/xyzw/xyzw-helper-v2
mkdir -p docker/nginx docker/postgres/init docker/redis docs/adr docs/api docs/migration docs/ops scripts .github/workflows backend/app frontend
git init
```

随后完成两项基础整理：
1. 将现有两份文档复制到新仓库 `docs/` 下：
   - `01-REFACTOR-ARCHITECTURE.md` → `xyzw-helper-v2/docs/01-REFACTOR-ARCHITECTURE.md`
   - `02-SCAFFOLD-EXECUTION-PLAN.md` → `xyzw-helper-v2/docs/02-SCAFFOLD-EXECUTION-PLAN.md`
2. 写入 `.gitignore`（Java + Node + IDE 通用忽略）与 `README.md`（一句话说明 + 指向 `docs/` 文档）。

**预期结果**：目录树与架构文档 4.1 节一致；文档已归位；`git init` 成功。
**失败处置**：无风险，纯文件操作。

### S2 后端最小启动 Spike（含 Knife4j 兼容性判定，关键步骤）

**目标**：验证 **Boot 4.2 + MyBatis-Flex 1.11.8（boot4 starter）+ Flyway + PostgreSQL + Knife4j Next 5.9.5** 能否在同一工程中共存启动。

操作序列：

1. **准备 Maven Wrapper（解决 `./mvnw` 来源）**：
   - 从旧仓库 `xyzw-helper/services/api/` 直接拷贝 `mvnw`、`mvnw.cmd` 和 `.mvn/` 目录到 `xyzw-helper-v2/backend/`；
   - 或者通过 IntelliJ IDEA / Spring Initializr 生成初始 Maven 骨架后再覆盖 `pom.xml`。
   - 确认 Wrapper 可用：`cd backend && ./mvnw -version`。
2. `backend/` 写入最小工程：父 `pom.xml`（Boot 4.2.0 BOM、Java 21）+ `app/` 模块，仅一个启动类 `XyzwHelperApplication.java` 与 `application-local.yml`。
3. 依赖按顺序逐个加入并重启验证（**每加一个都重启，出问题能立刻定位是谁**）：
   - ① 基础 Web、监控、JDBC 与数据库驱动：
     - `spring-boot-starter-webmvc`
     - `spring-boot-starter-actuator`
     - `spring-boot-starter-jdbc`（Boot 4 需显式引入，供 MyBatis-Flex 与 Flyway 使用）
     - `org.postgresql:postgresql`（runtime）
     - `spring-boot-starter-flyway` + `flyway-database-postgresql`
   - ② 持久层：
     - `com.mybatis-flex:mybatis-flex-spring-boot4-starter:1.11.8`
     - `com.mybatis-flex:mybatis-flex-processor:1.11.8`（provided）
   - ③ 接口文档：
     - `com.baizhukui:knife4j-openapi3-boot4-spring-boot-starter:5.9.5`
4. `compose.dev.yaml` 先行就位（见 S4，Spike 阶段即可提前创建，只启动 PostgreSQL 17）。
5. 启动并验证：
   ```bash
   docker compose -f compose.dev.yaml up -d postgres
   cd backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=local
   curl http://localhost:8080/actuator/health      # 预期 {"status":"UP"}
   # 浏览器打开 http://localhost:8080/doc.html      # 预期 Knife4j UI 正常渲染
   ```

**兼容性判定点（本 Spike 的核心产出）**：

| 现象 | 结论 | 处置 |
|---|---|---|
| 全部依赖启动成功、`/doc.html` 正常 | ✅ 按目标栈锁定版本 | 记录版本号，进入 S3 |
| 仅 Knife4j 异常（`doc.html` 白屏 / `NoSuchMethodError`） | Knife4j Next 与 Boot 4.2 不兼容 | 降级：移除 Knife4j，换 `springdoc-openapi-starter-webmvc-ui`（springdoc 3.x），记录 `docs/adr/0001-openapi-ui.md` |
| MyBatis-Flex 与 `mybatis-spring` 冲突 | Boot 4.2 与 starter 不兼容 | 降级：Boot 退回 4.1.x 稳定线（Knife4j Next 实测基线），记录 `docs/adr/0002-boot-version.md` |
| 时间盒耗尽仍有未解决问题 | — | 按架构文档 2.3.0 规则全部降级到上一稳定主版本，不阻塞主线 |

**预期结果**：`/actuator/health` 返回 `UP`，`/doc.html` 可访问（或已触发降级并记录 ADR）。

### S3 前端最小工程 Spike

**目标**：验证 React 19 + Vite + antd 6 + react-router 8 + Tailwind 4 插件链无断裂。

```bash
cd /c/TSCode/My/xyzw/xyzw-helper-v2/frontend
pnpm create vite@latest . --template react-ts
pnpm add antd @ant-design/icons react-router zustand @tanstack/react-query axios
pnpm add -D tailwindcss @tailwindcss/vite vitest
pnpm dev        # 预期 http://localhost:5173 出现 Vite 默认页
```

在入口处临时渲染一个 `<Button type="primary">` 验证 antd 6 与 React 19 无 patch 报错。

**预期结果**：dev server 启动、antd 按钮正常渲染、控制台无 React 19 兼容告警。
**失败处置**：对应插件回退上一稳定主版本并记录 `docs/adr/0003-frontend-deps.md`。

### G0 门槛检查（Phase 0 完成标准）

- [ ] 后端依赖组合（或降级组合）启动通过，实际版本组合已记录
- [ ] 前端插件链启动通过，实际版本组合已记录
- [ ] 所有降级均已写入 `docs/adr/`
- [ ] `compose.dev.yaml` 可一键拉起 PostgreSQL（Redis 在 Phase 1 正式加入）

---

## 2. Phase 1：脚手架与 CI（S4~S10）

### S4 本地开发依赖编排（`compose.dev.yaml`）

内容要点：
- `postgres:17-alpine`（端口 `5432`，数据卷 `pgdata`，初始化脚本只装扩展不建表，配置 `pg_isready` 健康检查）。
- `redis:8.2-alpine`（端口 `6379`，挂载 `docker/redis/redis.conf`，配置 `appendonly yes`、`maxmemory-policy noeviction` 与 `redis-cli ping` 健康检查）。

```bash
docker compose -f compose.dev.yaml up -d
docker compose -f compose.dev.yaml ps    # 预期两个服务均 healthy
```

### S5 后端完整骨架（只搭壳不写业务）

在 S2 工程基础上扩展为架构文档 4.3 节的目录结构：

1. 父 POM 声明模块：`app`、`game-protocol`（空模块，仅 package 占位，不依赖 Spring）。
2. `app` 内建立空包结构：`config / security / controller / service / mapper / model.{entity,dto,vo,converter} / common / exception / integration / task / crypto`。
3. `common` 与 `exception` 落地第一批通用件：
   - `ApiResponse<T>`（`code` / `message` / `data` / `requestId`）
   - `ErrorCode` 枚举骨架（先放 `OK` 与 4 个 `AUTH_*` 错误码占位）
   - `BusinessException`、`GlobalExceptionHandler`（加 `@Hidden`）
   - `RequestIdFilter`（生成/透传 `X-Request-Id`）
4. `controller` 落地健康探针：
   - `MetaController`：提供 `GET /api/v1/meta/health`，返回 `ApiResponse.ok("UP")`，用于 S9 联调验通「前端 → Vite 代理 → 后端统一响应 + RequestId」全链路。
5. `config` 落地：`JacksonConfig`（Jackson 3 统一配置）、`MyBatisFlexConfig`、`Knife4jConfig`（或 springdoc 降级版）。`SecurityConfig` / `RedisConfig` 留到 Phase 2 实装，本阶段仅做类注释占位。
6. `application.yml` / `application-local.yml` / `application-prod.yml` 三件套：local 关闭 Secure Cookie 开关位（占位属性）、prod 关闭文档开关位（占位属性）。

**预期结果**：`./mvnw verify` 全绿；启动后 `/actuator/health` 与 `/api/v1/meta/health` 均返回预期结果；统一响应结构与 `RequestIdFilter` 有单元测试覆盖。

### S6 Flyway 基线

- 新增 `app/src/main/resources/db/migration/V1__baseline.sql`：空基线（仅注释说明业务表从 `V2` 开始），验证 Flyway 启动即执行且 `flyway_schema_history` 有记录。
- **版本号对齐说明**：由于 `V1__baseline.sql` 占位，Phase 2 的业务表迁移脚本按顺序顺延为 `V2`～`V6`（对应架构文档中的 5 组核心表与索引迁移）。

### S7 前端完整骨架

在 S3 基础上按架构文档 4.2 节建立目录与最小可运行壳：

1. 目录：`src/{app,api,pages,components,hooks,stores,types,utils,styles}` + `e2e/`。
2. 最小壳代码：
   - `app/router.tsx`：`createBrowserRouter`，仅 `/login` 与 `/`（重定向）两条路由，页面为占位组件。
   - `app/providers.tsx`：`QueryClientProvider` + `ConfigProvider`（antd 6 中文 locale）+ `App` + `RouterProvider`。
   - `stores/authStore.ts`：Zustand 骨架（`accessToken` / `currentUser` 字段 + setter），**不接持久化**。
   - `utils/request.ts`：Axios 实例 + 请求/响应拦截器骨架（401 分支留 TODO 注释，Phase 2 实装）。
   - `types/api.gen.ts`：先放空文件头注释「由 `openapi-typescript` 生成，禁止手改」。
   - `vite.config.ts`：`server.proxy['/api']` → `http://localhost:8080`。
3. 补齐 `frontend/package.json` 脚本（确保 CI 可执行且不挂起）：
   ```json
   {
     "scripts": {
       "dev": "vite",
       "build": "vite build",
       "lint": "eslint . --max-warnings=0",
       "typecheck": "tsc --noEmit",
       "test": "vitest run",
       "test:watch": "vitest"
     }
   }
   ```
4. ESLint Flat Config + Prettier 就位，`pnpm lint` 零 warning 为门禁；添加一个最小 Vitest 单测（如测试 `authStore` 初始状态），保证 `pnpm test` 正常通过。

**预期结果**：`pnpm dev` 打开可见登录占位页；`pnpm lint && pnpm typecheck && pnpm test && pnpm build` 全绿。

### S8 CI 工作流

`.github/workflows/`：

- `backend-ci.yml`：JDK 21 + Maven Wrapper，执行 `./mvnw verify`；PostgreSQL/Redis 用 Testcontainers，无需 services 声明。
- `frontend-ci.yml`：Node 24 + pnpm 10（`corepack`），执行 `pnpm install --frozen-lockfile && pnpm lint && pnpm typecheck && pnpm test && pnpm build`（因 `test` 为 `vitest run`，不会在 CI 中挂起）。

**预期结果**：本地复现同命令通过，推送 GitHub 后两条流水线全绿。

### S9 脚手架冒烟联调

```bash
# 终端 1：启动依赖与后端
docker compose -f compose.dev.yaml up -d
cd backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=local

# 终端 2：启动前端
cd frontend && pnpm dev
```

验证项：
1. 浏览器打开 `http://localhost:5173`，确认登录占位页正常渲染、控制台无报错。
2. 在浏览器开发者工具 Console 中执行：
   ```js
   fetch('/api/v1/meta/health').then(r => r.json()).then(console.log)
   ```
   预期返回 `{ code: "OK", message: "成功", data: "UP", requestId: "req_..." }`，且响应头包含 `X-Request-Id`，确认「前端 → Vite 代理 → Spring Boot → 统一响应 + RequestId」全链路贯通。

### S10 首次提交与阶段收尾

```bash
git add -A
git commit -m "chore: Phase 0+1 scaffold (boot4.2+flex+flyway+knife4j spike, react19+vite shell, ci)"
```

更新本手册末尾《执行记录表》：实际版本组合、ADR 编号、遗留问题。

### G1 门槛检查（Phase 1 完成标准）—— 已达成 ✅（2026-12-15，2026-12-18 补录验证）

- [x] `docker compose -f compose.dev.yaml up -d` 一键拉起 PG + Redis 且均为 healthy（`xyzw-v2-postgres` / `xyzw-v2-redis`，Redis 映射 16379）
- [x] 后端 `./mvnw verify` 全绿，统一响应/异常/RequestId 有测试（`202878a` 引入 4 个基础单测，现已扩展至全量 165+ 用例）
- [x] 前端 `pnpm lint && pnpm typecheck && pnpm test && pnpm build` 全绿
- [x] `/api/v1/meta/health` 经由后端与 Vite 代理联调通过
- [x] CI 两条流水线配置就位并在 GitHub Actions 远端执行通过（另于 Phase 3 新增 `migration-tool-ci.yml`）
- [x] Flyway `V1__baseline.sql` 已执行，`flyway_schema_history` 有记录（当前已演进至 V9）
- [x] 文档已归位至 `docs/` 并完成首次 git 提交（`fee7fc9`）

---

## 3. 执行纪律

1. **顺序不可跳**：S2 的兼容性判定未出结论前，不得开始 S5 之后的大规模骨架（避免在错误版本基线上堆代码）。
2. **每步留痕**：每完成一步，在《执行记录表》登记时间、实际版本、异常与处置。
3. **降级即记录**：任何版本回退必须同生一个 ADR 文件，写明现象、根因、回退目标、影响范围。
4. **不写业务**：本手册范围内禁止出现业务 Controller、业务 SQL 表、真实登录逻辑——它们属于 Phase 2/3。

## 4. 执行记录表（执行过程中回填）

| 步骤 | 完成时间 | 实际版本/结果 | 异常与处置 | 备注 |
|---|---|---|---|---|
| S0 环境自检 | 2026-12-15 11:12 | JDK 25.0.4.1（偏差：无 21，编译目标仍锁 21）；Node 切至 24.11.1；pnpm 10.33.0；Docker Compose 5.5.1；Git 2.55 | 无 | JDK 25 运行/编译 release 21，S2 验证无问题 |
| S1 仓库骨架与文档归位 | 2026-12-15 11:15 | 目录树与 4.1 一致；git init（main 分支）；两份文档已归位；.gitignore/README 就位；Wrapper 由 Initializr 生成（本机无旧仓库） | 容器名 xyzw-postgres 被旧容器占用 | 改名 xyzw-v2-postgres/xyzw-v2-redis 避让，旧容器未动 |
| S2 后端 Spike | 2026-12-15 11:32 | ✅ 全部按目标栈锁定：Boot 4.2.0 + Flex 1.11.8 + Flyway（V1 已执行）+ Knife4j Next 5.9.5；/actuator/health UP；/doc.html HTTP 200；/v3/api-docs OpenAPI 3.1.0 | 首次误从父 POM 跑 run（无主类）→ 改用 `-pl app` | 无需降级，无 ADR；PG 容器 17.12 正常 |
| S3 前端 Spike | 2026-12-15 11:36 | ✅ 实际版本：Vite 8.4.3 / TS 7.0.2 / antd 6.7.4 / react-router 8.5.4 / zustand 5.1.0 / axios 1.22.0 / tailwind 4.3.5 / vitest 5.1.2（与文档目标全吻合）；`pnpm build`（tsc -b）通过；dev server 5173 HTTP 200，antd Button 模块编译正常 | 本机 node 为 WorkBuddy 内置 22.x，前端命令统一前置 nvm 的 v24.11.1 PATH | 插件链无断裂，无 ADR |
| S4 compose.dev | 2026-12-15（2026-12-18 补录） | ✅ `compose.dev.yaml`、PG 17 init 扩展与 Redis 8.2 AOF/noeviction 就位（提交 `fee7fc9`）；`docker compose -f compose.dev.yaml config --quiet` 通过，容器均为 healthy | 本机原生 Windows Redis 占用 6379，后续 `d56ff8c` 改为映射 `16379:6379` 隔离 | 旧容器 `xyzw-postgres`/`xyzw-redis` 未动 |
| S5 后端骨架与探针 | 2026-12-15（2026-12-18 补录） | ✅ `ApiResponse`、`ErrorCode`、`GlobalExceptionHandler`、`RequestIdFilter`、`SecurityConfig`、`MetaController`（`GET /api/v1/meta/health`）与 4 组单测落地（提交 `202878a`） | 无 | `/api/v1/meta/health` 返回 `OK/UP` 并带 `X-Request-Id` |
| S6 Flyway V1 基线 | 2026-12-15（2026-12-18 补录） | ✅ `V1__baseline.sql` 随 `202878a` 落地，`flyway_schema_history` 版本 1 执行成功（截至 2026-12-18 已演进至 V9） | 无 | PG `pgcrypto` 扩展已就位 |
| S7 前端骨架与脚本 | 2026-12-15（2026-12-18 补录） | ✅ React 19 + Vite 8 + antd 6 + Tailwind 4 + router/query/zustand + `request.ts` + `authStore.test.ts` 落地（提交 `2669273`）；`lint/typecheck/test/build` 四件套齐备 | 无 | 后续 Phase 2/4 增量扩展业务页与 E2E |
| S8 CI 工作流 | 2026-12-15（2026-12-18 核对） | ✅ `backend-ci.yml` + `frontend-ci.yml` 落地（提交 `2fda5ca`）；GitHub Actions 远端实测通过（如 `7eb70d8` 对应 Backend CI `#50079088997` 1m15s、Frontend CI `#50079089071` 1m41s 均为 `success`） | Wrapper 已通过 `.gitattributes` 锁定 LF 与可执行权限 | Phase 3 增补 `migration-tool-ci.yml` |
| S9 冒烟联调 | 2026-12-15（2026-12-18 补录） | ✅ 后端 `GET /api/v1/meta/health` 与 Vite `/api` 代理联调通过，返回统一 `ApiResponse` 与 `X-Request-Id`；2026-12-18 复核 local 后端 HTTP 200 `UP` | 无 | 已承接至后续 G2～G5 全链路验证 |
| S10 首提交 | 2026-12-15 | 已按项目文档、后端基础、前端骨架分批提交并推送 origin/main | 仓库：qiaojianhui99-beep/xyzw-platform | 后续按功能阶段单独提交 |

### G0 门槛检查（Phase 0 完成标准）—— 已达成 ✅（2026-12-15）

- [x] 后端依赖组合（或降级组合）启动通过，实际版本组合已记录（Boot 4.2.0 + Flex 1.11.8 + Flyway + Knife4j Next 5.9.5，无需降级）
- [x] 前端插件链启动通过，实际版本组合已记录
- [x] 所有降级均已写入 `docs/adr/`（本阶段零降级，无 ADR 产生）
- [x] `compose.dev.yaml` 可一键拉起 PostgreSQL（Redis 在 Phase 1 正式加入）
