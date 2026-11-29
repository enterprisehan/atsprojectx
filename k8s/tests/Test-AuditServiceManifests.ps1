<#
.SYNOPSIS
    Test suite for audit-service Kubernetes manifests and local overlay.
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

Write-Host "Running audit-service manifest validation tests..."
Write-Host ""

# 1. Manifest Files Exist
Invoke-Assertion "audit-service manifest files exist in base and overlay" {
    $requiredFiles = @(
        'k8s/base/audit-service/kustomization.yaml',
        'k8s/base/audit-service/deployment.yaml',
        'k8s/base/audit-service/service.yaml',
        'k8s/base/audit-service/networkpolicy.yaml',
        'k8s/overlays/local/audit-service-sizing.yaml'
    )
    foreach ($f in $requiredFiles) {
        $path = Join-Path $RepositoryRoot $f
        if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
            throw "Missing required manifest file: $f"
        }
    }
}

# 2. Base kustomization inclusion
Invoke-Assertion "base kustomization.yaml includes audit-service" {
    $baseKust = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\kustomization.yaml') -Raw
    if ($baseKust -notmatch '(?m)^\s*-\s*audit-service\s*$') {
        throw "k8s/base/kustomization.yaml does not list audit-service in resources"
    }
}

# 3. Local overlay kustomization inclusion
Invoke-Assertion "local overlay kustomization.yaml includes audit-service-sizing patch" {
    $overlayKust = Get-Content -LiteralPath (Join-Path $K8sRoot 'overlays\local\kustomization.yaml') -Raw
    if ($overlayKust -notmatch '(?m)^\s*-\s*path:\s*audit-service-sizing\.yaml\s*$') {
        throw "k8s/overlays/local/kustomization.yaml does not list audit-service-sizing.yaml in patches"
    }
}

# 4. Service Definition
Invoke-Assertion "audit-service Service is ClusterIP on port 8092" {
    $svcText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\audit-service\service.yaml') -Raw
    if ($svcText -notmatch 'type:\s*ClusterIP') { throw "Service type is not ClusterIP" }
    if ($svcText -notmatch 'port:\s*8092') { throw "Service port is not 8092" }
    if ($svcText -notmatch 'targetPort:\s*8092') { throw "Service targetPort is not 8092" }
    if ($svcText -notmatch 'app\.kubernetes\.io/name:\s*audit-service') { throw "Service selector missing audit-service" }
}

# 5. NetworkPolicy configuration
Invoke-Assertion "audit-service NetworkPolicy restricts ingress to port 8092 from authorized services" {
    $npText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\audit-service\networkpolicy.yaml') -Raw
    if ($npText -notmatch 'kind:\s*NetworkPolicy') { throw "Kind is not NetworkPolicy" }
    if ($npText -notmatch 'port:\s*8092') { throw "NetworkPolicy port 8092 missing" }
    $requiredCallers = @('api-gateway', 'auth-service', 'job-service', 'candidate-service', 'application-service', 'document-service', 'interview-service', 'offer-service', 'notification-service', 'ai-service')
    foreach ($caller in $requiredCallers) {
        if ($npText -notmatch "-\s*$caller\b") {
            throw "NetworkPolicy ingress missing caller $caller"
        }
    }
}

# 6. Local sizing patch defines container resources
Invoke-Assertion "local audit-service-sizing patch sizes container resources (requests: 100m/384Mi, limits: 1/768Mi)" {
    $sizingText = Get-Content -LiteralPath (Join-Path $K8sRoot 'overlays\local\audit-service-sizing.yaml') -Raw
    if ($sizingText -notmatch 'memory:\s*384Mi') { throw "container memory request 384Mi missing" }
    if ($sizingText -notmatch 'memory:\s*768Mi') { throw "container memory limit 768Mi missing" }
    if ($sizingText -notmatch 'cpu:\s*100m') { throw "container cpu request 100m missing" }
    if ($sizingText -notmatch 'cpu:\s*"1"') { throw "container cpu limit '1' missing" }
}

# 7. Deployment Security Context and Non-root enforcement
Invoke-Assertion "Deployment enforces restricted Pod Security Standard (non-root 10001, drop ALL, read-only root, seccomp RuntimeDefault, fsGroup 10001)" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\audit-service\deployment.yaml') -Raw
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
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\audit-service\deployment.yaml') -Raw
    if ($depText -match 'image:\s*talent-hiring/audit-service:(latest|local)\b') {
        throw "Image tag must not be :local or :latest"
    }
    if ($depText -notmatch 'image:\s*talent-hiring/audit-service:d2ce6c1a14edec7e0df1a69775e194d00d5d9119\s') {
        throw "Image tag does not match expected commit tag d2ce6c1a14edec7e0df1a69775e194d00d5d9119"
    }
}

# 9. Health & Readiness Probes
Invoke-Assertion "Deployment defines startup, readiness, and liveness probes targeting /actuator/health/* on port 8092" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\audit-service\deployment.yaml') -Raw
    if ($depText -notmatch 'startupProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/actuator/health/liveness\s*\r?\n\s*port:\s*8092') {
        throw "startupProbe on /actuator/health/liveness port 8092 missing"
    }
    if ($depText -notmatch 'readinessProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/actuator/health/readiness\s*\r?\n\s*port:\s*8092') {
        throw "readinessProbe on /actuator/health/readiness port 8092 missing"
    }
    if ($depText -notmatch 'livenessProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/actuator/health/liveness\s*\r?\n\s*port:\s*8092') {
        throw "livenessProbe on /actuator/health/liveness port 8092 missing"
    }
}

