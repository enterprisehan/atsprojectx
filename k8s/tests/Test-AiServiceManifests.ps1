<#
.SYNOPSIS
    Test suite for ai-service Kubernetes manifests and local overlay.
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

Write-Host "Running ai-service manifest validation tests..."
Write-Host ""

# 1. Manifest Files Exist
Invoke-Assertion "ai-service manifest files exist in base and overlay" {
    $requiredFiles = @(
        'k8s/base/ai-service/kustomization.yaml',
        'k8s/base/ai-service/deployment.yaml',
        'k8s/base/ai-service/service.yaml',
        'k8s/base/ai-service/networkpolicy.yaml',
        'k8s/overlays/local/ai-service-sizing.yaml'
    )
    foreach ($f in $requiredFiles) {
        $path = Join-Path $RepositoryRoot $f
        if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
            throw "Missing required manifest file: $f"
        }
    }
}

# 2. Base kustomization inclusion
Invoke-Assertion "base kustomization.yaml includes ai-service" {
    $baseKust = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\kustomization.yaml') -Raw
    if ($baseKust -notmatch '(?m)^\s*-\s*ai-service\s*$') {
        throw "k8s/base/kustomization.yaml does not list ai-service in resources"
    }
}

# 3. Local overlay kustomization inclusion
Invoke-Assertion "local overlay kustomization.yaml includes ai-service-sizing patch" {
    $overlayKust = Get-Content -LiteralPath (Join-Path $K8sRoot 'overlays\local\kustomization.yaml') -Raw
    if ($overlayKust -notmatch '(?m)^\s*-\s*path:\s*ai-service-sizing\.yaml\s*$') {
        throw "k8s/overlays/local/kustomization.yaml does not list ai-service-sizing.yaml in patches"
    }
}

# 4. Service Definition
Invoke-Assertion "ai-service Service is ClusterIP on port 8088" {
    $svcText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\ai-service\service.yaml') -Raw
    if ($svcText -notmatch 'type:\s*ClusterIP') { throw "Service type is not ClusterIP" }
    if ($svcText -notmatch 'port:\s*8088') { throw "Service port is not 8088" }
    if ($svcText -notmatch 'targetPort:\s*8088') { throw "Service targetPort is not 8088" }
    if ($svcText -notmatch 'app\.kubernetes\.io/name:\s*ai-service') { throw "Service selector missing ai-service" }
}

# 5. Stateless microservice (No PVC or Database required)
Invoke-Assertion "ai-service does not declare a PersistentVolumeClaim or own a PostgreSQL database" {
    $pvcFile = Join-Path $K8sRoot 'base\ai-service\pvc.yaml'
    if (Test-Path -LiteralPath $pvcFile) {
        throw "ai-service is stateless and must not declare a persistentVolumeClaim"
    }
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\ai-service\deployment.yaml') -Raw
    if ($depText -match 'POSTGRES|JDBC|SPRING_DATASOURCE') {
        throw "ai-service must not configure a PostgreSQL database"
    }
}

# 6. NetworkPolicy configuration
Invoke-Assertion "ai-service NetworkPolicy restricts ingress to port 8088 from api-gateway and defines explicit egress" {
    $npText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\ai-service\networkpolicy.yaml') -Raw
    if ($npText -notmatch 'kind:\s*NetworkPolicy') { throw "Kind is not NetworkPolicy" }
    if ($npText -notmatch 'port:\s*8088') { throw "Ingress port 8088 missing" }
    if ($npText -notmatch 'app\.kubernetes\.io/name:\s*api-gateway') { throw "Ingress from api-gateway missing" }
    if ($npText -notmatch 'k8s-app:\s*kube-dns') { throw "Egress to kube-dns missing" }
    if ($npText -notmatch 'port:\s*443') { throw "Egress HTTPS 443 missing" }
    if ($npText -notmatch '10\.0\.0\.0/8') { throw "Private CIDR exclusion missing in egress" }
}

