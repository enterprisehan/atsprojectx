<#
.SYNOPSIS
    Test suite for interview-service Kubernetes manifests and local overlay.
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

Write-Host "Running interview-service manifest validation tests..."
Write-Host ""

# 1. Manifest Files Exist
Invoke-Assertion "interview-service manifest files exist in base and overlay" {
    $requiredFiles = @(
        'k8s/base/interview-service/kustomization.yaml',
        'k8s/base/interview-service/deployment.yaml',
        'k8s/base/interview-service/service.yaml',
        'k8s/overlays/local/interview-service-sizing.yaml'
    )
    foreach ($f in $requiredFiles) {
        $path = Join-Path $RepositoryRoot $f
        if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
            throw "Missing required manifest file: $f"
        }
    }
}

# 2. Base kustomization inclusion
Invoke-Assertion "base kustomization.yaml includes interview-service" {
    $baseKust = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\kustomization.yaml') -Raw
    if ($baseKust -notmatch '(?m)^\s*-\s*interview-service\s*$') {
        throw "k8s/base/kustomization.yaml does not list interview-service in resources"
    }
}

# 3. Local overlay kustomization inclusion
Invoke-Assertion "local overlay kustomization.yaml includes interview-service-sizing patch" {
    $overlayKust = Get-Content -LiteralPath (Join-Path $K8sRoot 'overlays\local\kustomization.yaml') -Raw
    if ($overlayKust -notmatch '(?m)^\s*-\s*path:\s*interview-service-sizing\.yaml\s*$') {
        throw "k8s/overlays/local/kustomization.yaml does not list interview-service-sizing.yaml in patches"
    }
}

# 4. Service Definition
Invoke-Assertion "interview-service Service is ClusterIP on port 8086" {
    $svcText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\interview-service\service.yaml') -Raw
    if ($svcText -notmatch 'type:\s*ClusterIP') { throw "Service type is not ClusterIP" }
    if ($svcText -notmatch 'port:\s*8086') { throw "Service port is not 8086" }
    if ($svcText -notmatch 'targetPort:\s*8086') { throw "Service targetPort is not 8086" }
    if ($svcText -notmatch 'app\.kubernetes\.io/name:\s*interview-service') { throw "Service selector missing interview-service" }
}

# 5. Stateless microservice (No PVC required)
Invoke-Assertion "interview-service does not define or require a PersistentVolumeClaim" {
    $pvcFile = Join-Path $K8sRoot 'base\interview-service\pvc.yaml'
    if (Test-Path -LiteralPath $pvcFile) {
        throw "interview-service is stateless and must not declare a persistentVolumeClaim"
    }
}

# 6. Local sizing patch defines container resources
Invoke-Assertion "local interview-service-sizing patch sizes container resources (requests: 100m/256Mi, limits: 1/768Mi)" {
    $sizingText = Get-Content -LiteralPath (Join-Path $K8sRoot 'overlays\local\interview-service-sizing.yaml') -Raw
    if ($sizingText -notmatch 'memory:\s*256Mi') { throw "container memory request 256Mi missing" }
    if ($sizingText -notmatch 'memory:\s*768Mi') { throw "container memory limit 768Mi missing" }
    if ($sizingText -notmatch 'cpu:\s*100m') { throw "container cpu request 100m missing" }
    if ($sizingText -notmatch 'cpu:\s*"1"') { throw "container cpu limit '1' missing" }
}

# 7. Deployment Security Context and Non-root enforcement
Invoke-Assertion "Deployment enforces restricted Pod Security Standard (non-root 10001, drop ALL, read-only root, seccomp RuntimeDefault, fsGroup 10001)" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\interview-service\deployment.yaml') -Raw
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
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\interview-service\deployment.yaml') -Raw
    if ($depText -match 'image:\s*talent-hiring/interview-service:(latest|local)\b') {
        throw "Image tag must not be :local or :latest"
    }
    if ($depText -notmatch 'image:\s*talent-hiring/interview-service:d2ce6c1a14edec7e0df1a69775e194d00d5d9119\s') {
        throw "Image tag does not match expected commit tag d2ce6c1a14edec7e0df1a69775e194d00d5d9119"
    }
    if ($depText -notmatch 'Expected digest:\s*sha256:ac8c49d216d4bdc485859929a8edaa0c5b4182c4fb6fc840e116ebb33ef82fa1\s') {
        throw "Provenance does not record the expected image digest sha256:ac8c49d216d4bdc485859929a8edaa0c5b4182c4fb6fc840e116ebb33ef82fa1"
    }
}