# 10. Database and Eureka configuration
Invoke-Assertion "Deployment configures PostgreSQL Service DNS and disables Eureka" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\audit-service\deployment.yaml') -Raw
    if ($depText -notmatch 'jdbc:postgresql://postgres\.talent-hiring\.svc\.cluster\.local:5432/audit_db') {
        throw "PostgreSQL service URL incorrect"
    }
    if ($depText -notmatch 'SPRING_DATASOURCE_USERNAME\s*\r?\n\s*value:\s*audit_user') {
        throw "SPRING_DATASOURCE_USERNAME is not audit_user"
    }
    if ($depText -notmatch 'SPRING_DATASOURCE_PASSWORD\s*\r?\n\s*valueFrom:\s*\r?\n\s*secretKeyRef:\s*\r?\n\s*name:\s*audit-service-secrets\s*\r?\n\s*key:\s*config__spring\.datasource\.password') {
        throw "SPRING_DATASOURCE_PASSWORD mapping from audit-service-secrets incorrect"
    }
    if ($depText -notmatch 'name:\s*EUREKA_CLIENT_ENABLED\s*\r?\n\s*value:\s*"false"') {
        throw "EUREKA_CLIENT_ENABLED is not 'false'"
    }
}

# 11. Public keys & Secret volume mounts
Invoke-Assertion "Deployment mounts audit-service-secrets and emptyDir /tmp, projecting authorized keys" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\audit-service\deployment.yaml') -Raw
    if ($depText -notmatch 'mountPath:\s*/run/secrets/talent-hiring') { throw "/run/secrets/talent-hiring volume mount missing" }
    if ($depText -notmatch 'secretName:\s*audit-service-secrets') { throw "audit-service-secrets source missing" }
    if ($depText -notmatch 'mountPath:\s*/tmp') { throw "/tmp emptyDir mount missing" }
    if ($depText -notmatch 'AUTH_JWT_PUBLIC_KEY\s*\r?\n\s*value:\s*/run/secrets/talent-hiring/auth_jwt_public_key\.pem') {
        throw "AUTH_JWT_PUBLIC_KEY env var missing or incorrect"
    }
    if ($depText -notmatch 'key:\s*auth_jwt_public_key\.pem') { throw "auth_jwt_public_key.pem projection missing" }
    if ($depText -notmatch 'key:\s*config__spring\.datasource\.password') { throw "config__spring.datasource.password projection missing" }
    if ($depText -notmatch 'key:\s*config__audit\.internal-secret') { throw "config__audit.internal-secret projection missing" }
    if ($depText -notmatch 'key:\s*config__eureka-registry\.password') { throw "config__eureka-registry.password projection missing" }
    if ($depText -match 'private_key') { throw "Private keys must not be referenced in audit-service" }
}

# 12. Rendered overlay validation via kubectl kustomize
Invoke-Assertion "kubectl kustomize k8s/overlays/local renders audit-service with all overlay patches" {
    $rendered = & kubectl kustomize (Join-Path $K8sRoot 'overlays\local')
    if ($LASTEXITCODE -ne 0) { throw "kubectl kustomize failed with exit code $LASTEXITCODE" }
    $renderedText = @($rendered) -join "`n"
    if ($renderedText -notmatch 'kind:\s*Deployment[\s\S]*?name:\s*audit-service') {
        throw "Rendered overlay does not contain Deployment audit-service"
    }
    if ($renderedText -notmatch 'kind:\s*Service[\s\S]*?name:\s*audit-service') {
        throw "Rendered overlay does not contain Service audit-service"
    }
    if ($renderedText -notmatch 'kind:\s*NetworkPolicy[\s\S]*?name:\s*audit-service-ingress') {
        throw "Rendered overlay does not contain NetworkPolicy audit-service-ingress"
    }
    if ($renderedText -notmatch 'name:\s*audit-service[\s\S]*?resources:\s*\r?\n\s*limits:\s*\r?\n\s*cpu:\s*"1"\s*\r?\n\s*memory:\s*768Mi[\s\S]*?requests:\s*\r?\n\s*cpu:\s*100m\s*\r?\n\s*memory:\s*384Mi') {
        throw "Rendered overlay does not size audit-service container correctly"
    }
}

# 13. Rendered overlay image tag override to :local
Invoke-Assertion "kubectl kustomize k8s/overlays/local overrides audit-service image tag to :local matching local Docker daemon" {
    $rendered = & kubectl kustomize (Join-Path $K8sRoot 'overlays\local')
    if ($LASTEXITCODE -ne 0) { throw "kubectl kustomize failed with exit code $LASTEXITCODE" }
    $renderedText = @($rendered) -join "`n"
    if ($renderedText -notmatch '(?m)name:\s*audit-service[\s\S]*?image:\s*talent-hiring/audit-service:local\b') {
        throw "Rendered overlay does not override audit-service image to :local"
    }
}

Write-Host ""
if ($Failed -gt 0) {
    Write-Host "Result: FAILED ($Failed failed, $Passed passed)"
    exit 1
}
Write-Host "Result: PASSED ($Passed checks)"
exit 0