# 7. Local sizing patch defines container resources
Invoke-Assertion "local ai-service-sizing patch sizes container resources (requests: 100m/256Mi, limits: 1/512Mi)" {
    $sizingText = Get-Content -LiteralPath (Join-Path $K8sRoot 'overlays\local\ai-service-sizing.yaml') -Raw
    if ($sizingText -notmatch 'memory:\s*256Mi') { throw "container memory request 256Mi missing" }
    if ($sizingText -notmatch 'memory:\s*512Mi') { throw "container memory limit 512Mi missing" }
    if ($sizingText -notmatch 'cpu:\s*100m') { throw "container cpu request 100m missing" }
    if ($sizingText -notmatch 'cpu:\s*"1"') { throw "container cpu limit '1' missing" }
}

# 8. Deployment Security Context and Non-root enforcement
Invoke-Assertion "Deployment enforces restricted Pod Security Standard (non-root 10001, drop ALL, read-only root, seccomp RuntimeDefault, fsGroup 10001)" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\ai-service\deployment.yaml') -Raw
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

# 9. Image tag is explicit immutable commit SHA
Invoke-Assertion "Deployment uses explicit Git commit SHA image tag, not :local or :latest" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\ai-service\deployment.yaml') -Raw
    if ($depText -match 'image:\s*talent-hiring/ai-service:(latest|local)\b') {
        throw "Image tag must not be :local or :latest"
    }
    if ($depText -notmatch 'image:\s*talent-hiring/ai-service:d2ce6c1a14edec7e0df1a69775e194d00d5d9119\s') {
        throw "Image tag does not match expected commit tag d2ce6c1a14edec7e0df1a69775e194d00d5d9119"
    }
}

# 10. Health & Readiness Probes
Invoke-Assertion "Deployment defines startup, readiness, and liveness probes targeting /health on port 8088" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\ai-service\deployment.yaml') -Raw
    if ($depText -notmatch 'startupProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/health\s*\r?\n\s*port:\s*8088') {
        throw "startupProbe on /health port 8088 missing"
    }
    if ($depText -notmatch 'readinessProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/health\s*\r?\n\s*port:\s*8088') {
        throw "readinessProbe on /health port 8088 missing"
    }
    if ($depText -notmatch 'livenessProbe:\s*\r?\n\s*httpGet:\s*\r?\n\s*path:\s*/health\s*\r?\n\s*port:\s*8088') {
        throw "livenessProbe on /health port 8088 missing"
    }
}

# 11. Downstream service URLs
Invoke-Assertion "Deployment configures downstream service URLs using Kubernetes DNS" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\ai-service\deployment.yaml') -Raw
    if ($depText -notmatch 'AUTH_SERVICE_URL\s*\r?\n\s*value:\s*http://auth-service\.talent-hiring\.svc\.cluster\.local:8081') {
        throw "AUTH_SERVICE_URL is incorrect"
    }
    if ($depText -notmatch 'JOB_SERVICE_URL\s*\r?\n\s*value:\s*http://job-service\.talent-hiring\.svc\.cluster\.local:8082') {
        throw "JOB_SERVICE_URL is incorrect"
    }
    if ($depText -notmatch 'CANDIDATE_SERVICE_URL\s*\r?\n\s*value:\s*http://candidate-service\.talent-hiring\.svc\.cluster\.local:8083') {
        throw "CANDIDATE_SERVICE_URL is incorrect"
    }
    if ($depText -notmatch 'DOCUMENT_SERVICE_URL\s*\r?\n\s*value:\s*http://document-service\.talent-hiring\.svc\.cluster\.local:8085') {
        throw "DOCUMENT_SERVICE_URL is incorrect"
    }
    if ($depText -notmatch 'AUDIT_SERVICE_URL\s*\r?\n\s*value:\s*http://audit-service\.talent-hiring\.svc\.cluster\.local:8092') {
        throw "AUDIT_SERVICE_URL is incorrect"
    }
}

