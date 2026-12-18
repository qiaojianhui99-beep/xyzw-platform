[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$DumpPath,
    [string]$ComposeFile = "compose.yaml",
    [string]$EnvFile = ".env",
    [string]$ProjectName = "",
    [string]$DbUser = "",
    [string]$DbName = ""
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path $DumpPath)) { throw "Backup file not found: $DumpPath" }
if (-not $DbUser) { $DbUser = if ($env:XYZW_PG_USER) { $env:XYZW_PG_USER } else { "xyzw" } }
if (-not $DbName) { $DbName = if ($env:XYZW_PG_DB) { $env:XYZW_PG_DB } else { "xyzw_helper" } }

$shaPath = "$DumpPath.sha256"
if (Test-Path $shaPath) {
    $expected = (Get-Content $shaPath -Raw).Trim().Split()[0].ToLowerInvariant()
    $actual = (Get-FileHash -Path $DumpPath -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($expected -ne $actual) {
        throw "SHA-256 mismatch: expected=$expected actual=$actual"
    }
}

$composeArgs = @("compose", "-f", $ComposeFile)
if ($EnvFile -and (Test-Path $EnvFile)) { $composeArgs += @("--env-file", $EnvFile) }
if ($ProjectName) { $composeArgs += @("-p", $ProjectName) }

$sw = [System.Diagnostics.Stopwatch]::StartNew()

# 1. 停止业务写入（worker / api），避免恢复期间产生并发连接与写入
& docker @composeArgs stop worker api | Out-Null

# 2. 复制备份进入容器，断开残留连接并重建目标库后 pg_restore
$containerId = (& docker @composeArgs ps -q postgres).Trim()
if (-not $containerId) { throw "Could not resolve postgres container ID" }

$tmpInContainer = "/tmp/xyzw_restore.dump"
& docker cp $DumpPath "${containerId}:${tmpInContainer}"
if ($LASTEXITCODE -ne 0) { throw "docker cp failed" }

$terminateSql = "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '$DbName' AND pid <> pg_backend_pid();"
& docker @composeArgs exec -T postgres psql -U $DbUser -d postgres -v ON_ERROR_STOP=1 -c $terminateSql | Out-Null
& docker @composeArgs exec -T postgres psql -U $DbUser -d postgres -v ON_ERROR_STOP=1 -c "DROP DATABASE IF EXISTS `"$DbName`";" | Out-Null
& docker @composeArgs exec -T postgres psql -U $DbUser -d postgres -v ON_ERROR_STOP=1 -c "CREATE DATABASE `"$DbName`" OWNER `"$DbUser`";" | Out-Null

& docker @composeArgs exec -T postgres pg_restore -U $DbUser -d $DbName --no-owner --no-privileges --exit-on-error $tmpInContainer
if ($LASTEXITCODE -ne 0) { throw "pg_restore failed with exit code $LASTEXITCODE" }

& docker @composeArgs exec -T postgres rm -f $tmpInContainer | Out-Null

# 3. 恢复业务服务并等待健康检查通过
& docker @composeArgs up -d api worker | Out-Null

$apiReady = $false
for ($i = 0; $i -lt 45; $i++) {
    $status = (& docker @composeArgs ps --format json api | ConvertFrom-Json).Health
    if ($status -eq "healthy") { $apiReady = $true; break }
    Start-Sleep -Seconds 1
}
if (-not $apiReady) { throw "API did not become healthy after restore within 45s" }

$sw.Stop()

[PSCustomObject]@{
    RestoredFrom   = (Resolve-Path $DumpPath).Path
    Database       = $DbName
    ApiHealthy     = $apiReady
    RtoSeconds     = [Math]::Round($sw.Elapsed.TotalSeconds, 2)
} | ConvertTo-Json