# 9. Health & Readiness Probes targeting /actuator/health
Invoke-Assertion "Deployment defines startup, readiness, and liveness probes targeting /actuator/health on port 8086" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\interview-service\deployment.yaml') -Raw
    if ($depText -notmatch 'startupProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/actuator/health\s*\r?\n\s*port:\s*8086') {
        throw "startupProbe on /actuator/health port 8086 missing"
    }
    if ($depText -notmatch 'readinessProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/actuator/health\s*\r?\n\s*port:\s*8086') {
        throw "readinessProbe on /actuator/health port 8086 missing"
    }
    if ($depText -notmatch 'livenessProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/actuator/health\s*\r?\n\s*port:\s*8086') {
        throw "livenessProbe on /actuator/health port 8086 missing"
    }
}

# 10. Database and Eureka configuration
Invoke-Assertion "Deployment configures PostgreSQL Service DNS and disables Eureka" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\interview-service\deployment.yaml') -Raw
    if ($depText -notmatch 'jdbc:postgresql://postgres\.talent-hiring\.svc\.cluster\.local:5432/interview_db') {
        throw "PostgreSQL service URL incorrect"
    }
    if ($depText -notmatch 'INTERVIEW_DB_USERNAME\s*\r?\n\s*value:\s*interview_user') {
        throw "INTERVIEW_DB_USERNAME is not interview_user"
    }
    if ($depText -notmatch 'INTERVIEW_DB_PASSWORD\s*\r?\n\s*valueFrom:\s*\r?\n\s*secretKeyRef:\s*\r?\n\s*name:\s*interview-service-secrets\s*\r?\n\s*key:\s*config__spring\.datasource\.password') {
        throw "INTERVIEW_DB_PASSWORD mapping from interview-service-secrets incorrect"
    }
    if ($depText -notmatch 'name:\s*EUREKA_CLIENT_ENABLED\s*\r?\n\s*value:\s*"false"') {
        throw "EUREKA_CLIENT_ENABLED is not 'false'"
    }
    if ($depText -notmatch 'name:\s*INTERVIEW_MAIL_ENABLED\s*\r?\n\s*value:\s*"false"') {
        throw "INTERVIEW_MAIL_ENABLED is not 'false'"
    }
}

# 11. Downstream service URLs
Invoke-Assertion "Deployment configures application-service, auth-service, and candidate-service URLs using Kubernetes DNS" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\interview-service\deployment.yaml') -Raw
    if ($depText -notmatch 'APPLICATION_SERVICE_URL\s*\r?\n\s*value:\s*http://application-service\.talent-hiring\.svc\.cluster\.local:8084') {
        throw "APPLICATION_SERVICE_URL is incorrect"
    }
    if ($depText -notmatch 'AUTH_SERVICE_URL\s*\r?\n\s*value:\s*http://auth-service\.talent-hiring\.svc\.cluster\.local:8081') {
        throw "AUTH_SERVICE_URL is incorrect"
    }
    if ($depText -notmatch 'CANDIDATE_SERVICE_URL\s*\r?\n\s*value:\s*http://candidate-service\.talent-hiring\.svc\.cluster\.local:8083') {
        throw "CANDIDATE_SERVICE_URL is incorrect"
    }
    if ($depText -notmatch 'JOB_SERVICE_URL\s*\r?\n\s*value:\s*http://job-service\.talent-hiring\.svc\.cluster\.local:8082') {
        throw "JOB_SERVICE_URL is incorrect"
    }
    if ($depText -notmatch 'strategy:\s*\r?\n\s*type:\s*Recreate') {
        throw "interview-service must use the Recreate strategy (P1 panelist feedback runbook)"
    }
}