# 12. Public keys & Secret volume mounts
Invoke-Assertion "Deployment mounts ai-service-secrets and emptyDir /tmp, projecting authorized keys" {
    $depText = Get-Content -LiteralPath (Join-Path $K8sRoot 'base\ai-service\deployment.yaml') -Raw
    if ($depText -notmatch 'mountPath:\s*/run/secrets/talent-hiring') { throw "/run/secrets/talent-hiring volume mount missing" }
    if ($depText -notmatch 'secretName:\s*ai-service-secrets') { throw "ai-service-secrets source missing" }
    if ($depText -notmatch 'mountPath:\s*/tmp') { throw "/tmp emptyDir mount missing" }
    if ($depText -notmatch 'AUTH_JWT_PUBLIC_KEY\s*\r?\n\s*value:\s*/run/secrets/talent-hiring/auth_jwt_public_key\.pem') {
        throw "AUTH_JWT_PUBLIC_KEY env var missing or incorrect"
    }
    if ($depText -notmatch 'GEMINI_API_KEY\s*\r?\n\s*valueFrom:\s*\r?\n\s*secretKeyRef:\s*\r?\n\s*name:\s*ai-service-secrets\s*\r?\n\s*key:\s*gemini_api_key') {
        throw "GEMINI_API_KEY secretKeyRef missing"
    }
    if ($depText -notmatch 'key:\s*auth_jwt_public_key\.pem') { throw "auth_jwt_public_key.pem projection missing" }
    if ($depText -notmatch 'key:\s*gemini_api_key') { throw "gemini_api_key projection missing" }
    if ($depText -match 'private_key') { throw "Private keys must not be referenced in ai-service" }
}

# 13. Rendered overlay validation via kubectl kustomize
Invoke-Assertion "kubectl kustomize k8s/overlays/local renders ai-service with all overlay patches" {
    $rendered = & kubectl kustomize (Join-Path $K8sRoot 'overlays\local')
    if ($LASTEXITCODE -ne 0) { throw "kubectl kustomize failed with exit code $LASTEXITCODE" }
    $renderedText = @($rendered) -join "`n"
    if ($renderedText -notmatch 'kind:\s*Deployment[\s\S]*?name:\s*ai-service') {
        throw "Rendered overlay does not contain Deployment ai-service"
    }
    if ($renderedText -notmatch 'kind:\s*Service[\s\S]*?name:\s*ai-service') {
        throw "Rendered overlay does not contain Service ai-service"
    }
    if ($renderedText -notmatch 'kind:\s*NetworkPolicy[\s\S]*?name:\s*ai-service') {
        throw "Rendered overlay does not contain NetworkPolicy ai-service"
    }
    if ($renderedText -notmatch 'name:\s*ai-service[\s\S]*?resources:\s*\r?\n\s*limits:\s*\r?\n\s*cpu:\s*"1"\s*\r?\n\s*memory:\s*512Mi[\s\S]*?requests:\s*\r?\n\s*cpu:\s*100m\s*\r?\n\s*memory:\s*256Mi') {
        throw "Rendered overlay does not size ai-service container correctly"
    }
}

# 14. Rendered overlay image tag override to :local
Invoke-Assertion "kubectl kustomize k8s/overlays/local overrides ai-service image tag to :local matching local Docker daemon" {
    $rendered = & kubectl kustomize (Join-Path $K8sRoot 'overlays\local')
    if ($LASTEXITCODE -ne 0) { throw "kubectl kustomize failed with exit code $LASTEXITCODE" }
    $renderedText = @($rendered) -join "`n"
    if ($renderedText -notmatch '(?m)name:\s*ai-service[\s\S]*?image:\s*talent-hiring/ai-service:local\b') {
        throw "Rendered overlay does not override ai-service image to :local"
    }
}

