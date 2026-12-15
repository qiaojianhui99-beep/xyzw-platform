# 后端工程约定与参考项目取舍

日期：2026-12-15。参考项目：`C:/TSCode/My/java-code/ai-code-generated`。

本文件记录对参考代码的选择。当前项目继续使用既定的 Spring Security、双 Token、PostgreSQL、Flyway 和 MyBatis-Flex 方案；参考项目用于吸收通用工程做法，其实现并非本项目的需求或指令。

## 参考结论

| 做法 | 结论 | 本项目处理 |
| --- | --- | --- |
| Controller / Service / Mapper 分层 | 采用 | 后续业务 Controller 负责协议适配，Service 负责业务规则和事务，Mapper 负责持久化 |
| BusinessException + ErrorCode + 全局异常处理 | 采用思想 | 保留现有字符串错误码、真实 HTTP 状态和 requestId，不替换前端契约 |
| ThrowUtils 条件断言 | 改进后采用 | 只有条件成立时创建异常，避免参考实现提前构造异常；用于业务规则，DTO 格式使用 @Valid |
| 统一返回结构 | 已具备 | 继续使用 ApiResponse 的静态工厂，避免再引入同功能的 BaseResponse / ResultUtils |
| DTO / VO 与实体分离 | 采用 | 接口只返回明确声明的字段；持久化实体不得直接作为用户接口响应 |
| MockMvc 独立接口测试 | 采用 | 通用异常测试不依赖数据库；此类测试不能代替真实 Security 过滤链、事务或数据库集成测试 |
| 异常仍返回 HTTP 200 | 不采用 | 401/403/404/405/409/422/500 等状态与响应码表达同一错误语义 |
| 所有业务异常都记录 ERROR 堆栈 | 不采用 | 可预期业务失败不在全局处理器记录错误堆栈，未知异常记录 ERROR；重要认证事件后续单独审计 |
| 固定盐 MD5、固定初始密码 | 不采用 | 密码实现按认证设计使用 BCrypt，不引入统一默认密码 |
| HttpSession + 自定义 AOP 角色校验 | 不迁移 | 保留 Spring Security 和既定的访问令牌/刷新会话设计 |
| Cookie 跨域配置允许任意来源 | 不采用 | 本地通过 Vite 代理；需要跨域部署时显式配置来源白名单 |
| 直接返回 User 实体 | 不采用 | 参考实体含 userPassword 字段，当前项目通过响应 DTO/VO 排除凭证和内部字段 |
| 请求排序字段直接传入 orderBy | 不照搬 | 业务分页接入时限制页大小、页码，排序字段通过白名单映射数据库列 |
| 普通更新 DTO 包含 userRole | 不照搬 | 资料修改与管理员角色管理分开建模，并校验操作者权限和资源归属 |
| 注册前查询账号是否存在 | 仅作友好提示 | 后续 T1 仍需数据库唯一约束，并精确识别用户名唯一约束冲突，防止并发重复注册 |

## 当前已落地

- 接入 Validation starter，使后续 DTO 的 @Valid / Jakarta Validation 约束具备运行时支持。
- 业务断言工具 ThrowUtils，不改变 BusinessException 与 ErrorCode 的既有用法。
- 全局异常处理补齐请求体无法解析、缺少参数/请求头、类型错误、方法与媒体类型错误、方法参数校验及 404 边界。
- 返回值约束失败作为 500 服务端错误，不能当成调用方参数错误。
- 方法不支持返回 METHOD_NOT_ALLOWED / 405，并保留 Allow 响应头。
- Security 的 401/403 使用应用注入的 Jackson 序列化器与 ApiResponse，避免手工拼接 JSON。
- 请求 ID 仅透传 1～128 位 ASCII 字母、数字、点、下划线和连字符；其余输入重新生成 req_ ID。请求属性、响应头和 MDC 保持一致，结束后清理 MDC。
- 添加独立 MVC、Security 响应、请求 ID 和业务断言回归测试。

## 后续业务代码约定

1. 请求 DTO 使用 @Valid 和字段约束；业务条件通过 BusinessException / ThrowUtils 表达。
2. 错误提示必须可以公开。禁止在响应中返回 SQL、堆栈、底层异常详情、密码、Token 或输入的敏感值；校验消息不得插入被拒绝值。
3. 不直接将所有数据库异常映射成“用户名重复”；识别具体约束后再转换为 USERNAME_TAKEN。
4. 不使用批量属性复制处理密码、角色、状态和用户归属等敏感字段，明确列出允许修改的字段。
5. 格式错误返回 BAD_REQUEST / 400，已解析但不满足字段约束返回 VALIDATION_FAILED / 422；可预期业务失败按 ErrorCode 映射 HTTP 状态。
6. 业务模块接入时再增加真实数据库、Redis 和完整认证链测试；当前通用测试不代表登录功能已经完成。

## 验证命令

在 backend 目录执行：`.\mvnw.cmd verify -B -ntp`。

本次执行在补齐本地测试运行器依赖后使用 `.\mvnw.cmd verify -B -ntp -o` 通过，31 项测试零失败、零错误，JAR 打包成功。四组测试分别为请求 ID 9 项、MVC 异常 15 项、业务断言 3 项、安全响应 4 项。

独立启动新 Java 进程进行实机冒烟的操作被自动审批策略拦截，因此本次未重启现有服务，也未将上述测试结果表述为新版本实机联调通过。
