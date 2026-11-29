#Requires -Version 5.1
<#
.SYNOPSIS
    Starts notification-service locally with local-dev/env/notification.env.

.DESCRIPTION
    Local development only. Loads KEY=value pairs from local-dev/env/notification.env
    into this PowerShell process's environment, checks that the key files they point
    to exist, then runs services/notification-service/mvnw.cmd spring-boot:run (Maven
    and the forked application inherit the variables).

    Secret values and PEM contents are never printed or written anywhere. Variables
    this script sets are restored to their previous values when the service exits,
    so running it with "& .\run-notification-service.ps1" does not leave them behind
    in your session.

    Any extra arguments are passed through to Maven, e.g.
        .\local-dev\scripts\run-notification-service.ps1 -DskipTests
#>
[CmdletBinding()]
param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]] $MavenArgs
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

# Values of these variables are never printed.
$SecretNames = @('NOTIFICATION_DB_PASSWORD', 'NOTIFICATION_SERVICE_TOKEN_PRIVATE_KEY', 'NOTIFICATION_SMTP_PASSWORD')
# Key settings that must point at an existing file (unless given as inline PEM).
$RequiredKeyFiles = [ordered]@{
    'NOTIFICATION_SERVICE_TOKEN_PRIVATE_KEY' = 'Notification Service private key'
    'AUTH_SERVICE_TOKEN_PUBLIC_KEY'          = 'Auth Service service-token public key'
}

function Fail([string] $Message) {
    Write-Host "ERROR: $Message" -ForegroundColor Red
    exit 1
}

# Repository root = two levels above this script, whatever the caller's directory.
$RepoRoot   = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$EnvFile    = Join-Path $RepoRoot 'local-dev\env\notification.env'
$ServiceDir = Join-Path $RepoRoot 'services\notification-service'
$Mvnw       = Join-Path $ServiceDir 'mvnw.cmd'

if (-not (Test-Path -LiteralPath $EnvFile -PathType Leaf)) {
    Fail "Missing $EnvFile. Create it first (it is git-ignored)."
}
if (-not (Test-Path -LiteralPath $Mvnw -PathType Leaf)) {
    Fail "Missing Maven wrapper $Mvnw."
}

# --- Parse notification.env (read only) ------------------------------------
$settings = [ordered]@{}
$lineNumber = 0
foreach ($line in Get-Content -LiteralPath $EnvFile) {
    $lineNumber++
    $trimmed = $line.Trim()
    if ($trimmed -eq '' -or $trimmed.StartsWith('#')) { continue }

    $separator = $trimmed.IndexOf('=')
    if ($separator -lt 1) {
        Fail "notification.env line ${lineNumber}: expected KEY=value."
    }
    $name  = $trimmed.Substring(0, $separator).Trim()
    $value = $trimmed.Substring($separator + 1).Trim()
    if ($name -notmatch '^[A-Za-z_][A-Za-z0-9_]*$') {
        Fail "notification.env line ${lineNumber}: invalid variable name '$name'."
    }
    # Allow optional surrounding quotes.
    if ($value.Length -ge 2 -and (($value.StartsWith('"') -and $value.EndsWith('"')) -or
                                  ($value.StartsWith("'") -and $value.EndsWith("'")))) {
        $value = $value.Substring(1, $value.Length - 2)
    }
    $settings[$name] = $value
}

# --- Check the key files exist (never read or print them) ------------------
foreach ($name in $RequiredKeyFiles.Keys) {
    $label = $RequiredKeyFiles[$name]
    if (-not $settings.Contains($name) -or [string]::IsNullOrWhiteSpace($settings[$name])) {
        Fail "$name ($label) is not set in notification.env."
    }
    $value = $settings[$name]
    if ($value -like '*-----BEGIN*') { continue }   # inline PEM: nothing to check on disk
    if (-not (Test-Path -LiteralPath $value -PathType Leaf)) {
        if ($SecretNames -contains $name) {
            Fail "$label file not found (path from $name). Generate it into local-dev\.keys\ first."
        }
        Fail "$label file not found: $value"
    }
}

# --- Apply to this process, remembering previous values --------------------
$previous = @{}
foreach ($name in $settings.Keys) {
    $previous[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
    [Environment]::SetEnvironmentVariable($name, $settings[$name], 'Process')
}

Write-Host "Loaded $($settings.Count) settings from local-dev\env\notification.env:"
foreach ($name in $settings.Keys) {
    if ($SecretNames -contains $name) {
        Write-Host ("  {0} = <set, hidden>" -f $name)
    } else {
        Write-Host ("  {0} = {1}" -f $name, $settings[$name])
    }
}

# --- Run -------------------------------------------------------------------
$exitCode = 1
Push-Location -LiteralPath $ServiceDir
try {
    Write-Host "Starting notification-service (mvnw.cmd spring-boot:run) in $ServiceDir ..."
    & $Mvnw spring-boot:run @MavenArgs
    $exitCode = $LASTEXITCODE
} finally {
    Pop-Location
    foreach ($name in $previous.Keys) {
        [Environment]::SetEnvironmentVariable($name, $previous[$name], 'Process')
    }
}
exit $exitCode
