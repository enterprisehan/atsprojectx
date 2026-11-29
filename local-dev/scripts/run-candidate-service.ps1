#Requires -Version 5.1
<#
.SYNOPSIS
    Starts candidate-service locally with local-dev/env/candidate.env.

.DESCRIPTION
    Local development only. Loads KEY=value pairs from local-dev/env/candidate.env
    into this PowerShell process's environment, checks that the public-key file
    they point to exists, then runs services/candidate-service/mvnw.cmd
    spring-boot:run (Maven and the forked application inherit the variables).

    Secret values and PEM contents are never printed or written anywhere: any
    variable whose name contains PASSWORD, SECRET or PRIVATE_KEY, or whose value is
    inline PEM, is shown as <set, hidden>. Variables this script sets are restored
    to their previous values when Maven exits, so running it with
    "& .\run-candidate-service.ps1" does not leave them behind in your session.

    Any extra arguments are passed through to Maven, e.g.
        .\local-dev\scripts\run-candidate-service.ps1 -DskipTests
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
$EnvFile    = Join-Path $RepoRoot 'local-dev\env\candidate.env'
$ServiceDir = Join-Path $RepoRoot 'services\candidate-service'
$Mvnw       = Join-Path $ServiceDir 'mvnw.cmd'

if (-not (Test-Path -LiteralPath $EnvFile -PathType Leaf)) {
    Fail "Missing $EnvFile. Create it first (it is git-ignored)."
}
if (-not (Test-Path -LiteralPath $Mvnw -PathType Leaf)) {
    Fail "Missing Maven wrapper $Mvnw."
}

# --- Parse candidate.env (read only) ---------------------------------------
$settings = [ordered]@{}
$lineNumber = 0
foreach ($line in Get-Content -LiteralPath $EnvFile) {
    $lineNumber++
    $trimmed = $line.Trim()
    if ($trimmed -eq '' -or $trimmed.StartsWith('#')) { continue }

    $separator = $trimmed.IndexOf('=')
    if ($separator -lt 1) {
        Fail "candidate.env line ${lineNumber}: expected KEY=value."
    }
    $name  = $trimmed.Substring(0, $separator).Trim()
    $value = $trimmed.Substring($separator + 1).Trim()
    if ($name -notmatch '^[A-Za-z_][A-Za-z0-9_]*$') {
        Fail "candidate.env line ${lineNumber}: invalid variable name '$name'."
    }
    # Allow optional surrounding quotes.
    if ($value.Length -ge 2 -and (($value.StartsWith('"') -and $value.EndsWith('"')) -or
                                  ($value.StartsWith("'") -and $value.EndsWith("'")))) {
        $value = $value.Substring(1, $value.Length - 2)
    }
    $settings[$name] = $value
}

# --- Check the public-key file exists (never read or print it) -------------
foreach ($name in $RequiredKeyFiles.Keys) {
    $label = $RequiredKeyFiles[$name]
    if (-not $settings.Contains($name) -or [string]::IsNullOrWhiteSpace($settings[$name])) {
        Fail "$name ($label) is not set in candidate.env."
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

Write-Host "Loaded $($settings.Count) settings from local-dev\env\candidate.env:"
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
    Write-Host "Starting candidate-service (mvnw.cmd spring-boot:run) in $ServiceDir ..."
    & $Mvnw spring-boot:run @MavenArgs
    $exitCode = $LASTEXITCODE
} finally {
    Pop-Location
    foreach ($name in $previous.Keys) {
        [Environment]::SetEnvironmentVariable($name, $previous[$name], 'Process')
    }
}
exit $exitCode
