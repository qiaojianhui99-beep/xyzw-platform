# 原生 Windows Redis 服务处置记录（T0）

日期：2026-12-16

## 现状

- `compose.dev.yaml` 的 Redis 容器映射 `16379:6379`，健康检查通过。
- `application-local.yml` 默认 `XYZW_REDIS_PORT=16379`，后端 local profile 显式指向 Docker 实例。
- 本机原生 Windows 服务 `Redis` 仍为 `Running / Automatic`。

## 无提权尝试（本次）

在同一普通用户会话执行：

```text
Set-Service -Name Redis -StartupType Manual
=> Set-Service failed: Service 'Redis (Redis)' cannot be configured due to the following error: 拒绝访问。

Stop-Service -Name Redis -Force
=> Stop-Service failed: Service 'Redis' cannot be stopped due to the following error: Cannot open 'Redis' service on computer '.'.
```

结果：端口隔离已生效，不再与后端 local 配置冲突；原生服务彻底停用需管理员终端执行一次。

## 管理员收尾命令

```powershell
Stop-Service -Name Redis -Force
Set-Service -Name Redis -StartupType Manual
Get-Service Redis
```

期望：`Status = Stopped`、`StartType = Manual`。执行后把输出补录到本文件。
