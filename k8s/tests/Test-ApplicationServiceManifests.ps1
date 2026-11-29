<#
.SYNOPSIS
    Test suite for application-service Kubernetes manifests and local overlay.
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

Write-Host "Running application-service manifest validation tests..."
Write-Host ""

# 1. Manifest Files Exist
Invoke-Assertion "application-service manifest files exist in base and overlay" {
    $requiredFiles = @(
        'k8s/base/application-service/kustomization.yaml',
        'k8s/base/application-service/deployment.yaml',
        'k8s/base/application-service/service.yaml',
        'k8s/overlays/local/application-service-sizing.yaml'
    )
    foreach ($f in $requiredFiles) {
        $path = Join-Path $RepositoryRoot $f
        if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
            throw "Missing required manifest file: $f"
        }
    }
}

# 2. Base kustomization inclusion
Invoke-Assertion "base kustomization.yaml includes application-service" {
    $baseKust = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\kustomization.yaml') -Raw
    if ($baseKust -notmatch '(?m)^\s*-\s*application-service\s*$') {
        throw "k8s/base/kustomization.yaml does not list application-service in resources"
    }
}

# 3. Local overlay kustomization inclusion
Invoke-Assertion "local overlay kustomization.yaml includes application-service-sizing patch" {
    $overlayKust = Get-Content -LiteralPath (Join-Path $K8sRoot 'overlays\local\kustomization.yaml') -Raw
    if ($overlayKust -notmatch '(?m)^\s*-\s*path:\s*application-service-sizing\.yaml\s*$') {
        throw "k8s/overlays/local/kustomization.yaml does not list application-service-sizing.yaml in patches"
    }
}

# 4. Service Definition
Invoke-Assertion "application-service Service is ClusterIP on port 8084" {
    $svcText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\application-service\service.yaml') -Raw
    if ($svcText -notmatch 'type:\s*ClusterIP') { throw "Service type is not ClusterIP" }
    if ($svcText -notmatch 'port:\s*8084') { throw "Service port is not 8084" }
    if ($svcText -notmatch 'targetPort:\s*8084') { throw "Service targetPort is not 8084" }
    if ($svcText -notmatch 'app\.kubernetes\.io/name:\s*application-service') { throw "Service selector missing application-service" }
}

# 5. Stateless microservice (No PVC required)
Invoke-Assertion "application-service does not define or require a PersistentVolumeClaim" {
    $pvcFile = Join-Path $K8sRoot 'base\application-service\pvc.yaml'
    if (Test-Path -LiteralPath $pvcFile) {
        throw "application-service is stateless and must not declare a persistentVolumeClaim"
    }
}

# 6. Local sizing patch defines container resources
Invoke-Assertion "local application-service-sizing patch sizes container resources" {
    $sizingText = Get-Content -LiteralPath (Join-Path $K8sRoot 'overlays\local\application-service-sizing.yaml') -Raw
    if ($sizingText -notmatch 'memory:\s*256Mi') { throw "container memory request 256Mi missing" }
    if ($sizingText -notmatch 'memory:\s*768Mi') { throw "container memory limit 768Mi missing" }
    if ($sizingText -notmatch 'cpu:\s*100m') { throw "container cpu request 100m missing" }
    if ($sizingText -notmatch 'cpu:\s*"1"') { throw "container cpu limit '1' missing" }
}

# 7. Deployment Security Context and Non-root enforcement
Invoke-Assertion "Deployment enforces restricted Pod Security Standard (non-root 10001, drop ALL, read-only root, seccomp RuntimeDefault, fsGroup 10001)" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\application-service\deployment.yaml') -Raw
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
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\application-service\deployment.yaml') -Raw
    if ($depText -match 'image:\s*talent-hiring/application-service:(latest|local)\b') {
        throw "Image tag must not be :local or :latest"
    }
    if ($depText -notmatch 'image:\s*talent-hiring/application-service:d2ce6c1a14edec7e0df1a69775e194d00d5d9119\s') {
        throw "Image tag does not match expected commit tag d2ce6c1a14edec7e0df1a69775e194d00d5d9119"
    }
    if ($depText -notmatch 'Expected digest:\s*sha256:6d88e58743860156f48e430b0f0ef66d1a769c3b8bd76298df9c12aaa4ce6170\s') {
        throw "Provenance does not record the expected image digest sha256:6d88e58743860156f48e430b0f0ef66d1a769c3b8bd76298df9c12aaa4ce6170"
    }
}