# 15. Gemini API key provisioning: omitted/empty key creates empty secret and disables client
Invoke-Assertion "Gemini credential when omitted/empty provisions empty secret and marks Gemini client unavailable" {
    $genSh = Get-Content -LiteralPath (Join-Path $RepositoryRoot 'local-dev/docker/dev-secrets/generate.sh') -Raw
    if ($genSh -notmatch 'optional_secret\(\)\s*\{[\s\S]*?gemini_api_key\)\s*val="\$\{GEMINI_API_KEY:-\}"[\s\S]*?printf\s*''%s''\s*"\$val"') {
        throw "generate.sh missing optional_secret logic for GEMINI_API_KEY"
    }
    if ($genSh -notmatch '(?m)^\s*optional_secret\s+gemini_api_key\s*$') {
        throw "generate.sh does not call optional_secret gemini_api_key"
    }
    $aiServicePath = (Join-Path $RepositoryRoot 'services/ai-service').Replace('\', '/')
    $pyCheck = @"
import sys
sys.path.insert(0, '$aiServicePath')
from app.client.gemini_client import GeminiClient
client = GeminiClient(api_key='')
assert client.available is False, 'Client must be unavailable when key is empty'
assert client._get_model() is None, 'Model must be None when key is empty'
"@
    $pyCheck = $pyCheck.Replace("`r`n", "`n")
    $res = & python -c $pyCheck
    if ($LASTEXITCODE -ne 0) {
        throw "Python GeminiClient failed to evaluate unavailable for empty key"
    }
}

# 16. Gemini API key provisioning: supplied key passes to secret without leakage
Invoke-Assertion "Gemini credential when supplied provisions valid secret and enables Gemini client" {
    $aiServicePath = (Join-Path $RepositoryRoot 'services/ai-service').Replace('\', '/')
    $pyCheck = @"
import sys
sys.path.insert(0, '$aiServicePath')
from app.client.gemini_client import GeminiClient
client = GeminiClient(api_key='real-gemini-test-key-998877')
assert client.available is True, 'Client must be available when key is provided'
"@
    $pyCheck = $pyCheck.Replace("`r`n", "`n")
    $res = & python -c $pyCheck
    if ($LASTEXITCODE -ne 0) {
        throw "Python GeminiClient failed to evaluate available for supplied key"
    }
    $scriptContent = Get-Content -LiteralPath (Join-Path $K8sRoot 'scripts/New-LocalSecrets.ps1') -Raw
    if ($scriptContent -notmatch "'--env',\s*'GEMINI_API_KEY'") {
        throw "New-LocalSecrets.ps1 does not pass --env GEMINI_API_KEY to docker run"
    }
}

# 17. Gemini key persistence and repeated-execution regression test
Invoke-Assertion "Gemini key replacement across repeated executions (placeholder->empty, placeholder->real, real->empty, real A->real B, unaffected secrets, zero leakage)" {
    $repoRoot = $RepositoryRoot.Replace('\', '/')
    $pyRegression = @"
import os
import subprocess

script_dir = os.path.abspath('$repoRoot/local-dev/docker/dev-secrets')
vol_name = 'test_dev_secrets_' + os.urandom(4).hex()
try:
    subprocess.run(['docker', 'volume', 'create', vol_name], check=True, capture_output=True)

    def run_gen(key_env=None):
        cmd = [
            'docker', 'run', '--rm',
            '-v', f'{vol_name}:/secrets',
            '-v', f'{script_dir}:/scripts:ro',
        ]
        if key_env is not None:
            cmd.extend(['-e', f'GEMINI_API_KEY={key_env}'])
        else:
            cmd.extend(['-e', 'GEMINI_API_KEY='])
        cmd.extend([
            'eclipse-temurin:21-jre-noble',
            'sh', '-c', 'tr -d "\r" < /scripts/generate.sh > /tmp/generate.sh && sh /tmp/generate.sh'
        ])
        return subprocess.run(cmd, capture_output=True, text=True)

    def read_file(path):
        res = subprocess.run([
            'docker', 'run', '--rm',
            '-v', f'{vol_name}:/secrets:ro',
            'eclipse-temurin:21-jre-noble',
            'cat', path
        ], capture_output=True, text=True)
        return res.stdout

    def write_file(path, content):
        res = subprocess.run([
            'docker', 'run', '--rm',
            '-v', f'{vol_name}:/secrets',
            'eclipse-temurin:21-jre-noble',
            'sh', '-c', f'printf "%s" "{content}" > "{path}"'
        ], capture_output=True, text=True)
        return res.returncode

    # Run 0: Initial run
    r0 = run_gen('initial_real_key_A')
    assert r0.returncode == 0
    assert read_file('/secrets/ai-service/gemini_api_key') == 'initial_real_key_A'
    auth_db_pw_0 = read_file('/secrets/postgres/auth_db_password')
    jwt_key_0 = read_file('/secrets/auth-service/auth_jwt_private_key.pem')

    # Scenario 1: Existing placeholder + no key -> empty file
    write_file('/secrets/.master/gemini_api_key', 'old_random_placeholder_xyz')
    write_file('/secrets/ai-service/gemini_api_key', 'old_random_placeholder_xyz')
    r1 = run_gen('')
    assert r1.returncode == 0
    assert read_file('/secrets/ai-service/gemini_api_key') == ''
    assert read_file('/secrets/.master/gemini_api_key') == ''
    assert read_file('/secrets/postgres/auth_db_password') == auth_db_pw_0
    assert read_file('/secrets/auth-service/auth_jwt_private_key.pem') == jwt_key_0

    # Scenario 2: Existing placeholder + real key -> supplied key
    write_file('/secrets/.master/gemini_api_key', 'old_random_placeholder_xyz')
    write_file('/secrets/ai-service/gemini_api_key', 'old_random_placeholder_xyz')
    r2 = run_gen('new_supplied_real_key_1')
    assert r2.returncode == 0
    assert read_file('/secrets/ai-service/gemini_api_key') == 'new_supplied_real_key_1'
    assert read_file('/secrets/.master/gemini_api_key') == 'new_supplied_real_key_1'
    assert read_file('/secrets/postgres/auth_db_password') == auth_db_pw_0

    # Scenario 3: Existing real key + no key -> empty file
    r3 = run_gen('')
    assert r3.returncode == 0
    assert read_file('/secrets/ai-service/gemini_api_key') == ''
    assert read_file('/secrets/.master/gemini_api_key') == ''
    assert read_file('/secrets/postgres/auth_db_password') == auth_db_pw_0

    # Scenario 4: Existing empty file + real key -> supplied key
    r4 = run_gen('real_key_alpha')
    assert r4.returncode == 0
    assert read_file('/secrets/ai-service/gemini_api_key') == 'real_key_alpha'
    assert read_file('/secrets/postgres/auth_db_password') == auth_db_pw_0

    # Scenario 5: Existing real key A + different key B -> replace with key B
    r5 = run_gen('real_key_beta')
    assert r5.returncode == 0
    assert read_file('/secrets/ai-service/gemini_api_key') == 'real_key_beta'
    assert read_file('/secrets/.master/gemini_api_key') == 'real_key_beta'
    assert read_file('/secrets/postgres/auth_db_password') == auth_db_pw_0
    assert read_file('/secrets/auth-service/auth_jwt_private_key.pem') == jwt_key_0

    # Zero leakage in stdout/stderr
    for r, name in [(r0, 'r0'), (r1, 'r1'), (r2, 'r2'), (r3, 'r3'), (r4, 'r4'), (r5, 'r5')]:
        for secret_val in ['initial_real_key_A', 'new_supplied_real_key_1', 'real_key_alpha', 'real_key_beta']:
            assert secret_val not in r.stdout
            assert secret_val not in r.stderr
finally:
    subprocess.run(['docker', 'volume', 'rm', '-f', vol_name], capture_output=True)
"@
    $pyRegression = $pyRegression.Replace("`r`n", "`n")
    $res = & python -c $pyRegression
    if ($LASTEXITCODE -ne 0) {
        throw "Repeated execution regression test failed"
    }
}

Write-Host ""
if ($Failed -gt 0) {
    Write-Host "Result: FAILED ($Failed failed, $Passed passed)"
    exit 1
}
Write-Host "Result: PASSED ($Passed checks)"
exit 0

