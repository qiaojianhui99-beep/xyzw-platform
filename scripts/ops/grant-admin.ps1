[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$Username,
    [string]$ComposeFile = "compose.yaml",
    [string]$EnvFile = ".env",
    [string]$ProjectName = "",
    [string]$DbUser = "",
    [string]$DbName = ""
)

$ErrorActionPreference = "Stop"

if ($Username -notmatch '^[a-zA-Z0-9_.-]{4,64}$') {
    throw "Invalid username format: $Username"
}
$normalized = $Username.ToLowerInvariant()
if (-not $DbUser) { $DbUser = if ($env:XYZW_PG_USER) { $env:XYZW_PG_USER } else { "xyzw" } }
if (-not $DbName) { $DbName = if ($env:XYZW_PG_DB) { $env:XYZW_PG_DB } else { "xyzw_helper" } }

$composeArgs = @("compose", "-f", $ComposeFile)
if ($EnvFile -and (Test-Path $EnvFile)) { $composeArgs += @("--env-file", $EnvFile) }
if ($ProjectName) { $composeArgs += @("-p", $ProjectName) }

$sql = @"
INSERT INTO user_user_roles (user_id, role_id)
SELECT u.id, r.id
FROM users u
CROSS JOIN user_roles r
WHERE u.username = '$normalized' AND r.name = 'ROLE_ADMIN'
ON CONFLICT (user_id, role_id) DO NOTHING;

SELECT u.username, array_agg(r.name ORDER BY r.name) AS roles
FROM users u
JOIN user_user_roles ur ON ur.user_id = u.id
JOIN user_roles r ON r.id = ur.role_id
WHERE u.username = '$normalized'
GROUP BY u.username;
"@

$sql | & docker @composeArgs exec -T postgres psql -U $DbUser -d $DbName -v ON_ERROR_STOP=1
if ($LASTEXITCODE -ne 0) { throw "Failed to grant ROLE_ADMIN" }