# 9. Health & Readiness Probes
Invoke-Assertion "Deployment defines startup, readiness, and liveness probes targeting /actuator/health on port 8084" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\application-service\deployment.yaml') -Raw
    if ($depText -notmatch 'startupProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/actuator/health\s*\r?\n\s*port:\s*8084') {
        throw "startupProbe on /actuator/health port 8084 missing"
    }
    if ($depText -notmatch 'readinessProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/actuator/health\s*\r?\n\s*port:\s*8084') {
        throw "readinessProbe on /actuator/health port 8084 missing"
    }
    if ($depText -notmatch 'livenessProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/actuator/health\s*\r?\n\s*port:\s*8084') {
        throw "livenessProbe on /actuator/health port 8084 missing"
    }
}

# 10. Database and Eureka configuration
Invoke-Assertion "Deployment configures PostgreSQL Service DNS and disables Eureka" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\application-service\deployment.yaml') -Raw
    if ($depText -notmatch 'jdbc:postgresql://postgres\.talent-hiring\.svc\.cluster\.local:5432/application_db') {
        throw "PostgreSQL service URL incorrect"
    }
    if ($depText -notmatch 'APPLICATION_DB_USERNAME\s*\r?\n\s*value:\s*application_user') {
        throw "APPLICATION_DB_USERNAME is not application_user"
    }
    if ($depText -notmatch 'APPLICATION_DB_PASSWORD\s*\r?\n\s*valueFrom:\s*\r?\n\s*secretKeyRef:\s*\r?\n\s*name:\s*application-service-secrets\s*\r?\n\s*key:\s*config__spring\.datasource\.password') {
        throw "APPLICATION_DB_PASSWORD mapping from application-service-secrets incorrect"
    }
    if ($depText -notmatch 'name:\s*EUREKA_CLIENT_ENABLED\s*\r?\n\s*value:\s*"false"') {
        throw "EUREKA_CLIENT_ENABLED is not 'false'"
    }
}

# 11. Inter-service URLs
Invoke-Assertion "Deployment configures inter-service URLs using Kubernetes DNS" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\application-service\deployment.yaml') -Raw
    if ($depText -notmatch 'AUTH_SERVICE_URL\s*\r?\n\s*value:\s*http://auth-service\.talent-hiring\.svc\.cluster\.local:8081') {
        throw "AUTH_SERVICE_URL is incorrect"
    }
    if ($depText -notmatch 'JOB_SERVICE_URL\s*\r?\n\s*value:\s*http://job-service\.talent-hiring\.svc\.cluster\.local:8082') {
        throw "JOB_SERVICE_URL is incorrect"
    }
    if ($depText -notmatch 'DOCUMENT_SERVICE_URL\s*\r?\n\s*value:\s*http://document-service\.talent-hiring\.svc\.cluster\.local:8085') {
        throw "DOCUMENT_SERVICE_URL is incorrect"
    }
    if ($depText -notmatch 'NOTIFICATION_SERVICE_URL\s*\r?\n\s*value:\s*http://notification-service\.talent-hiring\.svc\.cluster\.local:8089') {
        throw "NOTIFICATION_SERVICE_URL is incorrect"
    }
    if ($depText -notmatch 'CANDIDATE_SERVICE_URL\s*\r?\n\s*value:\s*http://candidate-service\.talent-hiring\.svc\.cluster\.local:8083') {
        throw "CANDIDATE_SERVICE_URL is incorrect"
    }
}

