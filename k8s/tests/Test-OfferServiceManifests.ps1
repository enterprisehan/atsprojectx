<#
.SYNOPSIS
    Test suite for offer-service Kubernetes manifests and local overlay.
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

Write-Host "Running offer-service manifest validation tests..."
Write-Host ""

# 1. Manifest Files Exist
Invoke-Assertion "offer-service manifest files exist in base and overlay" {
    $requiredFiles = @(
        'k8s/base/offer-service/kustomization.yaml',
        'k8s/base/offer-service/deployment.yaml',
        'k8s/base/offer-service/service.yaml',
        'k8s/overlays/local/offer-service-sizing.yaml'
    )
    foreach ($f in $requiredFiles) {
        $path = Join-Path $RepositoryRoot $f
        if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
            throw "Missing required manifest file: $f"
        }
    }
}

# 2. Base kustomization inclusion
Invoke-Assertion "base kustomization.yaml includes offer-service" {
    $baseKust = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\kustomization.yaml') -Raw
    if ($baseKust -notmatch '(?m)^\s*-\s*offer-service\s*$') {
        throw "k8s/base/kustomization.yaml does not list offer-service in resources"
    }
}

# 3. Local overlay kustomization inclusion
Invoke-Assertion "local overlay kustomization.yaml includes offer-service-sizing patch" {
    $overlayKust = Get-Content -LiteralPath (Join-Path $K8sRoot 'overlays\local\kustomization.yaml') -Raw
    if ($overlayKust -notmatch '(?m)^\s*-\s*path:\s*offer-service-sizing\.yaml\s*$') {
        throw "k8s/overlays/local/kustomization.yaml does not list offer-service-sizing.yaml in patches"
    }
}

# 4. Service Definition
Invoke-Assertion "offer-service Service is ClusterIP on port 8087" {
    $svcText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\offer-service\service.yaml') -Raw
    if ($svcText -notmatch 'type:\s*ClusterIP') { throw "Service type is not ClusterIP" }
    if ($svcText -notmatch 'port:\s*8087') { throw "Service port is not 8087" }
    if ($svcText -notmatch 'targetPort:\s*8087') { throw "Service targetPort is not 8087" }
    if ($svcText -notmatch 'app\.kubernetes\.io/name:\s*offer-service') { throw "Service selector missing offer-service" }
}

# 5. Stateless microservice (No PVC required)
Invoke-Assertion "offer-service does not define or require a PersistentVolumeClaim" {
    $pvcFile = Join-Path $K8sRoot 'base\offer-service\pvc.yaml'
    if (Test-Path -LiteralPath $pvcFile) {
        throw "offer-service is stateless and must not declare a persistentVolumeClaim"
    }
}

# 6. Local sizing patch defines container resources
Invoke-Assertion "local offer-service-sizing patch sizes container resources (requests: 100m/256Mi, limits: 1/768Mi)" {
    $sizingText = Get-Content -LiteralPath (Join-Path $K8sRoot 'overlays\local\offer-service-sizing.yaml') -Raw
    if ($sizingText -notmatch 'memory:\s*256Mi') { throw "container memory request 256Mi missing" }
    if ($sizingText -notmatch 'memory:\s*768Mi') { throw "container memory limit 768Mi missing" }
    if ($sizingText -notmatch 'cpu:\s*100m') { throw "container cpu request 100m missing" }
    if ($sizingText -notmatch 'cpu:\s*"1"') { throw "container cpu limit '1' missing" }
}

# 7. Deployment Security Context and Non-root enforcement
Invoke-Assertion "Deployment enforces restricted Pod Security Standard (non-root 10001, drop ALL, read-only root, seccomp RuntimeDefault, fsGroup 10001)" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\offer-service\deployment.yaml') -Raw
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
    if ($depText -notmatch 'enableServiceLinks:\s*false') { throw "enableServiceLinks: false missing" }
}

