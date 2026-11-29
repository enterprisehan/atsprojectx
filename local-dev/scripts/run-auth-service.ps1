#Requires -Version 5.1
<#
.SYNOPSIS
    Starts auth-service locally with local-dev/env/auth.env.

    Development credentials are opt-in (Stage A1): unless auth.env sets them, this
    script sets AUTH_INSECURE_DEVELOPMENT_MODE=true and points AUTH_JWT_PRIVATE_KEY,
    AUTH_JWT_PUBLIC_KEY and AUTH_SERVICE_TOKEN_PRIVATE_KEY at the committed DEV/TEST
    keypair files (no longer packaged into the jar or on the run classpath).
    Without development mode auth-service refuses those publicly known keys.

.DESCRIPTION
    Local development only. Loads KEY=value pairs from local-dev/env/auth.env into
    this PowerShell process's environment, checks that the public-key files they
    point to exist, then runs services/auth-service/mvnw.cmd spring-boot:run (Maven
    and the forked application inherit the variables).

    Secret values and PEM contents are never printed or written anywhere: any
    variable whose name contains PASSWORD, SECRET or PRIVATE_KEY, or whose value is
    inline PEM, is shown as <set, hidden>. Variables this script sets are restored
    to their previous values when Maven exits, so running it with
    "& .\run-auth-service.ps1" does not leave them behind in your session.

    Any extra arguments are passed through to Maven, e.g.
        .\local-dev\scripts\run-auth-service.ps1 -DskipTests
#>
[CmdletBinding()]
param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]] $MavenArgs
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

# Public-key settings that must point at an existing file (unless given as inline PEM).
$RequiredKeyFiles = [ordered]@{
    'NOTIFICATION_SERVICE_JWT_PUBLIC_KEY'  = 'Notification Service service-token public key'
    'APPLICATION_SERVICE_TOKEN_PUBLIC_KEY' = 'Application Service service-token public key'
}

function Fail([string] $Message) {
    Write-Host "ERROR: $Message" -ForegroundColor Red
    exit 1
}

function Test-Secret([string] $Name, [string] $Value) {
    return ($Name -match 'PASSWORD|SECRET|PRIVATE_KEY') -or ($Value -like '*-----BEGIN*')
}

# Repository root = two levels above this script, whatever the caller's directory.
$RepoRoot   = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$EnvFile    = Join-Path $RepoRoot 'local-dev\env\auth.env'
$ServiceDir = Join-Path $RepoRoot 'services\auth-service'
$Mvnw       = Join-Path $ServiceDir 'mvnw.cmd'

if (-not (Test-Path -LiteralPath $EnvFile -PathType Leaf)) {
    Fail "Missing $EnvFile. Create it first (it is git-ignored)."
}
if (-not (Test-Path -LiteralPath $Mvnw -PathType Leaf)) {
    Fail "Missing Maven wrapper $Mvnw."
}

# --- Parse auth.env (read only) --------------------------------------------
$settings = [ordered]@{}
$lineNumber = 0
foreach ($line in Get-Content -LiteralPath $EnvFile) {
    $lineNumber++
    $trimmed = $line.Trim()
    if ($trimmed -eq '' -or $trimmed.StartsWith('#')) { continue }

    $separator = $trimmed.IndexOf('=')
    if ($separator -lt 1) {
        Fail "auth.env line ${lineNumber}: expected KEY=value."
    }
    $name  = $trimmed.Substring(0, $separator).Trim()
    $value = $trimmed.Substring($separator + 1).Trim()
    if ($name -notmatch '^[A-Za-z_][A-Za-z0-9_]*$') {
        Fail "auth.env line ${lineNumber}: invalid variable name '$name'."
    }
    # Allow optional surrounding quotes.
    if ($value.Length -ge 2 -and (($value.StartsWith('"') -and $value.EndsWith('"')) -or
                                  ($value.StartsWith("'") -and $value.EndsWith("'")))) {
        $value = $value.Substring(1, $value.Length - 2)
    }
    $settings[$name] = $value
}

# --- Development-mode defaults (only when auth.env does not set them) ------
$DevKeyDir = Join-Path $ServiceDir 'src\main\resources\keys'
$DevDefaults = [ordered]@{
    'AUTH_INSECURE_DEVELOPMENT_MODE' = 'true'
    'AUTH_JWT_PRIVATE_KEY'           = (Join-Path $DevKeyDir 'private_key.pem')
    'AUTH_JWT_PUBLIC_KEY'            = (Join-Path $DevKeyDir 'public_key.pem')
    'AUTH_SERVICE_TOKEN_PRIVATE_KEY' = (Join-Path $DevKeyDir 'auth_service_token_private_key.pem')
}
foreach ($name in $DevDefaults.Keys) {
    if (-not $settings.Contains($name) -or [string]::IsNullOrWhiteSpace($settings[$name])) {
        $settings[$name] = $DevDefaults[$name]
    }
}
foreach ($name in @('AUTH_JWT_PRIVATE_KEY', 'AUTH_JWT_PUBLIC_KEY', 'AUTH_SERVICE_TOKEN_PRIVATE_KEY')) {
    $value = $settings[$name]
    if ($value -notlike '*-----BEGIN*' -and -not (Test-Path -LiteralPath $value -PathType Leaf)) {
        Fail "$name file not found: $value"
    }
}

# --- Check the public-key files exist (never read or print them) -----------
foreach ($name in $RequiredKeyFiles.Keys) {
    $label = $RequiredKeyFiles[$name]
    if (-not $settings.Contains($name) -or [string]::IsNullOrWhiteSpace($settings[$name])) {
        Fail "$name ($label) is not set in auth.env."
    }
    $value = $settings[$name]
    if ($value -like '*-----BEGIN*') { continue }   # inline PEM: nothing to check on disk
    if (-not (Test-Path -LiteralPath $value -PathType Leaf)) {
        Fail "$label file not found: $value"
    }
}

# --- Apply to this process, remembering previous values --------------------
$previous = @{}
foreach ($name in $settings.Keys) {
    $previous[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
    [Environment]::SetEnvironmentVariable($name, $settings[$name], 'Process')
}

Write-Host "Loaded $($settings.Count) settings from local-dev\env\auth.env:"
foreach ($name in $settings.Keys) {
    if (Test-Secret $name $settings[$name]) {
        Write-Host ("  {0} = <set, hidden>" -f $name)
    } else {
        Write-Host ("  {0} = {1}" -f $name, $settings[$name])
    }
}

# --- Run -------------------------------------------------------------------
$exitCode = 1
Push-Location -LiteralPath $ServiceDir
try {
    Write-Host "Starting auth-service (mvnw.cmd spring-boot:run) in $ServiceDir ..."
    & $Mvnw spring-boot:run @MavenArgs
    $exitCode = $LASTEXITCODE
} finally {
    Pop-Location
    foreach ($name in $previous.Keys) {
        [Environment]::SetEnvironmentVariable($name, $previous[$name], 'Process')
    }
}
exit $exitCode
