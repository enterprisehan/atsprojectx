<#
.SYNOPSIS
    Test suite for document-service Kubernetes manifests and local overlay.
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

Write-Host "Running document-service manifest validation tests..."
Write-Host ""

# 1. Manifest Files Exist
Invoke-Assertion "document-service manifest files exist in base and overlay" {
    $requiredFiles = @(
        'k8s/base/document-service/kustomization.yaml',
        'k8s/base/document-service/deployment.yaml',
        'k8s/base/document-service/service.yaml',
        'k8s/base/document-service/pvc.yaml',
        'k8s/overlays/local/document-service-sizing.yaml'
    )
    foreach ($f in $requiredFiles) {
        $path = Join-Path $RepositoryRoot $f
        if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
            throw "Missing required manifest file: $f"
        }
    }
}

# 2. Base kustomization inclusion
Invoke-Assertion "base kustomization.yaml includes document-service" {
    $baseKust = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\kustomization.yaml') -Raw
    if ($baseKust -notmatch '(?m)^\s*-\s*document-service\s*$') {
        throw "k8s/base/kustomization.yaml does not list document-service in resources"
    }
}

# 3. Local overlay kustomization inclusion
Invoke-Assertion "local overlay kustomization.yaml includes document-service-sizing patch" {
    $overlayKust = Get-Content -LiteralPath (Join-Path $K8sRoot 'overlays\local\kustomization.yaml') -Raw
    if ($overlayKust -notmatch '(?m)^\s*-\s*path:\s*document-service-sizing\.yaml\s*$') {
        throw "k8s/overlays/local/kustomization.yaml does not list document-service-sizing.yaml in patches"
    }
}

# 4. PVC definition in base
Invoke-Assertion "document-storage-pvc in base has no storage size or class and specifies ReadWriteOnce" {
    $pvcText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\document-service\pvc.yaml') -Raw
    if ($pvcText -notmatch '(?m)^\s*name:\s*document-storage-pvc\s*$') { throw "PVC name is not document-storage-pvc" }
    if ($pvcText -notmatch '(?m)^\s*-\s*ReadWriteOnce\s*$') { throw "PVC accessModes does not contain ReadWriteOnce" }
    if ($pvcText -notmatch '(?m)^\s*volumeMode:\s*Filesystem\s*$') { throw "PVC volumeMode is not Filesystem" }
    if ($pvcText -match '(?m)^\s*storage:\s*') { throw "base PVC must not specify a storage size (belongs in overlay)" }
    if ($pvcText -match '(?m)^\s*storageClassName:\s*') { throw "base PVC must not specify a storage class (belongs in overlay)" }
}

# 5. Local sizing patch defines 5Gi storage and container resources
Invoke-Assertion "local document-service-sizing patch sizes both container resources and 5Gi PVC" {
    $sizingText = Get-Content -LiteralPath (Join-Path $K8sRoot 'overlays\local\document-service-sizing.yaml') -Raw
    if ($sizingText -notmatch 'storage:\s*5Gi') { throw "document-storage-pvc storage is not sized to 5Gi" }
    if ($sizingText -notmatch 'memory:\s*256Mi') { throw "container memory request 256Mi missing" }
    if ($sizingText -notmatch 'memory:\s*768Mi') { throw "container memory limit 768Mi missing" }
    if ($sizingText -notmatch 'cpu:\s*100m') { throw "container cpu request 100m missing" }
    if ($sizingText -notmatch 'cpu:\s*"1"') { throw "container cpu limit '1' missing" }
}

# 6. Service Definition
Invoke-Assertion "document-service Service is ClusterIP on port 8085" {
    $svcText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\document-service\service.yaml') -Raw
    if ($svcText -notmatch 'type:\s*ClusterIP') { throw "Service type is not ClusterIP" }
    if ($svcText -notmatch 'port:\s*8085') { throw "Service port is not 8085" }
    if ($svcText -notmatch 'targetPort:\s*8085') { throw "Service targetPort is not 8085" }
    if ($svcText -notmatch 'app\.kubernetes\.io/name:\s*document-service') { throw "Service selector missing document-service" }
}

# 7. Deployment Security Context and Non-root enforcement
Invoke-Assertion "Deployment enforces restricted Pod Security Standard (non-root 10001, drop ALL, read-only root, seccomp RuntimeDefault, fsGroup 10001)" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\document-service\deployment.yaml') -Raw
    if ($depText -notmatch 'runAsNonRoot:\s*true') { throw "runAsNonRoot: true missing" }
    if ($depText -notmatch 'runAsUser:\s*10001') { throw "runAsUser: 10001 missing" }
    if ($depText -notmatch 'runAsGroup:\s*10001') { throw "runAsGroup: 10001 missing" }
    if ($depText -notmatch 'fsGroup:\s*10001') { throw "fsGroup: 10001 missing" }
    if ($depText -notmatch 'fsGroupChangePolicy:\s*OnRootMismatch') { throw "fsGroupChangePolicy: OnRootMismatch missing" }
    if ($depText -notmatch 'type:\s*RuntimeDefault') { throw "seccompProfile RuntimeDefault missing" }
    if ($depText -notmatch 'allowPrivilegeEscalation:\s*false') { throw "allowPrivilegeEscalation: false missing" }
    if ($depText -notmatch 'readOnlyRootFilesystem:\s*true') { throw "readOnlyRootFilesystem: true missing" }
    if ($depText -notmatch 'drop:\s*\r?\n\s*-\s*ALL') { throw "capabilities drop ALL missing" }
    if ($depText -notmatch 'automountServiceAccountToken:\s*false') { throw "automountServiceAccountToken: false missing" }
}