# 12. Public keys & Secret volume mounts
Invoke-Assertion "Deployment mounts interview-service-secrets and emptyDir /tmp, projecting only the 4 authorized keys" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\interview-service\deployment.yaml') -Raw
    if ($depText -notmatch 'mountPath:\s*/run/secrets/talent-hiring') { throw "/run/secrets/talent-hiring volume mount missing" }
    if ($depText -notmatch 'secretName:\s*interview-service-secrets') { throw "interview-service-secrets source missing" }
    if ($depText -notmatch 'mountPath:\s*/tmp') { throw "/tmp emptyDir mount missing" }
    if ($depText -notmatch 'AUTH_JWT_PUBLIC_KEY\s*\r?\n\s*value:\s*/run/secrets/talent-hiring/auth_jwt_public_key\.pem') {
        throw "AUTH_JWT_PUBLIC_KEY env var missing or incorrect"
    }
    if ($depText -notmatch 'key:\s*auth_jwt_public_key\.pem') { throw "auth_jwt_public_key.pem projection missing" }
    if ($depText -notmatch 'key:\s*config__spring\.datasource\.password') { throw "config__spring.datasource.password projection missing" }
    if ($depText -notmatch 'key:\s*config__eureka-registry\.password') { throw "config__eureka-registry.password projection missing" }
    if ($depText -notmatch 'INTERVIEW_SERVICE_JWT_PRIVATE_KEY\s*\r?\n\s*value:\s*/run/secrets/talent-hiring/interview_service_private_key\.pem') {
        throw "INTERVIEW_SERVICE_JWT_PRIVATE_KEY env var missing or incorrect"
    }
    if ($depText -notmatch 'key:\s*interview_service_private_key\.pem') { throw "interview_service_private_key.pem projection missing" }
    # Exactly its own private key; no other service's, and no other projected key at all.
    $privateKeys = @([regex]::Matches($depText, '[a-z_]*private_key\.pem') | ForEach-Object { $_.Value } | Sort-Object -Unique)
    if ($privateKeys.Count -ne 1 -or $privateKeys[0] -ne 'interview_service_private_key.pem') {
        throw "Only interview_service_private_key.pem may be referenced; found: $($privateKeys -join ', ')"
    }
    $projected = @([regex]::Matches($depText, '(?m)^\s*-\s*key:\s*(\S+)\s*$') | ForEach-Object { $_.Groups[1].Value } | Sort-Object)
    $expected = @('auth_jwt_public_key.pem', 'config__eureka-registry.password', 'config__spring.datasource.password', 'interview_service_private_key.pem')
    if (($projected -join ',') -ne ($expected -join ',')) {
        throw "Projected keys are not exactly the authorized set: $($projected -join ', ')"
    }
}

# 13. Rendered overlay validation via kubectl kustomize
Invoke-Assertion "kubectl kustomize k8s/overlays/local renders interview-service with all overlay patches" {
    $rendered = & kubectl kustomize (Join-Path $K8sRoot 'overlays\local')
    if ($LASTEXITCODE -ne 0) { throw "kubectl kustomize failed with exit code $LASTEXITCODE" }
    $renderedText = @($rendered) -join "`n"
    if ($renderedText -notmatch 'kind:\s*Deployment[\s\S]*?name:\s*interview-service') {
        throw "Rendered overlay does not contain Deployment interview-service"
    }
    if ($renderedText -notmatch 'kind:\s*Service[\s\S]*?name:\s*interview-service') {
        throw "Rendered overlay does not contain Service interview-service"
    }
    if ($renderedText -notmatch 'name:\s*interview-service[\s\S]*?resources:\s*\r?\n\s*limits:\s*\r?\n\s*cpu:\s*"1"\s*\r?\n\s*memory:\s*768Mi[\s\S]*?requests:\s*\r?\n\s*cpu:\s*100m\s*\r?\n\s*memory:\s*256Mi') {
        throw "Rendered overlay does not size interview-service container correctly"
    }
}