# 8. Image tag is explicit immutable commit SHA
Invoke-Assertion "Deployment uses explicit Git commit SHA image tag, not :local or :latest" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\offer-service\deployment.yaml') -Raw
    if ($depText -match 'image:\s*talent-hiring/offer-service:(latest|local)\b') {
        throw "Image tag must not be :local or :latest"
    }
    if ($depText -notmatch 'image:\s*talent-hiring/offer-service:d2ce6c1a14edec7e0df1a69775e194d00d5d9119\s') {
        throw "Image tag does not match expected commit tag d2ce6c1a14edec7e0df1a69775e194d00d5d9119"
    }
    if ($depText -notmatch 'Expected digest:\s*sha256:d3cef050b4623c0c561b8d8b4cf19be14bd5c9a8703a522383570df058668963\s') {
        throw "Provenance does not record the expected image digest sha256:d3cef050b4623c0c561b8d8b4cf19be14bd5c9a8703a522383570df058668963"
    }
}

# 9. Health & Readiness Probes targeting /actuator/health
Invoke-Assertion "Deployment defines startup, readiness, and liveness probes targeting /actuator/health on port 8087" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\offer-service\deployment.yaml') -Raw
    if ($depText -notmatch 'startupProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/actuator/health\s*\r?\n\s*port:\s*8087') {
        throw "startupProbe on /actuator/health port 8087 missing"
    }
    if ($depText -notmatch 'readinessProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/actuator/health\s*\r?\n\s*port:\s*8087') {
        throw "readinessProbe on /actuator/health port 8087 missing"
    }
    if ($depText -notmatch 'livenessProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/actuator/health\s*\r?\n\s*port:\s*8087') {
        throw "livenessProbe on /actuator/health port 8087 missing"
    }
}

# 10. Database and Eureka configuration
Invoke-Assertion "Deployment configures PostgreSQL Service DNS and disables Eureka" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\offer-service\deployment.yaml') -Raw
    if ($depText -notmatch 'jdbc:postgresql://postgres\.talent-hiring\.svc\.cluster\.local:5432/offer_db') {
        throw "PostgreSQL service URL incorrect"
    }
    if ($depText -notmatch 'OFFER_DB_USERNAME\s*\r?\n\s*value:\s*offer_user') {
        throw "OFFER_DB_USERNAME is not offer_user"
    }
    if ($depText -notmatch 'OFFER_DB_PASSWORD\s*\r?\n\s*valueFrom:\s*\r?\n\s*secretKeyRef:\s*\r?\n\s*name:\s*offer-service-secrets\s*\r?\n\s*key:\s*config__spring\.datasource\.password') {
        throw "OFFER_DB_PASSWORD mapping from offer-service-secrets incorrect"
    }
    if ($depText -notmatch 'name:\s*EUREKA_CLIENT_ENABLED\s*\r?\n\s*value:\s*"false"') {
        throw "EUREKA_CLIENT_ENABLED is not 'false'"
    }
}

# 11. Downstream service URLs
Invoke-Assertion "Deployment configures application-service, candidate-service, job-service, and notification-service URLs using Kubernetes DNS" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\offer-service\deployment.yaml') -Raw
    if ($depText -notmatch 'APPLICATION_SERVICE_URL\s*\r?\n\s*value:\s*http://application-service\.talent-hiring\.svc\.cluster\.local:8084') {
        throw "APPLICATION_SERVICE_URL is incorrect"
    }
    if ($depText -notmatch 'CANDIDATE_SERVICE_URL\s*\r?\n\s*value:\s*http://candidate-service\.talent-hiring\.svc\.cluster\.local:8083') {
        throw "CANDIDATE_SERVICE_URL is incorrect"
    }
    if ($depText -notmatch 'JOB_SERVICE_URL\s*\r?\n\s*value:\s*http://job-service\.talent-hiring\.svc\.cluster\.local:8082') {
        throw "JOB_SERVICE_URL is incorrect"
    }
    if ($depText -notmatch 'NOTIFICATION_SERVICE_URL\s*\r?\n\s*value:\s*http://notification-service\.talent-hiring\.svc\.cluster\.local:8089') {
        throw "NOTIFICATION_SERVICE_URL is incorrect"
    }
}

