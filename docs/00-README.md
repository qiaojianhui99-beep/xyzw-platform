# docs 目录索引

> 本文件夹存放 xyzw-helper 前后端分离重构相关的全部文档。接手项目时先按下方「阅读顺序」建立当前上下文，再按编号回查原始设计与阶段记录。

## 文件清单

| 序号 | 文件 | 定位 | 何时读/用 | 状态 |
|---|---|---|---|---|
| 00 | `00-README.md` | 本索引：目录地图与文档导航 | 找不到文件时先看这里 | 持续维护 |
| 01 | `01-REFACTOR-ARCHITECTURE.md` | **架构设计文档（v1.1）**：现状分析、技术栈选型、系统架构、目录规划、Phase 0~6 路线图、落地检查清单 | 评审与开发全程的依据，所有实现以它为准 | 已定稿 |
| 02 | `02-SCAFFOLD-EXECUTION-PLAN.md` | **搭建执行手册（v1.1 修正落地版）**：Phase 0+1 的 S0~S10 逐步操作命令、兼容性判定表（ADR 落名 0001~0003）、MetaController 健康探针与全链路联调、G0/G1 门槛、执行记录表 | 动手搭建时照此执行，每步回填记录 | Phase 0 ✅（G0 达成）；Phase 1 ✅（G1 通过，S4~S9 与远端 CI 记录已补齐） |
| 03 | `03-AUTH-DESIGN.md` | **认证接口设计（v1.1）**：Phase 2 双 Token 鉴权——users 表建模（Flyway V2）、Redis 会话模型、7 个 auth 接口契约、错误码分级、前端单飞刷新设计、T0~T9 任务拆解 | 实现登录/注册/刷新/登出/改密时照此执行 | T0~T9 全部完成（执行记录已回填，ADR 0004 就位）；遗留项见执行记录 |
| 04 | `04-BACKEND-ENGINEERING-CONVENTIONS.md` | 后端工程约定与参考项目取舍：分层、异常、DTO/VO、Security、测试验证约定 | 后端业务编码与评审前阅读 | 持续维护 |
| 05 | `05-PHASE3-BUSINESS-PLAN.md` | **核心业务计划（v1.1）**：Phase 3——Token 保险箱（AES-256-GCM）、审计日志、任务模板/计划/Run 状态机、user_storage 云同步、旧数据迁移工具，T0~T10 任务拆解与 G3 门禁 | 开发 Phase 3 业务模块时照此执行 | T0~T10 已完成，G3 通过（验收记录 `docs/api/G3-VERIFICATION.md`；Redis 原生服务停用待管理员） |
| 05a | `05a-PHASE3-REVIEW-FIX-PLAN.md` | **Phase 3 复审整改计划与执行记录**：R1~R10 逐项方案、验收与待决策项 | 推进控制面整改与核对待办时阅读 | 全部落地（2026-12-17）：R1～R10 及 R1～R8 定向回归用例已全部完成（见 §8） |
| 06 | `06-PHASE4-FRONTEND-PLAN.md` | **Phase 4 前端业务页面与后端微信扫码收口计划（v1.1）**：方案 A 后端微信扫码会话设计、视觉规范承接、前端路由与 T0~T8 拆解、G4 门禁 | 推进 Phase 4 开发前评审与逐项落地时阅读 | 已完成（2026-12-17）：T0～T8 全部落地，G4 通过（验收记录 `docs/api/G4-VERIFICATION.md`）；GameFrame 兼容岛按 ADR 0005 延后至 Phase 5 |
| 07 | `07-NEXT-STEPS.md` | **下一步执行清单**：当前进度盘点、Phase 0～7 路线图、G7 验收门禁、收尾项与执行记录 | 暂停后恢复、开始或推进下一阶段前先读；按表执行并回填 | 持续维护（2026-12-19：Phase 0～7 / G0～G7 全部通过，验收记录见 `docs/api/G3`～`G7-VERIFICATION.md`） |
| 08 | `08-PHASE7-GAME-EXECUTOR-PLAN.md` | **Phase 7 第二批实施与契约**：第一批基线、核心日常闭环、9 类批量动作、前端表单/JSON 与日志筛选、WS 测试矩阵与 G7 门禁 | 推进 Phase 7 开发、评审与测试前先读 | 全部落地并通过 G7（2026-12-19，见 `docs/api/G7-VERIFICATION.md`） |
| ops | `ops/LIVE-GAME-DEBUG-GUIDE.md` | **本地真机联调手册**：带 Worker 启动、微信扫码、`role_sync` / `hang_up_claim` 首测、脱敏核验与排障 | 扫码添加测试号或首次连接真实游戏服前阅读 | 已完成首次真机联调验证（2026-12-19，见 `docs/api/G7-VERIFICATION.md` §2.3） |

## 阅读顺序

1. 接手项目先读 `07-NEXT-STEPS.md`，确认当前进度、下一步顺序与验收门禁；推进 Phase 7 第二批时同时读 `08-PHASE7-GAME-EXECUTOR-PLAN.md`；
2. 再读 `01-REFACTOR-ARCHITECTURE.md` 了解「要建成什么、为什么这样建」；
3. 然后读 `02-SCAFFOLD-EXECUTION-PLAN.md` 及对应阶段文档，按任务回查执行细节与历史记录；
4. 首次真机联调前读 `ops/LIVE-GAME-DEBUG-GUIDE.md`，只用测试号并先跑 `role_sync` 与 `hang_up_claim`；遇到版本兼容问题回查 01 文档的 2.3.0 降级规则。

## 子目录规划（预留，随阶段填充）

| 目录 | 用途 | 填充时机 |
|---|---|---|
| `adr/` | 架构决策记录（如 Knife4j 降级、Boot 版本回退） | Phase 0 Spike 触发降级时开始产生 |
| `api/` | 生成的 OpenAPI 契约（`openapi-v1.json`）与 G3～G6 验收记录；G7 验收记录待 Phase 7 第二批实跑后生成 | Phase 3～7 验收阶段 |
| `migration/` | 旧浏览器数据迁移映射与切换清单 | Phase 3 编写迁移工具时 |
| `ops/` | 运行手册、备份恢复手册（`DEPLOYMENT-AND-BACKUP.md`）、灰度回滚手册（`CANARY-AND-ROLLBACK.md`）、本地真机联调手册（`LIVE-GAME-DEBUG-GUIDE.md`）与兼容性/环境处置记录 | Phase 6 部署切换与 Phase 7 真机联调准备 |