# 12. Keys & Secret volume mounts
Invoke-Assertion "Deployment mounts application-service-secrets and emptyDir /tmp, projecting only the 7 authorized keys" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\application-service\deployment.yaml') -Raw
    if ($depText -notmatch 'mountPath:\s*/run/secrets/talent-hiring') { throw "/run/secrets/talent-hiring volume mount missing" }
    if ($depText -notmatch 'secretName:\s*application-service-secrets') { throw "application-service-secrets source missing" }
    if ($depText -notmatch 'mountPath:\s*/tmp') { throw "/tmp emptyDir mount missing" }
    if ($depText -notmatch 'AUTH_JWT_PUBLIC_KEY\s*\r?\n\s*value:\s*/run/secrets/talent-hiring/auth_jwt_public_key\.pem') {
        throw "AUTH_JWT_PUBLIC_KEY env var missing or incorrect"
    }
    if ($depText -notmatch 'APPLICATION_SERVICE_TOKEN_PRIVATE_KEY\s*\r?\n\s*value:\s*/run/secrets/talent-hiring/application_service_token_private_key\.pem') {
        throw "APPLICATION_SERVICE_TOKEN_PRIVATE_KEY env var missing or incorrect"
    }
    if ($depText -notmatch 'OFFER_SERVICE_JWT_PUBLIC_KEY\s*\r?\n\s*value:\s*/run/secrets/talent-hiring/offer_service_public_key\.pem') {
        throw "OFFER_SERVICE_JWT_PUBLIC_KEY env var missing or incorrect"
    }
    if ($depText -notmatch 'key:\s*auth_jwt_public_key\.pem') { throw "auth_jwt_public_key.pem projection missing" }
    if ($depText -notmatch 'key:\s*application_service_token_private_key\.pem') { throw "application_service_token_private_key.pem projection missing" }
    if ($depText -notmatch 'key:\s*offer_service_public_key\.pem') { throw "offer_service_public_key.pem projection missing" }
    if ($depText -notmatch 'INTERVIEW_SERVICE_JWT_PUBLIC_KEY\s*\r?\n\s*value:\s*/run/secrets/talent-hiring/interview_service_public_key\.pem') {
        throw "INTERVIEW_SERVICE_JWT_PUBLIC_KEY env var missing or incorrect"
    }
    if ($depText -notmatch 'key:\s*interview_service_public_key\.pem') { throw "interview_service_public_key.pem projection missing" }
    # The rollout flag is always set on purpose, with the value the runbook's current step needs.
    if ($depText -notmatch 'INTERVIEW_FEEDBACK_USER_ACTIONS_ENABLED\s*\r?\n\s*value:\s*"(true|false)"') {
        throw "INTERVIEW_FEEDBACK_USER_ACTIONS_ENABLED must be set explicitly to true or false"
    }
    $projected = @([regex]::Matches($depText, '(?m)^\s*-\s*key:\s*(\S+)\s*$') | ForEach-Object { $_.Groups[1].Value } | Sort-Object)
    $expected = @('application_service_token_private_key.pem', 'auth_jwt_public_key.pem', 'config__application.public-token.secret', 'config__eureka-registry.password', 'config__spring.datasource.password', 'interview_service_public_key.pem', 'offer_service_public_key.pem')
    if (($projected -join ',') -ne ($expected -join ',')) {
        throw "Projected keys are not exactly the authorized set: $($projected -join ', ')"
    }
    if ($depText -notmatch 'key:\s*config__spring\.datasource\.password') { throw "config__spring.datasource.password projection missing" }
    if ($depText -notmatch 'key:\s*config__application\.public-token\.secret') { throw "config__application.public-token.secret projection missing" }
    if ($depText -notmatch 'key:\s*config__eureka-registry\.password') { throw "config__eureka-registry.password projection missing" }
    # Only application-service token private key allowed; other private keys forbidden
    if ($depText -match 'auth_jwt_private_key|offer_service_private_key|notification_service_token_private_key|interview_service_private_key') {
        throw "Unrelated private keys must not be referenced in application-service"
    }
}

# 13. Rendered overlay validation via kubectl kustomize
Invoke-Assertion "kubectl kustomize k8s/overlays/local renders application-service with all overlay patches" {
    $rendered = & kubectl kustomize (Join-Path $K8sRoot 'overlays\local')
    if ($LASTEXITCODE -ne 0) { throw "kubectl kustomize failed with exit code $LASTEXITCODE" }
    $renderedText = @($rendered) -join "`n"
    if ($renderedText -notmatch 'kind:\s*Deployment[\s\S]*?name:\s*application-service') {
        throw "Rendered overlay does not contain Deployment application-service"
    }
    if ($renderedText -notmatch 'kind:\s*Service[\s\S]*?name:\s*application-service') {
        throw "Rendered overlay does not contain Service application-service"
    }
    if ($renderedText -notmatch 'name:\s*application-service[\s\S]*?resources:\s*\r?\n\s*limits:\s*\r?\n\s*cpu:\s*"1"\s*\r?\n\s*memory:\s*768Mi') {
        throw "Rendered overlay does not size application-service container correctly"
    }
}

Write-Host ""
if ($Failed -gt 0) {
    Write-Host "Result: FAILED ($Failed failed, $Passed passed)"
    exit 1
}
Write-Host "Result: PASSED ($Passed checks)"
exit 0
