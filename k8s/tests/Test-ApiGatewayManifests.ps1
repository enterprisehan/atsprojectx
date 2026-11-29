<#
.SYNOPSIS
    Test suite for api-gateway Kubernetes manifests and local overlay.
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

Write-Host "Running api-gateway manifest validation tests..."
Write-Host ""

# 1. Manifest Files Exist
Invoke-Assertion "api-gateway manifest files exist in base and overlay" {
    $requiredFiles = @(
        'k8s/base/api-gateway/kustomization.yaml',
        'k8s/base/api-gateway/deployment.yaml',
        'k8s/base/api-gateway/service.yaml',
        'k8s/overlays/local/api-gateway-sizing.yaml'
    )
    foreach ($f in $requiredFiles) {
        $path = Join-Path $RepositoryRoot $f
        if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
            throw "Missing required manifest file: $f"
        }
    }
}

# 2. Base kustomization inclusion
Invoke-Assertion "base kustomization.yaml includes api-gateway" {
    $baseKust = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\kustomization.yaml') -Raw
    if ($baseKust -notmatch '(?m)^\s*-\s*api-gateway\s*$') {
        throw "k8s/base/kustomization.yaml does not list api-gateway in resources"
    }
}

# 3. Local overlay kustomization inclusion
Invoke-Assertion "local overlay kustomization.yaml includes api-gateway-sizing patch" {
    $overlayKust = Get-Content -LiteralPath (Join-Path $K8sRoot 'overlays\local\kustomization.yaml') -Raw
    if ($overlayKust -notmatch '(?m)^\s*-\s*path:\s*api-gateway-sizing\.yaml\s*$') {
        throw "k8s/overlays/local/kustomization.yaml does not list api-gateway-sizing.yaml in patches"
    }
}

# 4. Service Definition
Invoke-Assertion "api-gateway Service is ClusterIP on ports 8080 (http) and 8091 (management)" {
    $svcText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\api-gateway\service.yaml') -Raw
    if ($svcText -notmatch 'type:\s*ClusterIP') { throw "Service type is not ClusterIP" }
    if ($svcText -notmatch 'port:\s*8080') { throw "Service port 8080 missing" }
    if ($svcText -notmatch 'port:\s*8091') { throw "Service port 8091 missing" }
    if ($svcText -notmatch 'targetPort:\s*8080') { throw "Service targetPort 8080 missing" }
    if ($svcText -notmatch 'targetPort:\s*8091') { throw "Service targetPort 8091 missing" }
    if ($svcText -notmatch 'app\.kubernetes\.io/name:\s*api-gateway') { throw "Service selector missing api-gateway" }
}

# 5. Stateless gateway (No PVC required)
Invoke-Assertion "api-gateway does not define or require a PersistentVolumeClaim" {
    $pvcFile = Join-Path $K8sRoot 'base\api-gateway\pvc.yaml'
    if (Test-Path -LiteralPath $pvcFile) {
        throw "api-gateway is stateless and must not declare a persistentVolumeClaim"
    }
}

# 6. Local sizing patch defines container resources
Invoke-Assertion "local api-gateway-sizing patch sizes container resources (requests: 100m/256Mi, limits: 1/768Mi)" {
    $sizingText = Get-Content -LiteralPath (Join-Path $K8sRoot 'overlays\local\api-gateway-sizing.yaml') -Raw
    if ($sizingText -notmatch 'memory:\s*256Mi') { throw "container memory request 256Mi missing" }
    if ($sizingText -notmatch 'memory:\s*768Mi') { throw "container memory limit 768Mi missing" }
    if ($sizingText -notmatch 'cpu:\s*100m') { throw "container cpu request 100m missing" }
    if ($sizingText -notmatch 'cpu:\s*"1"') { throw "container cpu limit '1' missing" }
}

# 7. Deployment Security Context and Non-root enforcement
Invoke-Assertion "Deployment enforces restricted Pod Security Standard (non-root 10001, drop ALL, read-only root, seccomp RuntimeDefault, fsGroup 10001)" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\api-gateway\deployment.yaml') -Raw
    if ($depText -notmatch 'runAsNonRoot:\s*true') { throw "runAsNonRoot: true missing" }
    if ($depText -notmatch 'runAsUser:\s*10001') { throw "runAsUser: 10001 missing" }
    if ($depText -notmatch 'runAsGroup:\s*10001') { throw "runAsGroup: 10001 missing" }
    if ($depText -notmatch 'fsGroup:\s*10001') { throw "fsGroup: 10001 missing" }
    if ($depText -notmatch 'fsGroupChangePolicy:\s*OnRootMismatch') { throw "fsGroupChangePolicy: OnRootMismatch missing" }
    if ($depText -notmatch 'type:\s*RuntimeDefault') { throw "seccompProfile type RuntimeDefault missing" }
    if ($depText -notmatch 'allowPrivilegeEscalation:\s*false') { throw "allowPrivilegeEscalation: false missing" }
    if ($depText -notmatch 'readOnlyRootFilesystem:\s*true') { throw "readOnlyRootFilesystem: true missing" }
    if ($depText -notmatch 'drop:\s*\r?\n\s*-\s*ALL') { throw "capabilities drop ALL missing" }
}

