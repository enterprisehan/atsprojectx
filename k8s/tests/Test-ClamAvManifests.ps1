<#
.SYNOPSIS
    Test suite for the ClamAV scanner: image definition, Kubernetes manifests and
    local overlay, and the Docker Compose services. Offline: renders with
    kubectl kustomize and docker compose config; touches no cluster or container.
#>
[CmdletBinding()]
param(
    [string] $RepositoryRoot = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

if ($RepositoryRoot -eq '') { $RepositoryRoot = Join-Path $PSScriptRoot '..\..' }
$RepositoryRoot = (Resolve-Path -LiteralPath $RepositoryRoot).Path
$K8sRoot = Join-Path $RepositoryRoot 'k8s'
$ImageRoot = Join-Path $RepositoryRoot 'services/clamav'

$Passed = 0
$Failed = 0

function Invoke-Assertion([string] $Description, [scriptblock] $Block) {
    try {
        & $Block
        Write-Host "PASS  $Description"
        $script:Passed++
    } catch {
        Write-Host "FAIL  $Description"
        Write-Host "      $($_.Exception.Message)"
        $script:Failed++
    }
}

function Read-Text([string] $RelativePath) {
    return Get-Content -LiteralPath (Join-Path $RepositoryRoot $RelativePath) -Raw
}

# YAML without its comment lines: prose in comments must not satisfy or fail a check.
function Read-Yaml([string] $RelativePath) {
    return ((Read-Text $RelativePath) -split "`r?`n" | Where-Object { $_ -notmatch '^\s*#' }) -join "`n"
}

# A property of a parsed JSON object, or $null when absent (StrictMode-safe).
function Get-Prop($Object, [string] $Name) {
    if ($null -eq $Object -or -not ($Object.PSObject.Properties.Name -contains $Name)) { return $null }
    return $Object.$Name
}

function Get-Names($Object) {
    if ($null -eq $Object) { return @() }
    return @($Object.PSObject.Properties.Name)
}

function Get-Count([string] $Text, [string] $Pattern) {
    return ([regex]::Matches($Text, $Pattern)).Count
}

Write-Host "Running ClamAV image, manifest and Compose validation tests..."
Write-Host ""

# ------------------------------------------------------------------ image

Invoke-Assertion "image files exist" {
    foreach ($f in @('Dockerfile', '.dockerignore', 'src/main/clamd.conf', 'src/main/freshclam.conf', 'src/main/update-signatures.sh', 'src/main/clamd-ping.sh')) {
        if (-not (Test-Path -LiteralPath (Join-Path $ImageRoot $f) -PathType Leaf)) { throw "Missing services/clamav/$f" }
    }
}

Invoke-Assertion "Dockerfile pins the base by digest, runs as 100:101 via tini, never /init" {
    $dockerfile = Read-Text 'services/clamav/Dockerfile'
    if ($dockerfile -notmatch '(?m)^FROM clamav/clamav:[0-9.]+@sha256:[0-9a-f]{64}\s*$') { throw "FROM is not a digest-pinned clamav/clamav image" }
    if ($dockerfile -notmatch '(?m)^USER 100:101\s*$') { throw "USER 100:101 missing" }
    if ($dockerfile -notmatch '(?m)^ENTRYPOINT \["/sbin/tini", "--"\]\s*$') { throw "ENTRYPOINT must be tini" }
    if ($dockerfile -match '(?m)^(ENTRYPOINT|CMD).*"/init"') { throw "the root-only /init entrypoint must not be used" }
    if ($dockerfile -notmatch '(?m)^\s*CMD \["/usr/local/bin/clamd-ping"\]') { throw "HEALTHCHECK must use clamd-ping" }
}

Invoke-Assertion "clamd.conf: TCP 3310 only, no User/LocalSocket/LogFile, 10 MB streams, reload without pause" {
    $conf = Read-Text 'services/clamav/src/main/clamd.conf'
    if ($conf -notmatch '(?m)^TCPSocket 3310\s*$') { throw "TCPSocket 3310 missing" }
    foreach ($forbidden in @('User', 'LocalSocket', 'LogFile')) {
        if ($conf -match "(?m)^$forbidden\s") { throw "$forbidden must not be set (non-root, read-only root filesystem)" }
    }
    if ($conf -notmatch '(?m)^StreamMaxLength (1[1-9]|[2-9][0-9])M\s*$') { throw "StreamMaxLength must exceed the 10 MB resume limit" }
    if ($conf -notmatch '(?m)^ConcurrentDatabaseReload yes\s*$') { throw "ConcurrentDatabaseReload yes missing" }
    if ($conf -notmatch '(?m)^SelfCheck \d+\s*$') { throw "SelfCheck missing (clamd must pick up new signatures itself)" }
    if ($conf -notmatch '(?m)^PidFile /tmp/') { throw "PidFile must be under /tmp" }
}

Invoke-Assertion "freshclam.conf: official mirror over HTTPS, at most hourly, never notifies clamd" {
    $conf = Read-Text 'services/clamav/src/main/freshclam.conf'
    if ($conf -notmatch '(?m)^DatabaseMirror database\.clamav\.net\s*$') { throw "DatabaseMirror database.clamav.net missing" }
    if ($conf -match '(?m)^NotifyClamd') { throw "NotifyClamd must not be set (the updaters cannot reach clamd)" }
    $checks = [regex]::Match($conf, '(?m)^Checks (\d+)')
    if (-not $checks.Success -or [int]$checks.Groups[1].Value -gt 24) { throw "Checks must be set and at most 24 per day" }
    if ($conf -notmatch '(?m)^PidFile /tmp/') { throw "PidFile must be under /tmp" }
}

Invoke-Assertion "update-signatures fails without a complete database (clamd never starts empty)" {
    $script = Read-Text 'services/clamav/src/main/update-signatures.sh'
    if ($script -notmatch '(?m)^set -eu') { throw "set -eu missing" }
    if ($script -notmatch '(?m)^has main && has daily && has bytecode\s*$') { throw "final database completeness check missing" }
}

# ---------------------------------------------------------- Kubernetes

Invoke-Assertion "manifest files exist; base and local overlay include clamav" {
    foreach ($f in @('k8s/base/clamav/kustomization.yaml', 'k8s/base/clamav/deployment.yaml', 'k8s/base/clamav/service.yaml',
                     'k8s/base/clamav/pvc.yaml', 'k8s/base/clamav/networkpolicy.yaml', 'k8s/overlays/local/clamav-sizing.yaml')) {
        if (-not (Test-Path -LiteralPath (Join-Path $RepositoryRoot $f) -PathType Leaf)) { throw "Missing $f" }
    }
    if ((Read-Text 'k8s/base/kustomization.yaml') -notmatch '(?m)^\s*-\s*clamav\s*$') { throw "base kustomization does not list clamav" }
    if ((Read-Text 'k8s/overlays/local/kustomization.yaml') -notmatch '(?m)^\s*-\s*path:\s*clamav-sizing\.yaml\s*$') { throw "local overlay does not patch clamav-sizing.yaml" }
    $kust = Read-Text 'k8s/base/clamav/kustomization.yaml'
    foreach ($r in @('deployment.yaml', 'service.yaml', 'pvc.yaml', 'networkpolicy.yaml')) {
        if ($kust -notmatch "(?m)^\s*-\s*$([regex]::Escape($r))\s*$") { throw "clamav kustomization does not list $r" }
    }
}

Invoke-Assertion "Deployment meets Pod Security 'restricted' for the pod and all three containers" {
    $dep = Read-Yaml 'k8s/base/clamav/deployment.yaml'
    foreach ($p in @('automountServiceAccountToken:\s*false', 'enableServiceLinks:\s*false', 'runAsUser:\s*100\b',
                     'runAsGroup:\s*101\b', 'fsGroup:\s*101\b', 'type:\s*RuntimeDefault', 'type:\s*Recreate')) {
        if ($dep -notmatch $p) { throw "missing $p" }
    }
    if ((Get-Count $dep 'runAsNonRoot:\s*true') -ne 4) { throw "runAsNonRoot: true must be set on the pod and all 3 containers" }
    if ((Get-Count $dep 'readOnlyRootFilesystem:\s*true') -ne 3) { throw "readOnlyRootFilesystem: true must be set on all 3 containers" }
    if ((Get-Count $dep 'allowPrivilegeEscalation:\s*false') -ne 3) { throw "allowPrivilegeEscalation: false must be set on all 3 containers" }
    if ((Get-Count $dep '(?m)^\s*-\s*ALL\s*$') -ne 3) { throw "all 3 containers must drop ALL capabilities" }
    foreach ($forbidden in @('privileged:\s*true', 'hostPath', 'hostNetwork', 'hostPID', 'runAsUser:\s*0\b', 'add:')) {
        if ($dep -match $forbidden) { throw "forbidden: $forbidden" }
    }
}

Invoke-Assertion "Deployment uses the pinned local image, never /init, no Secrets" {
    $dep = Read-Yaml 'k8s/base/clamav/deployment.yaml'
    if ((Get-Count $dep '(?m)^\s*image:\s*talent-hiring/clamav:\d+\.\d+\.\d+-th\d+\s*$') -ne 3) { throw "all 3 containers must use talent-hiring/clamav:<version>-th<n>" }
    if ($dep -match 'image:.*:(latest|local)\s*$') { throw ":latest/:local tags are not allowed" }
    if ($dep -match '"/init"') { throw "the root-only /init entrypoint must not be used" }
    if ($dep -match 'secretKeyRef|secretName|kind:\s*Secret') { throw "the scanner needs no Secret" }
    if ($dep -notmatch 'command:\s*\["update-signatures"\]') { throw "init container must run update-signatures" }
    if ($dep -notmatch 'command:\s*\["freshclam", "--daemon", "--foreground"') { throw "freshclam sidecar must run as a foreground daemon" }
}

Invoke-Assertion "clamd has startup, readiness and liveness probes on clamd-ping; writable paths are volumes" {
    $dep = Read-Yaml 'k8s/base/clamav/deployment.yaml'
    foreach ($probe in @('startupProbe', 'readinessProbe', 'livenessProbe')) {
        if ($dep -notmatch "$probe\:\s*\r?\n\s*exec:\s*\r?\n\s*command:\s*\[`"/usr/local/bin/clamd-ping`"\]") { throw "$probe must exec clamd-ping" }
    }
    if ($dep -notmatch 'claimName:\s*clamav-signatures-pvc') { throw "signatures PVC missing" }
    if ((Get-Count $dep 'mountPath:\s*/var/lib/clamav') -ne 3) { throw "/var/lib/clamav must be mounted in all 3 containers" }
    if ((Get-Count $dep 'mountPath:\s*/tmp') -ne 3) { throw "/tmp must be mounted in all 3 containers" }
    if ((Get-Count $dep 'sizeLimit:') -ne 2) { throw "both emptyDirs need a sizeLimit" }
}

Invoke-Assertion "Service is ClusterIP on 3310 only" {
    $svc = Read-Yaml 'k8s/base/clamav/service.yaml'
    if ($svc -notmatch 'type:\s*ClusterIP') { throw "Service must be ClusterIP" }
    if ($svc -notmatch 'port:\s*3310') { throw "port 3310 missing" }
    if ($svc -match 'nodePort|LoadBalancer|NodePort') { throw "Service must not be exposed outside the cluster" }
}

Invoke-Assertion "NetworkPolicy: ingress only from document-service on 3310; egress only DNS and public HTTPS" {
    $np = Read-Yaml 'k8s/base/clamav/networkpolicy.yaml'
    if ($np -notmatch '(?s)policyTypes:\s*\r?\n\s*-\s*Ingress\s*\r?\n\s*-\s*Egress') { throw "both Ingress and Egress must be restricted" }
    $ingress = [regex]::Match($np, '(?s)ingress:(.*?)\r?\n\s*egress:').Groups[1].Value
    if ((Get-Count $ingress 'app\.kubernetes\.io/name:') -ne 1 -or $ingress -notmatch 'app\.kubernetes\.io/name:\s*document-service') { throw "ingress must admit exactly document-service" }
    if ($ingress -match 'namespaceSelector|ipBlock') { throw "ingress must not admit other namespaces or address blocks" }
    if ((Get-Count $ingress 'port:') -ne 1 -or $ingress -notmatch 'port:\s*3310') { throw "ingress must allow only port 3310" }
    $egress = [regex]::Match($np, '(?s)\r?\n\s*egress:(.*)$').Groups[1].Value
    if ($egress -notmatch 'k8s-app:\s*kube-dns') { throw "egress DNS rule must target kube-dns" }
    $ports = [regex]::Matches($egress, 'port:\s*(\d+)') | ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique
    if ((@($ports) -join ',') -ne '443,53') { throw "egress ports must be exactly 53 and 443 (found $(@($ports) -join ','))" }
    foreach ($cidr in @('10\.0\.0\.0/8', '172\.16\.0\.0/12', '192\.168\.0\.0/16', '169\.254\.0\.0/16')) {
        if ($egress -notmatch "-\s*$cidr") { throw "HTTPS egress must exclude $cidr" }
    }
}

Invoke-Assertion "local sizing: clamd 1536Mi/3Gi (approved), updaters capped at 1Gi, 1Gi signature volume" {
    $sizing = Read-Yaml 'k8s/overlays/local/clamav-sizing.yaml'
    if ($sizing -notmatch '(?s)name:\s*clamd\s*\r?\n\s*resources:\s*\r?\n\s*requests:\s*\r?\n\s*cpu:\s*\S+\s*\r?\n\s*memory:\s*1536Mi\s*\r?\n\s*limits:\s*\r?\n\s*cpu:\s*\S+\s*\r?\n\s*memory:\s*3Gi') { throw "clamd must request 1536Mi and be limited to 3Gi" }
    foreach ($c in @('signatures', 'freshclam')) {
        if ($sizing -notmatch "(?s)name:\s*$c\s*\r?\n\s*resources:.*?limits:\s*\r?\n\s*cpu:\s*\S+\s*\r?\n\s*memory:\s*1Gi") { throw "$c must be limited to 1Gi" }
    }
    if ($sizing -notmatch 'storage:\s*1Gi') { throw "signature PVC must be 1Gi" }
}

Invoke-Assertion "document-service knows the scanner; neither resume-upload flag is enabled anywhere" {
    $doc = Read-Text 'k8s/base/document-service/deployment.yaml'
    if ($doc -notmatch 'CLAMAV_HOST\s*\r?\n\s*value:\s*clamav\.talent-hiring\.svc\.cluster\.local') { throw "document-service CLAMAV_HOST missing" }
    $rendered = @(& kubectl kustomize (Join-Path $K8sRoot 'overlays\local')) -join "`n"
    if ($LASTEXITCODE -ne 0) { throw "kubectl kustomize failed with exit code $LASTEXITCODE" }
    if ($rendered -match '(INTERNAL_RESUME_UPLOAD_ENABLED|RESUME_UPLOAD_RELAY_ENABLED)\s*\r?\n\s*value:\s*"?true') { throw "a resume-upload flag is enabled in the rendered manifests" }
}

Invoke-Assertion "kubectl kustomize k8s/overlays/local renders all ClamAV objects with overlay sizes" {
    $rendered = @(& kubectl kustomize (Join-Path $K8sRoot 'overlays\local')) -join "`n"
    if ($LASTEXITCODE -ne 0) { throw "kubectl kustomize failed with exit code $LASTEXITCODE" }
    foreach ($kind in @('Deployment', 'Service', 'NetworkPolicy')) {
        if ($rendered -notmatch "kind:\s*$kind\s*\r?\n\s*metadata:[\s\S]*?\r?\n\s*name:\s*clamav\s*\r?\n") { throw "rendered overlay lacks $kind clamav" }
    }
    if ($rendered -notmatch 'name:\s*clamav-signatures-pvc[\s\S]*?storage:\s*1Gi') { throw "rendered PVC clamav-signatures-pvc lacks its 1Gi size" }
    if ($rendered -notmatch 'memory:\s*3Gi') { throw "rendered clamd lacks its 3Gi limit" }
}

# ------------------------------------------------------------- Compose

$composeJson = $null
Invoke-Assertion "docker compose config renders" {
    Push-Location $RepositoryRoot
    try {
        $json = & docker compose config --format json 2>$null
        if ($LASTEXITCODE -ne 0) { throw "docker compose config failed with exit code $LASTEXITCODE" }
        $script:composeJson = (@($json) -join "`n") | ConvertFrom-Json
    } finally {
        Pop-Location
    }
}

Invoke-Assertion "Compose ClamAV services: non-root, read-only, no capabilities, no ports" {
    if ($null -eq $composeJson) { throw "compose config unavailable" }
    foreach ($name in @('clamav-signatures', 'clamav', 'clamav-freshclam')) {
        $svc = $composeJson.services.$name
        if ($null -eq $svc) { throw "service $name missing" }
        if ($svc.user -ne '100:101') { throw "$name must run as 100:101" }
        if ($svc.read_only -ne $true) { throw "$name must have a read-only root filesystem" }
        if (@($svc.cap_drop) -notcontains 'ALL') { throw "$name must drop ALL capabilities" }
        if (@($svc.security_opt) -notcontains 'no-new-privileges:true') { throw "$name must set no-new-privileges" }
        if ($svc.PSObject.Properties.Name -contains 'ports' -and @($svc.ports).Count -gt 0) { throw "$name must publish no ports" }
        if ($null -eq $svc.mem_limit) { throw "$name needs a memory limit" }
    }
    if ([int64]$composeJson.services.clamav.mem_limit -ne 3GB) { throw "clamav mem_limit must be 3g" }
    if ([int64]$composeJson.services.clamav.mem_reservation -ne 1536MB) { throw "clamav mem_reservation must be 1536m" }
    if (@($composeJson.services.clamav.healthcheck.test) -notcontains '/usr/local/bin/clamd-ping') { throw "clamav health check must use clamd-ping" }
}

Invoke-Assertion "Compose networks: only document-service reaches clamd; clamd has no egress; only the updaters do" {
    if ($null -eq $composeJson) { throw "compose config unavailable" }
    if ($composeJson.networks.scanner.internal -ne $true) { throw "network scanner must be internal" }
    if ($composeJson.networks.'scanner-egress'.PSObject.Properties.Name -contains 'internal' -and $composeJson.networks.'scanner-egress'.internal -eq $true) { throw "scanner-egress must allow egress" }
    $clamdNets = Get-Names (Get-Prop $composeJson.services.clamav 'networks')
    if (($clamdNets -join ',') -ne 'scanner') { throw "clamav must be on network scanner only (found $($clamdNets -join ','))" }
    foreach ($name in @('clamav-signatures', 'clamav-freshclam')) {
        $nets = Get-Names (Get-Prop $composeJson.services.$name 'networks')
        if (($nets -join ',') -ne 'scanner-egress') { throw "$name must be on network scanner-egress only (found $($nets -join ','))" }
    }
    foreach ($svcName in $composeJson.services.PSObject.Properties.Name) {
        $nets = Get-Names (Get-Prop $composeJson.services.$svcName 'networks')
        if ($nets -contains 'scanner' -and @('clamav', 'document-service') -notcontains $svcName) { throw "$svcName must not join network scanner" }
        if ($nets -contains 'scanner-egress' -and @('clamav-signatures', 'clamav-freshclam') -notcontains $svcName) { throw "$svcName must not join network scanner-egress" }
    }
    if ((Get-Names (Get-Prop $composeJson.services.'document-service' 'networks')) -notcontains 'scanner') { throw "document-service must join network scanner" }
}

Invoke-Assertion "Compose: clamd waits for signatures; resume-upload flags stay disabled" {
    if ($null -eq $composeJson) { throw "compose config unavailable" }
    if ($composeJson.services.clamav.depends_on.'clamav-signatures'.condition -ne 'service_completed_successfully') { throw "clamav must wait for clamav-signatures to complete" }
    if ($composeJson.services.'document-service'.environment.CLAMAV_HOST -ne 'clamav') { throw "document-service CLAMAV_HOST must be clamav" }
    foreach ($pair in @(@('document-service', 'INTERNAL_RESUME_UPLOAD_ENABLED'), @('application-service', 'RESUME_UPLOAD_RELAY_ENABLED'))) {
        $value = Get-Prop (Get-Prop $composeJson.services.($pair[0]) 'environment') $pair[1]
        if ($null -ne $value -and "$value" -ne 'false') { throw "$($pair[1]) must not be enabled in Compose" }
    }
}

Write-Host ""
if ($Failed -gt 0) {
    Write-Host "Result: FAILED ($Failed failed, $Passed passed)"
    exit 1
}
Write-Host "Result: PASSED ($Passed checks)"
exit 0
