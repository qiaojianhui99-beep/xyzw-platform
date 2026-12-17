# xyzw-helper-v2

游戏凭证管理 + 游戏协议会话 + 任务编排 的前后端分离重构版本（方案 A：独立新仓库）。

- 架构与路线图：[docs/01-REFACTOR-ARCHITECTURE.md](docs/01-REFACTOR-ARCHITECTURE.md)
- 当前阶段执行手册：[docs/02-SCAFFOLD-EXECUTION-PLAN.md](docs/02-SCAFFOLD-EXECUTION-PLAN.md)
- 认证设计与执行记录：[docs/03-AUTH-DESIGN.md](docs/03-AUTH-DESIGN.md)
- 后端工程约定与参考取舍：[docs/04-BACKEND-ENGINEERING-CONVENTIONS.md](docs/04-BACKEND-ENGINEERING-CONVENTIONS.md)

技术栈：React 19 + Vite + TypeScript + Ant Design 6（`frontend/`）；Java 21 + Spring Boot 4.2 + MyBatis-Flex + PostgreSQL 17 + Redis 8（`backend/`）。

当前进度：Phase 0～3 已完成（认证、Token 保险箱、审计、任务域、云同步、迁移工具，G3 通过）；2026-12-17 落地复审整改 R3/R5/R6/R7/R8/R9 与文档同步（见 [docs/05a-PHASE3-REVIEW-FIX-PLAN.md](docs/05a-PHASE3-REVIEW-FIX-PLAN.md) §8），R1/R4 与 R2 迁移项暂缓。Phase 4～6（前端业务页面、Java Worker/BON、容器化）尚未启动。收尾项与执行记录见各阶段文档。

后端验证：在 `backend/` 执行 `./mvnw verify`（Windows：`.\mvnw.cmd verify`），集成测试需要 Docker，自动创建独立 PostgreSQL 17 和 Redis 8.2 容器，不使用本地开发库。前端验证：在 `frontend/` 执行 `pnpm lint && pnpm typecheck && pnpm test && pnpm build`。

## 默认管理员账号

> 注意：当前 `V3__seed_admin.sql` 仍位于默认 Flyway 迁移路径，因此所有加载默认 location 的环境都会创建该账号；生产环境种子隔离（复审整改 R1/R4）尚未落地，部署生产前必须处理。

数据库迁移 `backend/app/src/main/resources/db/migration/V3__seed_admin.sql` 创建默认账号：

- 用户名：`admin`
- 初始密码：`Admin123456`
- 角色：`ROLE_ADMIN`、`ROLE_USER`

密码以 BCrypt（强度 10）哈希保存。新设备启动后端时，Flyway 会依次执行数据库迁移并自动创建该账号；已有数据库升级时也会执行 V3，无需清空数据。

该初始密码满足新密码设置的“至少 8 位且同时包含字母与数字”策略；首次登录后请通过改密接口改为新的强密码。

若数据库已通过 V1、V2 建好用户及角色表，也可以从项目根目录手动导入：

```powershell
psql -h localhost -U xyzw -d xyzw_helper -v ON_ERROR_STOP=1 --single-transaction -f backend/app/src/main/resources/db/migration/V3__seed_admin.sql
```

V3 支持重复导入，不会重置已有 `admin` 账号的密码、显示名、状态或认证版本；管理员角色关联也不会重复。首次登录后应修改初始密码。
