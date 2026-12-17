# xyzw-helper-v2

游戏凭证管理 + 游戏协议会话 + 任务编排 的前后端分离重构版本（方案 A：独立新仓库）。

- 架构与路线图：[docs/01-REFACTOR-ARCHITECTURE.md](docs/01-REFACTOR-ARCHITECTURE.md)
- 当前阶段执行手册：[docs/02-SCAFFOLD-EXECUTION-PLAN.md](docs/02-SCAFFOLD-EXECUTION-PLAN.md)
- 认证设计与执行记录：[docs/03-AUTH-DESIGN.md](docs/03-AUTH-DESIGN.md)
- 后端工程约定与参考取舍：[docs/04-BACKEND-ENGINEERING-CONVENTIONS.md](docs/04-BACKEND-ENGINEERING-CONVENTIONS.md)
- 下一步执行清单：[docs/07-NEXT-STEPS.md](docs/07-NEXT-STEPS.md)

技术栈：React 19 + Vite + TypeScript + Ant Design 6（`frontend/`）；Java 21 + Spring Boot 4.2 + MyBatis-Flex + PostgreSQL 17 + Redis 8（`backend/`）。

当前进度：Phase 0～3 已完成（认证、Token 保险箱、审计、任务域、云同步、迁移工具，G3 通过）；2026-12-17 已完成全部复审整改 R1～R10 与 R1～R8 定向回归用例（见 [docs/05a-PHASE3-REVIEW-FIX-PLAN.md](docs/05a-PHASE3-REVIEW-FIX-PLAN.md) §8）。Phase 4 已完成 T0～T8 并通过 G4（应用壳/双主题、Token 保险箱与微信扫码、任务模板/定时计划、Run 时间线与日志、个人设置/云同步、管理端审计与会话管控，验收见 [docs/api/G4-VERIFICATION.md](docs/api/G4-VERIFICATION.md)）；GameFrame 兼容岛按 [ADR 0005](docs/adr/0005-gameframe-island-deferral.md) 延后至 Phase 5。Phase 5～6（Java Worker/BON、容器化）尚未启动。下一步顺序与 G5/G6 验收见 [docs/07-NEXT-STEPS.md](docs/07-NEXT-STEPS.md)。

后端验证：在 `backend/` 执行 `./mvnw verify`（Windows：`.\mvnw.cmd verify`），集成测试需要 Docker，自动创建独立 PostgreSQL 17 和 Redis 8.2 容器，不使用本地开发库。前端验证：在 `frontend/` 执行 `pnpm lint && pnpm typecheck && pnpm test && pnpm build`。

## 默认管理员账号

> 环境隔离：`V3__seed_admin.sql` 位于 `backend/app/src/main/resources/db/seed-local/`，仅 `local` / `test` profile 加载（`spring.flyway.locations: classpath:db/migration,classpath:db/seed-local`）。默认配置与 `prod` profile 仅加载 `classpath:db/migration`，**生产环境不会自动创建默认管理员账号**，需由运维手工初始化（见 [docs/03-AUTH-DESIGN.md](docs/03-AUTH-DESIGN.md) §1）。

本地开发与测试环境由 `backend/app/src/main/resources/db/seed-local/V3__seed_admin.sql` 创建默认账号：

- 用户名：`admin`
- 初始密码：`Admin123456`
- 角色：`ROLE_ADMIN`、`ROLE_USER`

密码以 BCrypt（强度 10）哈希保存。新设备以 `local` profile 启动后端时，Flyway 会自动创建该账号；已有本地库如曾应用过早期版本的 V3（校验和不同），可按需执行 `flyway repair` 或重建本地开发库卷。

该初始密码满足新密码设置的“至少 8 位且同时包含字母与数字”策略；首次登录后请通过改密接口改为新的强密码。

若数据库已通过 V1、V2 建好用户及角色表，也可以从项目根目录手动导入：

```powershell
psql -h localhost -U xyzw -d xyzw_helper -v ON_ERROR_STOP=1 --single-transaction -f backend/app/src/main/resources/db/seed-local/V3__seed_admin.sql
```

V3 支持重复导入，不会重置已有 `admin` 账号的密码、显示名、状态或认证版本；管理员角色关联也不会重复。首次登录后应修改初始密码。