# 8. Image tag is explicit immutable commit SHA
Invoke-Assertion "Deployment uses explicit Git commit SHA image tag, not :local or :latest" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\document-service\deployment.yaml') -Raw
    if ($depText -match 'image:\s*talent-hiring/document-service:(latest|local)\b') {
        throw "Image tag must not be :local or :latest"
    }
    if ($depText -notmatch 'image:\s*talent-hiring/document-service:d9abb7fd500f4bd8ac48f12d0ae4cda91db31a12\b') {
        throw "Image tag does not match expected commit tag d9abb7fd500f4bd8ac48f12d0ae4cda91db31a12"
    }
}

# 9. Health & Readiness Probes
Invoke-Assertion "Deployment defines liveness and readiness probes on port 8085" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\document-service\deployment.yaml') -Raw
    if ($depText -notmatch 'startupProbe:') { throw "startupProbe missing" }
    if ($depText -notmatch 'livenessProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/actuator/health/liveness\s*\r?\n\s*port:\s*8085') {
        throw "livenessProbe on /actuator/health/liveness port 8085 missing"
    }
    if ($depText -notmatch 'readinessProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/actuator/health/readiness\s*\r?\n\s*port:\s*8085') {
        throw "readinessProbe on /actuator/health/readiness port 8085 missing"
    }
}

# 10. Database and Eureka configuration
Invoke-Assertion "Deployment configures PostgreSQL Service DNS and disables Eureka" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\document-service\deployment.yaml') -Raw
    if ($depText -notmatch 'jdbc:postgresql://postgres\.talent-hiring\.svc\.cluster\.local:5432/document_db') {
        throw "PostgreSQL service URL incorrect"
    }
    if ($depText -notmatch 'DOCUMENT_DB_USERNAME\s*\r?\n\s*value:\s*document_user') {
        throw "DOCUMENT_DB_USERNAME is not document_user"
    }
    if ($depText -notmatch 'name:\s*EUREKA_CLIENT_ENABLED\s*\r?\n\s*value:\s*"false"') {
        throw "EUREKA_CLIENT_ENABLED is not 'false'"
    }
}

# 11. Storage & Secret volume mounts
Invoke-Assertion "Deployment mounts document-storage PVC at /app/storage and projects only authorized Secret keys" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\document-service\deployment.yaml') -Raw
    if ($depText -notmatch 'mountPath:\s*/app/storage') { throw "/app/storage volume mount missing" }
    if ($depText -notmatch 'claimName:\s*document-storage-pvc') { throw "document-storage-pvc volume source missing" }
    if ($depText -notmatch 'secretName:\s*document-service-secrets') { throw "document-service-secrets source missing" }
    if ($depText -notmatch 'mountPath:\s*/tmp') { throw "/tmp emptyDir mount missing" }
    # Verify Secret keys projection items
    if ($depText -notmatch 'key:\s*auth_jwt_public_key\.pem') { throw "auth_jwt_public_key.pem projection missing" }
    if ($depText -notmatch 'key:\s*application_service_token_public_key\.pem') { throw "application_service_token_public_key.pem projection missing" }
    if ($depText -notmatch 'APPLICATION_SERVICE_TOKEN_PUBLIC_KEY\s*\r?\n\s*value:\s*/run/secrets/talent-hiring/application_service_token_public_key\.pem') {
        throw "APPLICATION_SERVICE_TOKEN_PUBLIC_KEY env var missing or incorrect"
    }
    if ($depText -notmatch 'key:\s*config__spring\.datasource\.password') { throw "config__spring.datasource.password projection missing" }
    if ($depText -notmatch 'key:\s*config__eureka-registry\.password') { throw "config__eureka-registry.password projection missing" }
    if ($depText -match 'private_key') { throw "Private keys must not be referenced in document-service" }
}

# 12. Rendered overlay validation via kubectl kustomize
Invoke-Assertion "kubectl kustomize k8s/overlays/local renders document-service with all overlay patches" {
    $rendered = & kubectl kustomize (Join-Path $K8sRoot 'overlays\local')
    if ($LASTEXITCODE -ne 0) { throw "kubectl kustomize failed with exit code $LASTEXITCODE" }
    $renderedText = @($rendered) -join "`n"
    if ($renderedText -notmatch 'kind:\s*Deployment[\s\S]*?name:\s*document-service') {
        throw "Rendered overlay does not contain Deployment document-service"
    }
    if ($renderedText -notmatch 'kind:\s*Service[\s\S]*?name:\s*document-service') {
        throw "Rendered overlay does not contain Service document-service"
    }
    if ($renderedText -notmatch 'kind:\s*PersistentVolumeClaim[\s\S]*?name:\s*document-storage-pvc[\s\S]*?storage:\s*5Gi') {
        throw "Rendered overlay does not contain PersistentVolumeClaim document-storage-pvc sized to 5Gi"
    }
}

Write-Host ""
if ($Failed -gt 0) {
    Write-Host "Result: FAILED ($Failed failed, $Passed passed)"
    exit 1
}
Write-Host "Result: PASSED ($Passed checks)"
exit 0