# 12. Keys & Secret volume mounts
Invoke-Assertion "Deployment mounts offer-service-secrets and emptyDir /tmp, projecting only the 5 authorized keys" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\offer-service\deployment.yaml') -Raw
    if ($depText -notmatch 'mountPath:\s*/run/secrets/talent-hiring') { throw "/run/secrets/talent-hiring volume mount missing" }
    if ($depText -notmatch 'secretName:\s*offer-service-secrets') { throw "offer-service-secrets source missing" }
    if ($depText -notmatch 'mountPath:\s*/tmp') { throw "/tmp emptyDir mount missing" }
    if ($depText -notmatch 'AUTH_JWT_PUBLIC_KEY\s*\r?\n\s*value:\s*/run/secrets/talent-hiring/auth_jwt_public_key\.pem') {
        throw "AUTH_JWT_PUBLIC_KEY env var missing or incorrect"
    }
    if ($depText -notmatch 'OFFER_SERVICE_JWT_PRIVATE_KEY\s*\r?\n\s*value:\s*/run/secrets/talent-hiring/offer_service_private_key\.pem') {
        throw "OFFER_SERVICE_JWT_PRIVATE_KEY env var missing or incorrect"
    }
    if ($depText -notmatch 'key:\s*auth_jwt_public_key\.pem') { throw "auth_jwt_public_key.pem projection missing" }
    if ($depText -notmatch 'key:\s*offer_service_private_key\.pem') { throw "offer_service_private_key.pem projection missing" }
    if ($depText -notmatch 'key:\s*config__spring\.datasource\.password') { throw "config__spring.datasource.password projection missing" }
    if ($depText -notmatch 'key:\s*config__offer\.public-token\.secret') { throw "config__offer.public-token.secret projection missing" }
    if ($depText -notmatch 'key:\s*config__eureka-registry\.password') { throw "config__eureka-registry.password projection missing" }
    if ($depText -match 'auth_jwt_private_key\.pem' -or $depText -match 'application_service_token_private_key\.pem' -or $depText -match 'notification_service_token_private_key\.pem') {
        throw "Must not mount any other service's private key"
    }
}

# 13. Graceful shutdown
Invoke-Assertion "Deployment configures graceful shutdown and 45s termination grace period" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\offer-service\deployment.yaml') -Raw
    if ($depText -notmatch 'terminationGracePeriodSeconds:\s*45') { throw "terminationGracePeriodSeconds is not 45" }
    if ($depText -notmatch 'SERVER_SHUTDOWN\s*\r?\n\s*value:\s*graceful') { throw "SERVER_SHUTDOWN is not graceful" }
    if ($depText -notmatch 'SPRING_LIFECYCLE_TIMEOUT_PER_SHUTDOWN_PHASE\s*\r?\n\s*value:\s*30s') { throw "SPRING_LIFECYCLE_TIMEOUT_PER_SHUTDOWN_PHASE is not 30s" }
}

# 14. Rendered overlay validation via kubectl kustomize
Invoke-Assertion "kubectl kustomize k8s/overlays/local renders offer-service with all overlay patches" {
    $rendered = & kubectl kustomize (Join-Path $K8sRoot 'overlays\local')
    if ($LASTEXITCODE -ne 0) { throw "kubectl kustomize failed with exit code $LASTEXITCODE" }
    $renderedText = @($rendered) -join "`n"
    if ($renderedText -notmatch 'kind:\s*Deployment[\s\S]*?name:\s*offer-service') {
        throw "Rendered overlay does not contain Deployment offer-service"
    }
    if ($renderedText -notmatch 'kind:\s*Service[\s\S]*?name:\s*offer-service') {
        throw "Rendered overlay does not contain Service offer-service"
    }
    if ($renderedText -notmatch 'name:\s*offer-service[\s\S]*?resources:\s*\r?\n\s*limits:\s*\r?\n\s*cpu:\s*"1"\s*\r?\n\s*memory:\s*768Mi[\s\S]*?requests:\s*\r?\n\s*cpu:\s*100m\s*\r?\n\s*memory:\s*256Mi') {
        throw "Rendered overlay does not size offer-service container correctly"
    }
}

Write-Host ""
if ($Failed -gt 0) {
    Write-Host "Result: FAILED ($Failed failed, $Passed passed)"
    exit 1
}
Write-Host "Result: PASSED ($Passed checks)"
exit 0
