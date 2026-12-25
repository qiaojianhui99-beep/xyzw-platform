<#
.SYNOPSIS
  在完全隔离的临时容器端口上启动/停止 xyzw-helper-v2 本地 UAT 联调环境，或执行零泄露只读 SQL 扫描。
.DESCRIPTION
  绝不触碰本机默认 5432 / 16379 开发库！
  - Postgres: 127.0.0.1:15432 (容器 xyzw-uat-pg)
  - Redis:    127.0.0.1:26379 (容器 xyzw-uat-redis)
  - Backend:  127.0.0.1:8080 (单 Worker，local profile，默认开启 batch + schedule 或 -BatchOnly)
.EXAMPLE
  .\scripts\ops\start-isolated-uat.ps1 -Action start
  .\scripts\ops\start-isolated-uat.ps1 -Action leak-scan
  .\scripts\ops\start-isolated-uat.ps1 -Action stop
#>
param(
  [ValidateSet('start', 'stop', 'leak-scan')]
  [string]$Action = 'start',
  [int]$PgPort = 15432,
  [int]$RedisPort = 26379,
  [int]$ApiPort = 8080,
  [switch]$BatchOnly,
  [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$pgName = 'xyzw-uat-pg'
$rdName = 'xyzw-uat-redis'
$pgPass = 'xyzw_uat_local_pass'
$jarCopy = Join-Path $env:TEMP 'xyzw-uat-backend.jar'
$logFile = Join-Path $env:TEMP 'xyzw-uat-backend.log'

if ($Action -eq 'stop') {
  Write-Host "停止并移除隔离 UAT 容器 ($pgName, $rdName)..."
  docker rm -f $pgName $rdName 2>$null | Out-Null
  Remove-Item $jarCopy -Force -ErrorAction SilentlyContinue
  Write-Host "已清理隔离容器。若后台仍有 java 进程，请按 Ctrl+C 结束其终端。"
  exit 0
}

if ($Action -eq 'leak-scan') {
  Write-Host "执行 docs/ops/LIVE-GAME-DEBUG-GUIDE.md §6.3 只读零泄露 SQL 扫描..."
  $taskLeaks = docker exec $pgName psql -U xyzw -d xyzw_helper -Atc "SELECT count(*) FROM task_logs WHERE message ~ '(\?p=|&p=|combUser|credential=)' OR message ~ 'wss?://[^ ]+\?';"
  $auditLeaks = docker exec $pgName psql -U xyzw -d xyzw_helper -Atc "SELECT count(*) FROM audit_logs WHERE detail::text ~ '(\?p=|&p=|combUser|credential)' OR detail::text ~ 'wss?://[^ ]+\?';"
  $notifyLeaks = docker exec $pgName psql -U xyzw -d xyzw_helper -Atc "SELECT count(*) FROM notification_deliveries WHERE payload::text ~ '(\?p=|&p=|combUser|credential|https?://)';"
  Write-Host "task_logs 敏感命中: $taskLeaks"
  Write-Host "audit_logs 敏感命中: $auditLeaks"
  Write-Host "notification_deliveries 敏感命中: $notifyLeaks"
  if ([int]$taskLeaks -gt 0 -or [int]$auditLeaks -gt 0 -or [int]$notifyLeaks -gt 0) {
    throw "检测到潜在凭据/敏感串泄露，立即停止 UAT 并排查！"
  }
  if (Test-Path $logFile) {
    $hits = Select-String -Path $logFile -Pattern '\?p=', 'combUser', '"credential"', 'wsUrl'
    if ($hits) {
      $hits | Select-Object -First 10 | ForEach-Object { Write-Host $_.Line }
      throw "本地后端日志 $logFile 存在敏感匹配！"
    }
    Write-Host "本地日志 $logFile 扫描命中: 0"
  }
  Write-Host "零泄露扫描全部通过 (0/0/0)。"
  exit 0
}

# Action = start
$portBusy = Get-NetTCPConnection -LocalPort $ApiPort -State Listen -ErrorAction SilentlyContinue
if ($portBusy) {
  throw "端口 $ApiPort 已被占用 (PID=$($portBusy[0].OwningProcess))，请先停止占用进程或通过 -ApiPort 指定其他端口。"
}

if (-not $SkipBuild) {
  Write-Host "打包最新后端可执行 JAR..."
  $env:JAVA_HOME = Split-Path (Split-Path (Get-Command java).Source)
  Push-Location (Join-Path $repoRoot 'backend')
  try {
    .\mvnw.cmd -pl app -am package -DskipTests -B -ntp
  } finally {
    Pop-Location
  }
}

$builtJar = Join-Path $repoRoot 'backend\app\target\app-0.0.1-SNAPSHOT.jar'
if (-not (Test-Path $builtJar)) {
  throw "未找到 JAR: $builtJar，请去掉 -SkipBuild 重新执行。"
}
Copy-Item -LiteralPath $builtJar -Destination $jarCopy -Force

if (-not (docker ps -q --filter "name=^${pgName}$")) {
  docker rm -f $pgName 2>$null | Out-Null
  Write-Host "启动隔离 PostgreSQL 17 ($pgName -> 127.0.0.1:$PgPort)..."
  docker run -d --name $pgName -e POSTGRES_DB=xyzw_helper -e POSTGRES_USER=xyzw -e POSTGRES_PASSWORD=$pgPass -p "127.0.0.1:${PgPort}:5432" postgres:17-alpine | Out-Null
}
if (-not (docker ps -q --filter "name=^${rdName}$")) {
  docker rm -f $rdName 2>$null | Out-Null
  Write-Host "启动隔离 Redis 8.2 ($rdName -> 127.0.0.1:$RedisPort)..."
  docker run -d --name $rdName -p "127.0.0.1:${RedisPort}:6379" redis:8.2-alpine | Out-Null
}

for ($i = 0; $i -lt 40; $i++) {
  docker exec $pgName psql -U xyzw -d xyzw_helper -Atc "SELECT 1" 2>$null | Out-Null
  if ($LASTEXITCODE -eq 0) { break }
  Start-Sleep -Milliseconds 500
}

Write-Host ""
Write-Host "=========================================================="
Write-Host "隔离 UAT 后端即将启动（单 Worker，不触碰 5432 主开发库）"
Write-Host "  API 地址 : http://127.0.0.1:$ApiPort"
Write-Host "  前端启动 : 另开终端进入 frontend 执行 pnpm dev (访问 http://localhost:5173)"
Write-Host "  本地账号 : admin / Admin123456（仅 local/test 种子，首次登录后建议改密）"
Write-Host "  日志文件 : $logFile"
Write-Host "  零泄露扫 : .\scripts\ops\start-isolated-uat.ps1 -Action leak-scan"
Write-Host "  停止清理 : Ctrl+C 后执行 .\scripts\ops\start-isolated-uat.ps1 -Action stop"
Write-Host "=========================================================="
Write-Host ""

$argsList = @(
  "-jar", $jarCopy,
  "--spring.profiles.active=local",
  "--server.address=127.0.0.1",
  "--server.port=$ApiPort",
  "--spring.datasource.url=jdbc:postgresql://127.0.0.1:${PgPort}/xyzw_helper",
  "--spring.datasource.username=xyzw",
  "--spring.datasource.password=$pgPass",
  "--spring.data.redis.host=127.0.0.1",
  "--spring.data.redis.port=$RedisPort",
  "--xyzw.worker.enabled=true",
  "--xyzw.worker.batch-only=$($BatchOnly.IsPresent.ToString().ToLowerInvariant())",
  "--xyzw.game.max-concurrent-sessions=2"
)

& java @argsList 2>&1 | Tee-Object -FilePath $logFile
