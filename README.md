# xyzw-helper-v2

游戏凭证管理 + 游戏协议会话 + 任务编排 的前后端分离重构版本（方案 A：独立新仓库）。

- 架构与路线图：[docs/01-REFACTOR-ARCHITECTURE.md](docs/01-REFACTOR-ARCHITECTURE.md)
- 当前阶段执行手册：[docs/02-SCAFFOLD-EXECUTION-PLAN.md](docs/02-SCAFFOLD-EXECUTION-PLAN.md)
- 认证设计与执行记录：[docs/03-AUTH-DESIGN.md](docs/03-AUTH-DESIGN.md)
- 后端工程约定与参考取舍：[docs/04-BACKEND-ENGINEERING-CONVENTIONS.md](docs/04-BACKEND-ENGINEERING-CONVENTIONS.md)

技术栈：React 19 + Vite + TypeScript + Ant Design 6（`frontend/`）；Java 21 + Spring Boot 4.2 + MyBatis-Flex + PostgreSQL 17 + Redis 8（`backend/`）。

当前进度：认证阶段 T0～T8 主链路已实现：用户/角色持久层、注册/登录、JWT 鉴权、Redis 会话与原子轮换、刷新/登出、改密、管理员踢人、双维度限流，以及前端登录页、路由守卫/会话恢复、单飞刷新、跨页签广播；收尾项与执行记录见认证设计文档。

后端验证：在 `backend/` 执行 `./mvnw verify`（Windows：`.\mvnw.cmd verify`），集成测试需要 Docker，自动创建独立 PostgreSQL 17 和 Redis 8.2 容器，不使用本地开发库。前端验证：在 `frontend/` 执行 `pnpm lint && pnpm typecheck && pnpm test && pnpm build`。

## 默认管理员账号

数据库迁移 `backend/app/src/main/resources/db/migration/V3__seed_admin.sql` 创建默认账号：

- 用户名：`admin`
- 初始密码：`123123123`
- 角色：`ROLE_ADMIN`、`ROLE_USER`

密码以 BCrypt（强度 10）哈希保存。新设备启动后端时，Flyway 会依次执行数据库迁移并自动创建该账号；已有数据库升级时也会执行 V3，无需清空数据。

该初始密码仅含数字，不满足新密码设置的“至少 8 位且同时包含字母与数字”策略（只影响新密码设置，不影响用它登录）；首次登录后请通过改密接口改为符合策略的新密码。

若数据库已通过 V1、V2 建好用户及角色表，也可以从项目根目录手动导入：

```powershell
psql -h localhost -U xyzw -d xyzw_helper -v ON_ERROR_STOP=1 --single-transaction -f backend/app/src/main/resources/db/migration/V3__seed_admin.sql
```

V3 支持重复导入，不会重置已有 `admin` 账号的密码、显示名、状态或认证版本；管理员角色关联也不会重复。首次登录后应修改初始密码。