# 8. Pod Probes hit port 8091 /actuator/health
Invoke-Assertion "Deployment configures startup, readiness, and liveness probes on port 8091" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\api-gateway\deployment.yaml') -Raw
    if ($depText -notmatch 'startupProbe:') { throw "startupProbe missing" }
    if ($depText -notmatch 'readinessProbe:') { throw "readinessProbe missing" }
    if ($depText -notmatch 'livenessProbe:') { throw "livenessProbe missing" }
    if ($depText -notmatch 'path:\s*/actuator/health') { throw "probe path /actuator/health missing" }
    if ($depText -notmatch 'port:\s*8091') { throw "probe port 8091 missing" }
}

# 9. Pod Hardening (No service account token, no service links)
Invoke-Assertion "Deployment disables automountServiceAccountToken and service links" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\api-gateway\deployment.yaml') -Raw
    if ($depText -notmatch 'automountServiceAccountToken:\s*false') { throw "automountServiceAccountToken: false missing" }
    if ($depText -notmatch 'enableServiceLinks:\s*false') { throw "enableServiceLinks: false missing" }
    if ($depText -notmatch 'terminationGracePeriodSeconds:\s*45') { throw "terminationGracePeriodSeconds: 45 missing" }
}

# 10. Container image uses commit SHA
Invoke-Assertion "Deployment image uses explicit commit SHA tag" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\api-gateway\deployment.yaml') -Raw
    if ($depText -match 'image:\s*talent-hiring/api-gateway:(latest|local)') {
        throw "Image tag must not be :latest or :local"
    }
    if ($depText -notmatch 'image:\s*talent-hiring/api-gateway:f69fb59a7169847da89bb1e59f8f3ea454485676\s') {
        throw "Image tag does not match expected commit tag f69fb59a7169847da89bb1e59f8f3ea454485676"
    }
    if ($depText -notmatch 'Expected digest:\s*sha256:754973302b00b01db89ff283c858841967c6cffe208caff8adb3280a7d9efe1d\s') {
        throw "Provenance does not record the expected image digest sha256:754973302b00b01db89ff283c858841967c6cffe208caff8adb3280a7d9efe1d"
    }
}

# 11. Upstream Service URLs configured via Kubernetes Service DNS
Invoke-Assertion "Deployment configures upstream microservices via cluster DNS" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\api-gateway\deployment.yaml') -Raw
    $expectedUrls = @(
        'http://auth-service.talent-hiring.svc.cluster.local:8081',
        'http://job-service.talent-hiring.svc.cluster.local:8082',
        'http://candidate-service.talent-hiring.svc.cluster.local:8083',
        'http://application-service.talent-hiring.svc.cluster.local:8084',
        'http://document-service.talent-hiring.svc.cluster.local:8085',
        'http://interview-service.talent-hiring.svc.cluster.local:8086',
        'http://offer-service.talent-hiring.svc.cluster.local:8087'
    )
    foreach ($url in $expectedUrls) {
        if ($depText -notmatch [regex]::Escape($url)) {
            throw "Expected upstream URL missing: $url"
        }
    }
}

# 12. Eureka and Discovery Disabled
Invoke-Assertion "Deployment disables Eureka client and discovery mode for static K8s DNS routing" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\api-gateway\deployment.yaml') -Raw
    if ($depText -notmatch 'EUREKA_CLIENT_ENABLED') { throw "EUREKA_CLIENT_ENABLED env missing" }
    if ($depText -notmatch 'GATEWAY_DISCOVERY_ENABLED') { throw "GATEWAY_DISCOVERY_ENABLED env missing" }
    if ($depText -notmatch 'GATEWAY_FRONTEND_LOCATION') { throw "GATEWAY_FRONTEND_LOCATION env missing" }
}

# 13. Writable tmp directory
Invoke-Assertion "Deployment mounts emptyDir volume on /tmp" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\api-gateway\deployment.yaml') -Raw
    if ($depText -notmatch 'mountPath:\s*/tmp') { throw "mountPath /tmp missing" }
    if ($depText -notmatch 'sizeLimit:\s*64Mi') { throw "sizeLimit 64Mi missing" }
}

# 14. Offline Kustomize Build
Invoke-Assertion "kubectl kustomize k8s/overlays/local renders api-gateway resources" {
    $rendered = & kubectl kustomize (Join-Path $K8sRoot 'overlays\local')
    if ($LASTEXITCODE -ne 0) {
        throw "kubectl kustomize failed with exit code $LASTEXITCODE"
    }
    $renderedText = @($rendered) -join "`n"
    if ($renderedText -notmatch 'name:\s*api-gateway') {
        throw "Rendered overlay does not contain api-gateway"
    }
    if ($renderedText -notmatch 'app\.kubernetes\.io/environment:\s*local') {
        throw "Rendered overlay missing environment: local label"
    }
    if ($renderedText -notmatch 'name:\s*api-gateway[\s\S]*?resources:\s*\r?\n\s*limits:\s*\r?\n\s*cpu:\s*"1"\s*\r?\n\s*memory:\s*768Mi[\s\S]*?requests:\s*\r?\n\s*cpu:\s*100m\s*\r?\n\s*memory:\s*256Mi') {
        throw "Rendered overlay does not size api-gateway container correctly"
    }
}

Write-Host ""
Write-Host "Result: $Passed passed, $Failed failed."

if ($Failed -gt 0) {
    exit 1
}
exit 0