# 14. Compose: interview-service reaches every service it calls by its Docker DNS name
# Without these, the URLs default to localhost inside the container and the calls fail.
function Get-ComposeServiceBlock([string] $ComposeText, [string] $Service) {
    $match = [regex]::Match(($ComposeText -replace "`r`n", "`n"), "(?ms)^  $([regex]::Escape($Service)):\s*\n(.*?)(?=^  [A-Za-z0-9][^\n]*:\s*\n|^[A-Za-z]|\z)")
    if (-not $match.Success) { return $null }
    return $match.Groups[1].Value
}

function Get-ComposeInterviewUrlViolations([string] $ComposeText) {
    $violations = @()
    $block = Get-ComposeServiceBlock $ComposeText 'interview-service'
    if ($null -eq $block) { return @('compose.yaml has no interview-service block') }
    $targets = [ordered]@{
        APPLICATION_SERVICE_URL = @('application-service', 8084)
        AUTH_SERVICE_URL        = @('auth-service', 8081)
        CANDIDATE_SERVICE_URL   = @('candidate-service', 8083)
        JOB_SERVICE_URL         = @('job-service', 8082)
    }
    foreach ($name in $targets.Keys) {
        $service = $targets[$name][0]
        $expected = "http://$($service):$($targets[$name][1])"
        $found = [regex]::Match($block, "(?m)^\s+$($name):\s*(\S+)\s*$")
        if (-not $found.Success) { $violations += "$name is not set for interview-service" }
        elseif ($found.Groups[1].Value -ne $expected) { $violations += "$name is $($found.Groups[1].Value), expected $expected" }
        $other = Get-ComposeServiceBlock $ComposeText $service
        if ($null -eq $other) { $violations += "compose.yaml has no $service service" }
        elseif ($other -notmatch '(?m)^\s+networks:\s*\[[^\]]*\bbackend\b') { $violations += "$service is not on the backend network" }
    }
    if ($block -notmatch '(?m)^\s+networks:\s*\[[^\]]*\bbackend\b') { $violations += 'interview-service is not on the backend network' }
    return $violations
}

$composeText = Get-Content -LiteralPath (Join-Path $RepositoryRoot 'compose.yaml') -Raw

Invoke-Assertion "compose.yaml gives interview-service the Docker DNS name and container port of every service it calls" {
    $violations = @(Get-ComposeInterviewUrlViolations $composeText)
    if ($violations.Count -gt 0) { throw ($violations -join '; ') }
}

Invoke-Assertion "the compose check rejects a missing URL, localhost, a wrong port and a wrong service name" {
    $probes = [ordered]@{
        'AUTH_SERVICE_URL removed'  = @('      AUTH_SERVICE_URL: http://auth-service:8081', '', 'AUTH_SERVICE_URL is not set')
        'JOB_SERVICE_URL removed'   = @('      JOB_SERVICE_URL: http://job-service:8082', '', 'JOB_SERVICE_URL is not set')
        'auth on localhost'         = @('AUTH_SERVICE_URL: http://auth-service:8081', 'AUTH_SERVICE_URL: http://localhost:8081', 'AUTH_SERVICE_URL is http://localhost:8081')
        'job on a wrong port'       = @('JOB_SERVICE_URL: http://job-service:8082', 'JOB_SERVICE_URL: http://job-service:18082', 'JOB_SERVICE_URL is http://job-service:18082')
        'job at another service'    = @('JOB_SERVICE_URL: http://job-service:8082', 'JOB_SERVICE_URL: http://auth-service:8081', 'JOB_SERVICE_URL is http://auth-service:8081')
    }
    $block = Get-ComposeServiceBlock $composeText 'interview-service'
    foreach ($probe in $probes.Keys) {
        $from, $to, $expected = $probes[$probe]
        if (-not $block.Contains($from)) { throw "probe setup: '$probe' found nothing to change" }
        $mutated = ($composeText -replace "`r`n", "`n").Replace($block, $block.Replace($from, $to))
        $found = @(Get-ComposeInterviewUrlViolations $mutated)
        if (@($found | Where-Object { $_.Contains($expected) }).Count -eq 0) { throw "'$probe' was not detected (got: $($found -join '; '))" }
    }
}

Write-Host ""
if ($Failed -gt 0) {
    Write-Host "Result: FAILED ($Failed failed, $Passed passed)"
    exit 1
}
Write-Host "Result: PASSED ($Passed checks)"
exit 0
