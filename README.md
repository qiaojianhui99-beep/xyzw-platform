# xyzw-helper-v2

游戏凭证管理 + 游戏协议会话 + 任务编排 的前后端分离重构版本（方案 A：独立新仓库）。

- 架构与路线图：[docs/01-REFACTOR-ARCHITECTURE.md](docs/01-REFACTOR-ARCHITECTURE.md)
- 当前阶段执行手册：[docs/02-SCAFFOLD-EXECUTION-PLAN.md](docs/02-SCAFFOLD-EXECUTION-PLAN.md)
- 认证设计与执行记录：[docs/03-AUTH-DESIGN.md](docs/03-AUTH-DESIGN.md)
- 后端工程约定与参考取舍：[docs/04-BACKEND-ENGINEERING-CONVENTIONS.md](docs/04-BACKEND-ENGINEERING-CONVENTIONS.md)

技术栈：React 19 + Vite + TypeScript + Ant Design 6（`frontend/`）；Java 21 + Spring Boot 4.2 + MyBatis-Flex + PostgreSQL 17 + Redis 8（`backend/`）。

当前进度：基础工程与认证 T0、T1（用户及角色持久层）已完成；注册、登录、JWT 和刷新会话接口仍在开发计划中。

后端验证：在 `backend/` 执行 `./mvnw verify`（Windows：`.\mvnw.cmd verify`），集成测试需要 Docker，自动创建独立 PostgreSQL 容器，不使用本地开发库。前端验证：在 `frontend/` 执行 `pnpm lint && pnpm typecheck && pnpm test && pnpm build`。
