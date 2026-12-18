[CmdletBinding()]
param(
    [string]$ComposeFile = "compose.yaml",
    [string]$EnvFile = ".env",
    [string]$ProjectName = "",
    [string]$OutputDir = "backups",
    [string]$DbUser = "",
    [string]$DbName = ""
)

$ErrorActionPreference = "Stop"

if (-not $DbUser) { $DbUser = if ($env:XYZW_PG_USER) { $env:XYZW_PG_USER } else { "xyzw" } }
if (-not $DbName) { $DbName = if ($env:XYZW_PG_DB) { $env:XYZW_PG_DB } else { "xyzw_helper" } }

New-Item -ItemType Directory -Force -Path $OutputDir | Out-Null
$timestamp = (Get-Date).ToUniversalTime().ToString("yyyyMMddTHHmmssZ")
$dumpPath = Join-Path $OutputDir "xyzw_helper_$timestamp.dump"
$shaPath = "$dumpPath.sha256"

$composeArgs = @("compose", "-f", $ComposeFile)
if ($EnvFile -and (Test-Path $EnvFile)) { $composeArgs += @("--env-file", $EnvFile) }
if ($ProjectName) { $composeArgs += @("-p", $ProjectName) }

$sw = [System.Diagnostics.Stopwatch]::StartNew()
$tmpInContainer = "/tmp/xyzw_backup_$timestamp.dump"

& docker @composeArgs exec -T postgres pg_dump -U $DbUser -d $DbName -Fc --no-owner --no-privileges -f $tmpInContainer
if ($LASTEXITCODE -ne 0) { throw "pg_dump failed with exit code $LASTEXITCODE" }

$containerId = (& docker @composeArgs ps -q postgres).Trim()
if (-not $containerId) { throw "Could not resolve postgres container ID" }

& docker cp "${containerId}:${tmpInContainer}" $dumpPath
if ($LASTEXITCODE -ne 0) { throw "docker cp failed with exit code $LASTEXITCODE" }

& docker @composeArgs exec -T postgres rm -f $tmpInContainer | Out-Null

$hash = (Get-FileHash -Path $dumpPath -Algorithm SHA256).Hash.ToLowerInvariant()
"$hash  $(Split-Path $dumpPath -Leaf)" | Set-Content -Path $shaPath -Encoding UTF8 -NoNewline

$sw.Stop()
$sizeBytes = (Get-Item $dumpPath).Length

[PSCustomObject]@{
    DumpPath      = (Resolve-Path $dumpPath).Path
    Sha256Path    = (Resolve-Path $shaPath).Path
    Sha256        = $hash
    SizeBytes     = $sizeBytes
    ElapsedSeconds = [Math]::Round($sw.Elapsed.TotalSeconds, 2)
} | ConvertTo-Json
