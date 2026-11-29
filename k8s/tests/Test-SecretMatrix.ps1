<#
.SYNOPSIS
    Offline policy test for the Talent Hiring secret distribution (the R1
    service-token key boundary) across the generator, Compose, the Kubernetes
    manifests and the local Secret script.

.DESCRIPTION
    Reads, never changes, and never contacts a cluster, a container engine or a
    network (kustomize rendering is refused if a kustomization names a remote
    resource).

    What each check actually proves:

    generate.sh (local-dev/docker/dev-secrets)
      * The directory holds only generate.sh.
      * Every top-level statement is one of a reviewed set, or a call of the four
        helpers rsa_pair / random_secret / place / seal with plain arguments,
        optionally in a single-level "for ... in ...; do ... done" loop. Any
        other command, pipeline, redirection, command substitution, chained
        command (; && ||) or function definition fails the test, so a write
        outside the helpers cannot go unnoticed.
      * The bodies of the four helpers are pinned by hash: changing what
        "place" does fails the test until the change is reviewed and re-pinned.
      * The distribution derived from the place commands matches the policy:
        every generated key and secret has an explicit entry with the exact set
        of consumers allowed to receive it (the R1 boundary first: the
        application-service token private key to application-service only, its
        public key to auth-service, candidate-service and job-service only; the
        auth JWT private key to auth-service only).

    compose.yaml
      * Every service that mentions the dev-secrets volume, in any syntax,
        mounts exactly its own part of it, read-only, and only references files
        placed for it. A dev-secrets mount hidden in a YAML anchor fails.

    Kubernetes (k8s/)
      * No file anywhere under k8s/ contains PEM key material or material of the
        committed development keys (services/*/src/main/resources/keys/), raw or
        base64-encoded.
      * Every YAML file and every rendered overlay (kubectl kustomize, offline)
        parses with a deliberately small, fail-closed YAML reader: anchors,
        aliases, tags, flow mappings and multi-line plain scalars are refused
        rather than guessed at.
      * Kustomizations name no remote resource, no plugin (generators,
        transformers, validators, Helm charts), no secretGenerator, and no
        resource outside k8s/.
      * Rendered objects: no Secret objects, List wrappers or static
        PersistentVolumes; no hostPath and no path into Docker, WSL or kubelet
        storage; no Compose volume; any object with a pod spec, whatever its
        kind, may reference only its own "<name>-secrets" Secret, through any
        field whose name contains "secret"; other objects reference no Secret;
        restricted key file names appear only in the workloads allowed them;
        no Role/ClusterRole grants access to Secrets (or "*"), no aggregated
        role, no binding to cluster-admin/admin/edit; no long base64 or DER
        data that decodes to key material; the talent-hiring namespace enforces
        the restricted Pod Security profile.
      * Sizes belong in overlays: rendered base sets no container resources,
        claim size or storage class; every rendered overlay gives every claim a
        storage request and every container CPU and memory requests and a
        memory limit.
      * k8s/base/postgres/initdb/10-create-service-databases.sh is
        byte-identical to the Compose source in local-dev/docker/postgres/initdb/.

    Image builds (services/*/Dockerfile, .dockerignore files, compose.yaml)
      * Every service built from this repository has its own build context
        (./services/<name>); only api-gateway adds a second context, the
        frontend directory. legacy-api is built from another repository and is
        reported, not verified.
      * Each service .dockerignore is an allowlist ("*" first; only .mvn/, mvnw,
        pom.xml and src/main/ re-included) that afterwards excludes *.pem,
        *.key, *.p12 and *.jks, and src/main/resources/keys/ where it exists.
      * Dockerfiles copy only those paths from the build context (other COPY
        sources only from build stages or, for api-gateway, listed frontend
        files); no ADD; RUN mounts only build caches; a service with a keys
        directory keeps its build guard (the build fails if a *.pem reaches
        target/classes).
      * The frontend and repository-root .dockerignore exclude *.pem and *.key.
      * No key-like file under services/*/src/main is of a type the
        .dockerignore files do not exclude (.der, .crt, .cer, .pfx), and no
        source file there embeds a PEM private key body.

    k8s/scripts/New-LocalSecrets.ps1 (from its syntax tree, never run)
      * docker and kubectl run only inside the two wrappers, each with its
        fixed context; no dynamic or other process invocation.
      * Only allowlisted commands, .NET static methods and New-Object types are
        used; file contents are read and written only for the ownership marker,
        in the two functions that need it; nothing is copied, moved, exported,
        transcribed or written elsewhere.
      * Output: Write-Host only, with literal text and allowlisted names (no
        variable that could hold a value); no statement writes to the output
        stream, except functions returning their result to a caller that
        captures it.
      * Every docker/kubectl call site matches a reviewed list exactly.
      * The generator container: network none, --pull never, exactly one
        read-only bind mount of the generator directory, no volume, device,
        privilege or namespace options.
      * Files are copied one consumer at a time, only from /secrets/<consumer>
        of a listed consumer, and that consumer's staged files are deleted right
        after its Secret is recorded; the only delete in Kubernetes is of a
        Secret, inside the UID-checking function.
      * The dry-run gate precedes every call; generation and every change sit
        behind the confirmed-cluster-UID branch; "finally" removes plaintext
        files first, then the container, then rolls back.
      * The API endpoint check accepts IP literals only (no DNS or hosts-file
        lookup).
      * The safety-critical functions and the whole main block are pinned by
        hash.

    Not proven (needs a supervised runtime test): what docker, kubectl and the
    generator image actually do at runtime; Docker Desktop's real node names,
    provider IDs and kubeconfig server form; that "finally" (with its docker
    and kubectl calls) runs on Ctrl+C and that the lock file disappears when
    the process is killed; how "kubectl config current-context" and "config
    view --minify" behave with --context; that docker/kubectl error messages
    never echo file contents. Known and accepted until a runtime probe: the
    rollback reads a Secret's UID, then deletes it in a second call. YAML
    outside the supported subset is refused, not interpreted; Compose is
    checked line by line.

    Before any deployment: the production-profile configuration must be
    assessed. Under a non-prod profile a missing Secret file makes
    application-service, auth-service and offer-service fall back to the
    publicly known "local-development-..." HMAC defaults in their
    application.yaml (rejected only under the prod profile). This test does
    not check profiles or application configuration.

    Before the real checks, a self-test feeds each check known violations
    (including every bypass found in the security review) and allowed cases.
    Output names files, services and key FILE NAMES only, never a value.
    Exit code 0 = every check passed, 1 = a violation or missing input.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File k8s\tests\Test-SecretMatrix.ps1
#>
[CmdletBinding()]
param(
    # Default: the repository this script is in. (Windows PowerShell 5.1 does
    # not set $PSScriptRoot for parameter defaults, so it is resolved below.)
    [string] $RepositoryRoot = '',
    [switch] $SkipSelfTest
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

if ($RepositoryRoot -eq '') { $RepositoryRoot = Join-Path $PSScriptRoot '..\..' }
$RepositoryRoot = (Resolve-Path -LiteralPath $RepositoryRoot).Path
$SecretsMountPath = '/run/secrets/talent-hiring'

# ================================================================ policy

# Every key and secret generate.sh creates -> the exact set of consumers allowed
# to receive it. A generated item without an entry fails the test.
$JavaServices = @('application-service', 'audit-service', 'auth-service', 'candidate-service', 'document-service',
    'interview-service', 'job-service', 'notification-service', 'offer-service')
$MasterPolicy = [ordered]@{
    # R1 service-token boundary
    'application_service_token.key.pem'     = @('application-service')
    'application_service_token.pub.pem'     = @('auth-service', 'candidate-service', 'document-service', 'job-service')
    # user access tokens: auth signs, the services verify
    'auth_jwt.key.pem'                      = @('auth-service')
    'auth_jwt.pub.pem'                      = @('ai-service', 'application-service', 'audit-service', 'auth-service', 'candidate-service', 'document-service', 'interview-service', 'job-service', 'offer-service')
    'auth_service_token.key.pem'            = @('auth-service')
    'auth_service_token.pub.pem'            = @('notification-service')
    'offer_service_token.key.pem'           = @('offer-service')
    'offer_service_token.pub.pem'           = @('application-service', 'notification-service')
    'notification_service_token.key.pem'    = @('notification-service')
    'notification_service_token.pub.pem'    = @('auth-service')
    'interview_service_token.key.pem'       = @('interview-service')
    'interview_service_token.pub.pem'       = @('application-service')
    'auth_candidate_activation_link_secret' = @('auth-service')
    'application_public_token_secret'       = @('application-service')
    'offer_public_token_secret'             = @('offer-service')
    'legacy_secret_key'                     = @('legacy-api')
    # audit-service verifies it; every service that emits audit events presents it.
    'audit_internal_secret'                 = @('application-service', 'audit-service', 'candidate-service', 'document-service', 'interview-service', 'job-service', 'offer-service')
    'gemini_api_key'                        = @('ai-service')
    'discovery_server_client_password'      = @($JavaServices + 'discovery-server')
    'discovery_server_dashboard_password'   = @('discovery-server')
    'discovery_server_reader_password'      = @('api-gateway', 'discovery-server')
    'postgres_password'                     = @('postgres')
}
$DatabaseOwners = [ordered]@{
    auth = 'auth-service'; job = 'job-service'; candidate = 'candidate-service'
    application = 'application-service'; document = 'document-service'
    interview = 'interview-service'; offer = 'offer-service'
    notification = 'notification-service'; audit = 'audit-service'; legacy = 'legacy-api'
}
foreach ($database in $DatabaseOwners.Keys) {
    $MasterPolicy["$($database)_db_password"] = @($DatabaseOwners[$database], 'postgres')
}

# Destination file name -> exact set of consumers, whatever master fills it.
$DestinationPolicy = [ordered]@{
    'application_service_token_private_key.pem' = @('application-service')
    'application_service_token_public_key.pem'  = @('auth-service', 'candidate-service', 'document-service', 'job-service')
    'auth_jwt_private_key.pem'                  = @('auth-service')
}

# A consumer listed here may receive exactly these files and nothing else, whatever
# the policies above say. ai-service only verifies user tokens: it must never hold a
# private key or any other secret.
$ConsumerOnlyFiles = @{ 'ai-service' = @('auth_jwt_public_key.pem', 'gemini_api_key') }

# generate.sh: reviewed top-level statements (inline comments removed,
# whitespace collapsed) and the reviewed helper bodies (sha256 of their code
# lines, comments and blank lines removed). Change only after review.
$GeneratorTopLevel = @(
    'set -eu', 'umask 077', 'OUT=/secrets', 'MASTER="$OUT/.master"',
    'JAVA_UID=10001', 'POSTGRES_UID=70', 'LEGACY_UID=1000',
    'mkdir -p "$MASTER"', 'chmod 0700 "$MASTER"', 'trap ''rm -f "$MASTER"/*.tmp'' EXIT',
    'echo "dev-secrets: ready"'
)
$GeneratorHelperHashes = [ordered]@{
    rsa_pair      = '45b9ee161bd9db8e1746046b71a33ccb7856d45fa8d3a8a79af834c2d073e2d4'
    random_secret = '288594f6c24b7c51d0aaa0e856ebd0b538e375ae77dadf6f3e0e3f4a04a830fc'
    optional_secret = 'aed48e201d43af0005db5f755ff12216ded978adfae1c01acc19c616ac6c0d65'
    place         = 'a36a318d2f6d901865b079cdeaaef0f9cbd913b0d7959de30f1d66a95e563969'
    seal          = '47322376b7e376a681b44adc516f3a3830b88125675a344935affc6a90f64ea0'
}
$GeneratorHelperArity = @{ rsa_pair = 1; random_secret = 1; optional_secret = 1; place = 3; seal = 2 }
$SealOwners = @('"$JAVA_UID"', '"$POSTGRES_UID"', '"$LEGACY_UID"')

$RequiredComposeConsumers = @('application-service', 'auth-service', 'candidate-service', 'job-service')
$ComposeVolumePattern = 'talent-hiring_(postgres-data|document-storage|dev-secrets|legacy-uploads)'
$HostStoragePattern = '(?i)(/var/lib/docker|docker/volumes|docker\.sock|/run/desktop|/mnt/wsl|\\\\wsl|wsl\.localhost|/var/lib/kubelet|/host_mnt|/run/host-services)'
$RemoteResourcePattern = '(?i)(://|^git@|^git::|github\.com/|^ssh:)'
$WorkloadKinds = @('Deployment', 'StatefulSet', 'DaemonSet', 'ReplicaSet', 'Job', 'CronJob', 'Pod', 'ReplicationController')
$EscalatingRoles = @('cluster-admin', 'admin', 'edit')
$UuidPattern = '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
# Split so this file never contains the marker it searches for.
$PemMarker = '-----' + 'BEGIN '

# ---------------------------------------------------------------- script pins
# New-LocalSecrets.ps1: reviewed docker/kubectl call sites (first argument,
# whitespace collapsed), the generator container arguments, and the hashes of
# its safety-critical code. Change only after review.
$ScriptDockerCalls = @(
    "@('context', 'inspect', `$DockerContextName, '--format', '{{.Endpoints.docker.Host}}')",
    "@('info', '--format', '{{.Name}}|{{.OperatingSystem}}')",
    "@('image', 'inspect', `$GeneratorImage, '--format', '{{.ID}}|{{json .RepoDigests}}|{{json .Config.Volumes}}|{{.Os}}')",
    "@('ps', '--all', '--filter', `"label=`$ContainerLabel`", '--format', '{{.ID}}|{{.Names}}')",
    "@('rm', '--force', `$parts[0])",
    "@('cp', `"`$(`$ContainerName):/secrets/`$Consumer`", `$destination)",
    "(Get-GeneratorCreateArguments `$containerName)",
    "@('start', '--attach', `$containerName)",
    "@('rm', '--force', `$containerName)",
    "@('rm', '--force', `$containerName)"
)
$ScriptKubectlCalls = @(
    "@('config', 'current-context')",
    "@('config', 'view', '--minify', '-o', 'jsonpath={.clusters[0].cluster.server}')",
    "@('get', '--raw', '/readyz', '--request-timeout=5s')",
    "@('get', 'nodes', '-o', 'jsonpath={.items[*].metadata.name}')",
    "@('get', 'nodes', '-o', 'jsonpath={.items[*].spec.providerID}')",
    "@('get', 'namespace', 'kube-system', '-o', 'jsonpath={.metadata.uid}')",
    "@('get', 'namespace', `$Namespace, '--ignore-not-found', '-o', 'jsonpath={.metadata.labels.pod-security\.kubernetes\.io/enforce}')",
    "(@('-n', `$Namespace, 'get', 'secret') + `$names + @('--ignore-not-found', '-o', 'name'))",
    "(@('-n', `$Namespace, 'create', 'secret', 'generic', (Get-SecretName `$Consumer)) + `$fileArguments + @('-o', 'jsonpath={.metadata.uid}'))",
    "@('-n', `$Namespace, 'label', 'secret', `$Name, 'app.kubernetes.io/part-of=talent-hiring', `"talent-hiring.io/created-by-run=`$RunId`")"
)
$ScriptCreateArguments = @(
    "'create'", "'--name'", '$ContainerName', "'--pull'", "'never'", "'--network'", "'none'",
    "'--user'", "'0:0'", "'--label'", '$ContainerLabel',
    "'--env'", "'GEMINI_API_KEY'", "'--mount'",
    '"type=bind,source=$GeneratorScripts,target=/scripts,readonly"', "'--entrypoint'", "'sh'",
    '$GeneratorImage', "'-c'", '(Get-GeneratorShellCommand)'
)
$ScriptConstants = [ordered]@{
    Namespace = "'talent-hiring'"; KubeContextName = "'docker-desktop'"; DockerContextName = "'desktop-linux'"
    DockerEndpoint = "'npipe:////./pipe/dockerDesktopLinuxEngine'"; ResourcePrefix = "'talent-hiring-k8s-secrets-'"
    ContainerLabel = "'talent-hiring.purpose=k8s-local-secrets'"
}
$ScriptFunctionHashes = [ordered]@{
    'Invoke-Docker' = 'bd9ee4d662f5a57cd8da38cfccfbb02eb5e8868b7a9db5491759e40c0e18f1a9'; 'Invoke-Kubectl' = '5c258e62bdd492607c8481c383b0f6be2aedd7543d4c21b846700e88cc540adf'; 'Assert-Prerequisites' = '827eb942487c6d616a24af0833bd5892d6856d299e6741d25c858345b263c9d7'
    'Assert-LocalDocker' = '13952c4fcfde44dd3856456f1b77332a258d29878263c3ab2ababfb0f4839176'; 'Assert-GeneratorImage' = '103ef92f79835930bdcf6b1ae7c4019f828354a967221b994a3c6fbcaea3880d'; 'Test-LoopbackServer' = '16a392d92bdff2ac73f79ce2bc931d3718e9a8b2b065d04573c330f5e1dbc23d'
    'Get-ClusterIdentity' = '77cc980158ddc0d7c9442554e814ad03013dc23d9a20a91007e604d2ef9e63a2'; 'Assert-TargetNamespace' = 'd8fcdb66ef706e9cd72b00f62ffb3b993183ab508bd09c99562fb1706ce90513'; 'Assert-NoExistingSecrets' = '95ad006f75543f0172951dc411c42f9eeba18e31c97b130cc35806a283bbfc92'
    'Enter-RunLock' = 'ed6cfd208b18191836a705ec52edf55cdee0586b2fb5d8a03a4de959139f98fc'; 'Remove-Leftovers' = '07a31d469bf1bd54e6d32bb5e43bf69decf88fcf1216e1409e2ee53ba6935b6a'; 'New-PrivateTemporaryDirectory' = '1df8128e643c00128a86c1a9d0a0459df561c04d376b04cfc5c79d315c133df2'
    'Get-GeneratorShellCommand' = '9c666d722027549a71685f6dfdf752b7cedb5d34928bcc624832304acfa29709'; 'Get-GeneratorCreateArguments' = '6a38e1c9ff0592b5fbea2a01ae68ece4c78398618ffea20d2deecbcc138353e1'; 'Copy-ConsumerFiles' = '1b377cbd5a41651dea95c27714edc42dc71c391f800cba50d7a969226fbd16fa'
    'Remove-StagedFiles' = 'c9177015fecd7c00cd444e7855e323436f6333ffeb749d0e9ef8405e217452af'; 'Get-SecretFileArguments' = '27f3ecee1e81a648747929c2ad9a5fdee97a29005233cf4f671f11f79c967812'; 'New-ConsumerSecret' = '01df45ef2836908a2cc9a0572b9269c6b8a9f96cd5ecaf68afe652900d68d9d7'
    'Set-SecretLabels' = 'b5f41c7997c7f123375f5d767a118710e044b975ae2774d041236f2494dfb00b'; 'Remove-OwnedSecret' = 'eac6c54828ee2b566e31efe6104cebe85385d24824d9a283536ebdf756ae9282'; 'Write-Plan' = '7e5513c487a4a99849dbd3882bda26ee875a5af1d37ec837594f024c8f4aefac'
    'Get-LockPath' = 'b818a67c75e23a61a3b307fab3577e9173a7e961ff39541066ed764c7381ac37'
}
# The main block: from the dry-run gate to the end of the script.
$ScriptMainHash = 'f27642344862c83ffd7278ee53f7023b50be0d507d0ff0288d61f5a8031b6861'

# Commands the script may use at all (plus its own functions); where a command
# changes files or permissions, the functions it may appear in ('' = main block).
$ScriptAllowedCommands = @('Set-StrictMode', 'Join-Path', 'Resolve-Path', 'Get-Command', 'Get-ChildItem', 'Get-Item',
    'Test-Path', 'New-Item', 'Remove-Item', 'Get-Acl', 'Set-Acl', 'New-Object', 'ForEach-Object', 'Where-Object',
    'Sort-Object', 'Write-Host', 'Out-Null', 'docker', 'kubectl')
$ScriptCommandPlaces = @{
    'Remove-Item' = @('Remove-Leftovers', 'Remove-StagedFiles', '')
    'New-Item'    = @('New-PrivateTemporaryDirectory')
    'Set-Acl'     = @('New-PrivateTemporaryDirectory')
}
# .NET static methods (type without "System.") -> where they may be called ('*' = anywhere).
$ScriptStaticMethods = @{
    'Uri::TryCreate' = '*'; 'IO.Path::GetTempPath' = '*'; 'IO.Path::GetFullPath' = '*'
    'IO.File::ReadAllText' = 'Remove-Leftovers'; 'IO.File::WriteAllText' = 'New-PrivateTemporaryDirectory'
    'Net.IPAddress::TryParse' = 'Test-LoopbackServer'; 'Net.IPAddress::IsLoopback' = 'Test-LoopbackServer'
    'Security.Principal.WindowsIdentity::GetCurrent' = '*'; 'regex::Escape' = '*'; 'guid::NewGuid' = '*'
}
$ScriptNewObjectTypes = @{
    'System.IO.FileStream' = 'Enter-RunLock'; 'System.Collections.Generic.List[string]' = '*'
    'System.Collections.Generic.List[object]' = '*'; 'System.Security.AccessControl.FileSystemAccessRule' = 'New-PrivateTemporaryDirectory'
}
# Instance methods that read, write, copy or move file contents.
$ScriptDeniedMethods = @('Write', 'WriteLine', 'WriteAllText', 'WriteAllBytes', 'WriteAllLines', 'AppendAllText', 'AppendAllLines',
    'AppendText', 'CreateText', 'ReadAllText', 'ReadAllBytes', 'ReadAllLines', 'ReadLines', 'ReadToEnd', 'ReadLine', 'Read',
    'OpenRead', 'OpenWrite', 'OpenText', 'Open', 'CopyTo', 'MoveTo', 'Encrypt', 'Save')
# Statements that may stand alone (they write nothing to the output stream).
$ScriptVoidCommands = @('Set-StrictMode', 'Write-Host', 'Out-Null', 'Write-Plan', 'Assert-Prerequisites', 'Assert-LocalDocker',
    'Assert-GeneratorImage', 'Assert-TargetNamespace', 'Assert-NoExistingSecrets', 'Remove-Leftovers', 'Remove-StagedFiles',
    'Set-SecretLabels', 'Remove-OwnedSecret', 'Remove-Item', 'Set-Acl')
$ScriptVoidMethods = @('Add', 'Dispose', 'SetAccessRuleProtection', 'AddAccessRule', 'WriteAllText')
# What Write-Host may show: names, paths, identities; never a variable that could hold a value.
$ScriptWriteHostReferences = @('$parts[1]', '$parts[-1]', '$directory.Name', '$Name', '$KubeContextName', '$DockerContextName',
    '$DockerEndpoint', '$Namespace', '$GeneratorScripts', '$consumer', '$identity.Server', '$identity.Nodes', '$identity.Uid',
    '$secretName', '$createdSecrets.Count', '$_.Exception.Message', '$created.Name', '$containerName', '$workDirectory', '$lockPath')
$ScriptWriteHostCommands = @('Get-SecretName')
$ScriptMutatingFunctions =@('Remove-Leftovers', 'New-PrivateTemporaryDirectory', 'Copy-ConsumerFiles', 'Remove-StagedFiles', 'New-ConsumerSecret', 'Set-SecretLabels')
$DockerForbiddenOptions = @('-v', '--volume', '--volumes-from', '--privileged', '--cap-add', '--device', '--pid',
    '--ipc', '--uts', '--userns', '--security-opt', '--network=host', '--net', '-p', '--publish', '--publish-all', '--tmpfs')

# ================================================================ helpers

# Checks return lists of violation messages (one list per file for some);
# this flattens them into one array of messages.
function Get-Messages($Output) {
    return @($Output | ForEach-Object { $_ } | Where-Object { $null -ne $_ -and "$_" -ne '' })
}

function Format-Set([object[]] $Items) {
    $sorted = @($Items | Where-Object { $_ } | Sort-Object -Unique)
    if ($sorted.Count -eq 0) { return '(none)' }
    return ($sorted -join ', ')
}

function Test-SameSet([object[]] $Left, [object[]] $Right) {
    return (Format-Set $Left) -eq (Format-Set $Right)
}

function Get-Sha256([string] $Text) {
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try {
        return (($sha.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($Text)) | ForEach-Object { $_.ToString('x2') }) -join '')
    } finally { $sha.Dispose() }
}

function ConvertTo-Collapsed([string] $Text) { return (($Text -replace '\s+', ' ').Trim()) }

# ================================================================ generate.sh

<#
    Strict reader for generate.sh. Returns the distribution and every
    structural violation; never guesses at a construct it does not know.
#>
function Read-Generator([string] $Text) {
    $violations = New-Object System.Collections.Generic.List[string]
    $generated = New-Object System.Collections.Generic.List[string]
    $placements = New-Object System.Collections.Generic.List[object]
    $helpers = [ordered]@{}

    $raw = ($Text -replace "`r`n", "`n") -split "`n"
    $logical = New-Object System.Collections.Generic.List[object]
    $buffer = ''
    $start = 0
    for ($i = 0; $i -lt $raw.Count; $i++) {
        if ($buffer -eq '') { $start = $i + 1 }
        $line = $raw[$i]
        if ($line.EndsWith('\')) { $buffer += $line.Substring(0, $line.Length - 1) + ' '; continue }
        $buffer += $line
        $logical.Add([pscustomobject]@{ Line = $start; Text = $buffer })
        $buffer = ''
    }

    $function = $null
    $loop = $null
    foreach ($entry in $logical) {
        $trimmed = $entry.Text.Trim()
        if ($null -ne $function) {
            if ($trimmed -match '^\}\s*$') {
                $helpers[$function.Name] = Get-Sha256 ($function.Body -join "`n")
                $function = $null
            } elseif ($trimmed -ne '' -and -not $trimmed.StartsWith('#')) {
                $function.Body.Add($entry.Text.TrimEnd())
            }
            continue
        }
        if ($trimmed -eq '' -or $trimmed.StartsWith('#')) { continue }
        $statement = ConvertTo-Collapsed ($trimmed -replace '\s+#.*$', '')

        if ($statement -match '^([A-Za-z_][A-Za-z0-9_]*)\(\)\s*\{$') {
            $name = $Matches[1]
            if ($null -ne $loop) { $violations.Add("line $($entry.Line): function definition inside a loop") }
            if (-not $GeneratorHelperHashes.Contains($name)) { $violations.Add("line $($entry.Line): unreviewed function $name()") }
            if ($helpers.Contains($name)) { $violations.Add("line $($entry.Line): function $name() defined twice") }
            $function = @{ Name = $name; Body = (New-Object System.Collections.Generic.List[string]) }
            continue
        }
        if ($GeneratorTopLevel -contains $statement) {
            if ($null -ne $loop) { $violations.Add("line $($entry.Line): '$statement' inside a loop") }
            continue
        }
        if ($statement -match '^for ([a-z_][a-z0-9_]*) in ([A-Za-z0-9_. -]+); do$') {
            if ($null -ne $loop) { $violations.Add("line $($entry.Line): nested loop"); continue }
            $loop = @{ Var = $Matches[1]; Values = @(-split $Matches[2]); Line = $entry.Line }
            continue
        }
        if ($statement -eq 'done') {
            if ($null -eq $loop) { $violations.Add("line $($entry.Line): 'done' without a loop") }
            $loop = $null
            continue
        }
        if ($statement -match '[;&|<>`]|\$\(') {
            $violations.Add("line $($entry.Line): chained command, pipeline, redirection or command substitution")
            continue
        }
        $words = @(-split $statement)
        $command = $words[0]
        if (-not $GeneratorHelperArity.ContainsKey($command)) {
            $violations.Add("line $($entry.Line): unrecognized command '$command' (only the reviewed statements and helper calls are allowed)")
            continue
        }
        if ($words.Count - 1 -ne $GeneratorHelperArity[$command]) {
            $violations.Add("line $($entry.Line): $command takes $($GeneratorHelperArity[$command]) argument(s)")
            continue
        }
        $values = @($null)
        if ($null -ne $loop) { $values = $loop.Values }
        foreach ($value in $values) {
            $arguments = New-Object System.Collections.Generic.List[string]
            $valid = $true
            for ($w = 1; $w -lt $words.Count; $w++) {
                $word = $words[$w]
                if ($command -eq 'seal' -and $w -eq 2) {
                    if ($SealOwners -notcontains $word) { $violations.Add("line $($entry.Line): seal owner $word is not reviewed"); $valid = $false }
                    $arguments.Add($word)
                    continue
                }
                if ($null -ne $loop) { $word = $word.Replace('${' + $loop.Var + '}', $value).Replace('$' + $loop.Var, $value) }
                if ($word -match '^"([^"]*)"$') { $word = $Matches[1] }
                if ($word -notmatch '^[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)*$' -or $word -match '(^|/)\.\.?(/|$)') {
                    $violations.Add("line $($entry.Line): $command argument $w is not a plain name")
                    $valid = $false
                }
                $arguments.Add($word)
            }
            if (-not $valid) { continue }
            switch ($command) {
                'rsa_pair' { $generated.Add("$($arguments[0]).key.pem"); $generated.Add("$($arguments[0]).pub.pem") }
                'random_secret' { $generated.Add($arguments[0]) }
                'optional_secret' { $generated.Add($arguments[0]) }
                'place' { $placements.Add([pscustomobject]@{ Master = $arguments[0]; Consumer = $arguments[1]; Destination = $arguments[2]; Line = $entry.Line }) }
                'seal' { }
            }
        }
    }
    if ($null -ne $function) { $violations.Add("function $($function.Name)() is never closed") }
    if ($null -ne $loop) { $violations.Add("loop at line $($loop.Line) is never closed") }
    foreach ($name in $GeneratorHelperHashes.Keys) {
        if (-not $helpers.Contains($name)) {
            $violations.Add("helper $name() is not defined")
        } elseif ($helpers[$name] -ne $GeneratorHelperHashes[$name]) {
            $violations.Add("the body of $name() differs from the reviewed version (sha256 $($helpers[$name])); review it, then update the pin")
        }
    }
    return [pscustomobject]@{ Generated = $generated; Placements = $placements; Violations = $violations }
}

function Test-GeneratorDirectory([string[]] $Names) {
    $violations = New-Object System.Collections.Generic.List[string]
    $list = @($Names)
    if ($list.Count -ne 1 -or $list[0] -ne 'generate.sh') {
        $violations.Add("the generator directory (mounted into the generator container) must contain only generate.sh; found: $(Format-Set $list)")
    }
    return , $violations
}

function Test-Distribution($Distribution) {
    $violations = New-Object System.Collections.Generic.List[string]
    foreach ($message in ($Distribution.Violations | ForEach-Object { $_ })) { $violations.Add($message) }
    # Through the pipeline: @() on the List itself fails in Windows PowerShell 5.1.
    $placements = @($Distribution.Placements | ForEach-Object { $_ })
    $generated = @($Distribution.Generated | ForEach-Object { $_ })
    if ($placements.Count -eq 0) {
        $violations.Add('no "place" commands found in generate.sh')
        return , $violations
    }
    foreach ($placement in $placements) {
        if ($generated -notcontains $placement.Master) { $violations.Add("line $($placement.Line): $($placement.Master) is placed but never generated") }
        if ($ConsumerOnlyFiles.ContainsKey($placement.Consumer) -and $ConsumerOnlyFiles[$placement.Consumer] -notcontains $placement.Destination) {
            $violations.Add("line $($placement.Line): $($placement.Consumer) may receive only [$($ConsumerOnlyFiles[$placement.Consumer] -join ', ')], not $($placement.Destination)")
        }
        if ($placement.Consumer -notmatch '^[a-z0-9]+(-[a-z0-9]+)*$') { $violations.Add("line $($placement.Line): consumer '$($placement.Consumer)' is not a service directory") }
        if ($placement.Master.EndsWith('.key.pem') -and $placement.Destination -notmatch 'private') {
            $violations.Add("line $($placement.Line): private key $($placement.Master) placed under a non-private name $($placement.Destination)")
        }
        if ($placement.Master.EndsWith('.pub.pem') -and ($placement.Destination -match 'private' -or $placement.Destination -notmatch 'public')) {
            $violations.Add("line $($placement.Line): public key $($placement.Master) placed under name $($placement.Destination)")
        }
    }
    foreach ($master in ($generated | Sort-Object -Unique)) {
        if (-not $MasterPolicy.Contains($master)) { $violations.Add("generated item $master has no policy entry (review who may receive it)") }
    }
    foreach ($master in $MasterPolicy.Keys) {
        if ($generated -notcontains $master) { $violations.Add("policy entry $master is not generated by generate.sh") ; continue }
        $actual = @($placements | Where-Object { $_.Master -eq $master } | ForEach-Object { $_.Consumer })
        if (-not (Test-SameSet $actual $MasterPolicy[$master])) {
            $violations.Add("$master goes to [$(Format-Set $actual)], policy allows exactly [$(Format-Set $MasterPolicy[$master])]")
        }
    }
    foreach ($destination in $DestinationPolicy.Keys) {
        $actual = @($placements | Where-Object { $_.Destination -eq $destination } | ForEach-Object { $_.Consumer })
        if (-not (Test-SameSet $actual $DestinationPolicy[$destination])) {
            $violations.Add("file $destination goes to [$(Format-Set $actual)], policy allows exactly [$(Format-Set $DestinationPolicy[$destination])]")
        }
    }
    return , $violations
}

# ================================================================ compose.yaml

function Test-Compose([string] $ComposeText, $Distribution) {
    $violations = New-Object System.Collections.Generic.List[string]
    $services = [ordered]@{}
    $section = ''
    $topLevelBlocks = [ordered]@{}
    $current = $null
    foreach ($line in (($ComposeText -replace "`r`n", "`n") -split "`n")) {
        if ($line -match '^([A-Za-z][A-Za-z0-9_.-]*):') {
            $section = $Matches[1]
            $current = $null
            $topLevelBlocks[$section] = New-Object System.Collections.Generic.List[string]
            continue
        }
        if ($line -match '^\s*#') { continue }
        if ($section -ne '') { $topLevelBlocks[$section].Add($line) }
        if ($section -ne 'services') { continue }
        if ($line -match '^  ([A-Za-z0-9][A-Za-z0-9_.-]*):\s*$') {
            $current = $Matches[1]
            $services[$current] = New-Object System.Collections.Generic.List[string]
            continue
        }
        if ($null -ne $current) { $services[$current].Add($line) }
    }
    if ($services.Count -eq 0) {
        $violations.Add('no services found in compose.yaml')
        return , $violations
    }
    # A mount of the dev-secrets volume in any syntax (long: source; short:
    # "dev-secrets:/path", quoted or not). "depends_on: dev-secrets" (the
    # generator service) is not a mount.
    $mountPattern = '(?m)(source:\s*["'']?dev-secrets\b|["'']?dev-secrets\s*:\s*/|^\s*-\s*["'']?dev-secrets\s*:)'
    $wholeVolumePattern = '(?m)(["'']?dev-secrets\s*:\s*/|^\s*-\s*["'']?dev-secrets\s*:)'
    foreach ($block in $topLevelBlocks.Keys) {
        if ($block -like 'x-*' -and (($topLevelBlocks[$block] -join "`n") -match $mountPattern)) {
            $violations.Add("compose extension $block mounts dev-secrets; a mount hidden in a YAML anchor cannot be verified")
        }
    }
    foreach ($required in $RequiredComposeConsumers) {
        if (-not $services.Contains($required)) { $violations.Add("compose.yaml has no service $required") }
    }
    foreach ($service in $services.Keys) {
        if ($service -eq 'dev-secrets') { continue }   # the generator itself
        $block = $services[$service] -join "`n"
        if ($block -match $wholeVolumePattern) {
            $violations.Add("compose service $service mounts the whole dev-secrets volume")
        }
        if ($block -match $mountPattern) {
            $subpaths = @([regex]::Matches($block, 'subpath:\s*["'']?([A-Za-z0-9_.-]+)') | ForEach-Object { $_.Groups[1].Value })
            if ($subpaths.Count -ne 1 -or $subpaths[0] -ne $service) {
                $violations.Add("compose service $service mounts dev-secrets part(s) [$(Format-Set $subpaths)], expected only its own")
            }
            if ($block -notmatch 'read_only:\s*true') { $violations.Add("compose service $service does not mount its secrets read-only") }
        } elseif ($RequiredComposeConsumers -contains $service) {
            $violations.Add("compose service $service mounts no secrets")
        }
        $placed = @($Distribution.Placements | Where-Object { $_.Consumer -eq $service } | ForEach-Object { $_.Destination })
        $pattern = [regex]::Escape($SecretsMountPath) + '/([A-Za-z0-9_./-]+)'
        foreach ($match in [regex]::Matches($block, $pattern)) {
            $file = $match.Groups[1].Value
            if ($file.EndsWith('/')) { continue }   # the config tree directory
            if ($placed -notcontains $file) { $violations.Add("compose service $service references $file, which generate.sh does not place for it") }
        }
    }
    return , $violations
}

# ================================================================ YAML (fail-closed subset)

function New-YamlLine([int] $Indent, [string] $Text, [int] $Number, [string] $Raw) {
    return [pscustomobject]@{ Indent = $Indent; Text = $Text; Number = $Number; Raw = $Raw }
}

function Skip-YamlInsignificant($State) {
    while ($State.Index -lt $State.Lines.Count) {
        $text = $State.Lines[$State.Index].Text
        if ($text -eq '' -or $text.StartsWith('#')) { $State.Index++ } else { return }
    }
}

function Test-YamlSequenceItem([string] $Text) { return ($Text -eq '-' -or $Text.StartsWith('- ')) }

function Split-YamlMapEntry([string] $Text, [int] $Number) {
    if ($Text -match '^"((?:[^"\\]|\\.)*)"\s*:(?:\s+(.*))?$') { return @{ Key = $Matches[1]; Value = "$($Matches[2])" } }
    if ($Text -match "^'((?:[^']|'')*)'\s*:(?:\s+(.*))?$") { return @{ Key = $Matches[1].Replace("''", "'"); Value = "$($Matches[2])" } }
    if ($Text -match '^([A-Za-z0-9_./@$~+-]+)\s*:(?:\s+(.*))?$') { return @{ Key = $Matches[1]; Value = "$($Matches[2])" } }
    return $null
}

function Expand-YamlDoubleQuoted([string] $Text) {
    return [regex]::Replace($Text, '\\(x[0-9A-Fa-f]{2}|u[0-9A-Fa-f]{4}|.)', {
        param($m)
        $e = $m.Groups[1].Value
        switch -CaseSensitive ($e[0]) {
            'n' { return "`n" } 't' { return "`t" } 'r' { return "`r" } '0' { return [string][char]0 }
            'x' { return [string][char][Convert]::ToInt32($e.Substring(1), 16) }
            'u' { return [string][char][Convert]::ToInt32($e.Substring(1), 16) }
            default { return $e }
        }
    })
}

function Split-YamlFlowItems([string] $Inner, [int] $Number) {
    $items = New-Object System.Collections.Generic.List[object]
    $current = ''
    $quote = $null
    foreach ($char in $Inner.ToCharArray()) {
        if ($null -ne $quote) { $current += $char; if ($char -eq $quote) { $quote = $null }; continue }
        if ($char -eq '"' -or $char -eq "'") { $quote = $char; $current += $char; continue }
        if ($char -eq ',') { $items.Add($current.Trim()); $current = ''; continue }
        $current += $char
    }
    if ($null -ne $quote) { throw "YAML line $($Number): unterminated quote in a flow sequence" }
    if ($current.Trim() -ne '') { $items.Add($current.Trim()) }
    $values = New-Object System.Collections.Generic.List[object]
    foreach ($item in $items) {
        if ($item -match '^"((?:[^"\\]|\\.)*)"$') { $values.Add((Expand-YamlDoubleQuoted $Matches[1])) }
        elseif ($item -match "^'((?:[^']|'')*)'$") { $values.Add($Matches[1].Replace("''", "'")) }
        elseif ($item -match '^[&*!\[\]{}]' -or $item -match ':\s' -or $item -eq '') { throw "YAML line $($Number): unsupported flow sequence item" }
        else { $values.Add($item) }
    }
    return , $values
}

function Read-YamlBlockScalar($State, [int] $ParentIndent) {
    $collected = New-Object System.Collections.Generic.List[string]
    $contentIndent = -1
    while ($State.Index -lt $State.Lines.Count) {
        $line = $State.Lines[$State.Index]
        if ($line.Text -ne '' -and $line.Indent -le $ParentIndent) { break }
        if ($line.Text -ne '' -and $contentIndent -lt 0) { $contentIndent = $line.Indent }
        $collected.Add($line.Raw)
        $State.Index++
    }
    if ($contentIndent -lt 0) { return '' }
    return ((@($collected | ForEach-Object { if ($_.Length -ge $contentIndent) { $_.Substring($contentIndent) } else { '' } })) -join "`n")
}

function ConvertFrom-YamlScalar([string] $Value, $State, [int] $ParentIndent, [int] $Number) {
    $text = $Value.Trim()
    if ($text -match '^[|>][+-]?[0-9]?\s*(#.*)?$') { return , (Read-YamlBlockScalar $State $ParentIndent) }
    if ($text.StartsWith('"')) {
        if ($text -match '^"((?:[^"\\]|\\.)*)"\s*(#.*)?$') { return , (Expand-YamlDoubleQuoted $Matches[1]) }
        throw "YAML line $($Number): multi-line or malformed double-quoted scalar"
    }
    if ($text.StartsWith("'")) {
        if ($text -match "^'((?:[^']|'')*)'\s*(#.*)?$") { return , $Matches[1].Replace("''", "'") }
        throw "YAML line $($Number): multi-line or malformed single-quoted scalar"
    }
    if ($text -match '^[&*!]') { throw "YAML line $($Number): anchors, aliases and tags are not supported" }
    if ($text.StartsWith('[')) {
        if ($text -match '^\[(.*)\]\s*(#.*)?$' -and $Matches[1] -notmatch '[\[\]{}]') { return , (Split-YamlFlowItems $Matches[1] $Number) }
        throw "YAML line $($Number): unsupported flow sequence"
    }
    if ($text.StartsWith('{')) {
        if ($text -match '^\{\s*\}\s*(#.*)?$') { return , ([ordered]@{}) }
        throw "YAML line $($Number): flow mappings are not supported"
    }
    if ($text -match '^[%@`]') { throw "YAML line $($Number): reserved indicator" }
    return , (($text -replace '\s+#.*$', '').Trim())
}

function Read-YamlNode($State, [int] $MinIndent) {
    Skip-YamlInsignificant $State
    if ($State.Index -ge $State.Lines.Count) { return , $null }
    $line = $State.Lines[$State.Index]
    if ($line.Indent -lt $MinIndent) { return , $null }
    if (Test-YamlSequenceItem $line.Text) { return , (Read-YamlSequence $State $line.Indent) }
    return , (Read-YamlMap $State $line.Indent)
}

function Read-YamlSequence($State, [int] $Indent) {
    $list = New-Object System.Collections.Generic.List[object]
    while ($true) {
        Skip-YamlInsignificant $State
        if ($State.Index -ge $State.Lines.Count) { break }
        $line = $State.Lines[$State.Index]
        if ($line.Raw -match '^\s*\t') { throw "YAML line $($line.Number): tab indentation" }
        if ($line.Indent -ne $Indent -or -not (Test-YamlSequenceItem $line.Text)) {
            if ($line.Indent -gt $Indent) { throw "YAML line $($line.Number): unexpected indentation" }
            break
        }
        $rest = ''
        if ($line.Text -ne '-') { $rest = $line.Text.Substring(2) }
        $content = $rest.TrimStart()
        $offset = $Indent + 2 + ($rest.Length - $content.Length)
        if ($content -eq '' -or $content.StartsWith('#')) {
            $State.Index++
            $list.Add((Read-YamlNode $State ($Indent + 1)))
        } elseif (Test-YamlSequenceItem $content) {
            throw "YAML line $($line.Number): nested inline sequences are not supported"
        } elseif ($null -ne (Split-YamlMapEntry $content $line.Number)) {
            $State.Lines[$State.Index] = New-YamlLine $offset $content $line.Number $line.Raw
            $list.Add((Read-YamlMap $State $offset))
        } else {
            $State.Index++
            $list.Add((ConvertFrom-YamlScalar $content $State $Indent $line.Number))
        }
    }
    return , $list
}

function Read-YamlMap($State, [int] $Indent) {
    $map = [ordered]@{}
    while ($true) {
        Skip-YamlInsignificant $State
        if ($State.Index -ge $State.Lines.Count) { break }
        $line = $State.Lines[$State.Index]
        if ($line.Raw -match '^\s*\t') { throw "YAML line $($line.Number): tab indentation" }
        if ($line.Indent -lt $Indent) { break }
        if ($line.Indent -gt $Indent) { throw "YAML line $($line.Number): unexpected indentation (multi-line plain scalars are not supported)" }
        if (Test-YamlSequenceItem $line.Text) { break }
        if ($line.Text.StartsWith('? ')) { throw "YAML line $($line.Number): complex keys are not supported" }
        $entry = Split-YamlMapEntry $line.Text $line.Number
        if ($null -eq $entry) { throw "YAML line $($line.Number): not a supported mapping entry" }
        if ($entry.Key -eq '<<') { throw "YAML line $($line.Number): merge keys are not supported" }
        if ($map.Contains($entry.Key)) { throw "YAML line $($line.Number): duplicate key" }
        $State.Index++
        if ($entry.Value.Trim() -eq '' -or $entry.Value.Trim().StartsWith('#')) {
            Skip-YamlInsignificant $State
            $value = $null
            if ($State.Index -lt $State.Lines.Count) {
                $next = $State.Lines[$State.Index]
                if ($next.Indent -gt $Indent) { $value = Read-YamlNode $State ($Indent + 1) }
                elseif ($next.Indent -eq $Indent -and (Test-YamlSequenceItem $next.Text)) { $value = Read-YamlSequence $State $Indent }
            }
            $map[$entry.Key] = $value
        } else {
            $map[$entry.Key] = ConvertFrom-YamlScalar $entry.Value $State $Indent $line.Number
        }
    }
    return , $map
}

# Parses a (multi-document) YAML text into documents; throws on anything
# outside the supported subset.
function ConvertFrom-SimpleYaml([string] $Text) {
    $raw = ($Text -replace "`r`n", "`n") -split "`n"
    $documents = New-Object System.Collections.Generic.List[object]
    $lines = New-Object System.Collections.Generic.List[object]
    $flush = {
        if (@($lines | Where-Object { $_.Text -ne '' -and -not $_.Text.StartsWith('#') }).Count -gt 0) {
            $state = @{ Lines = $lines; Index = 0 }
            $node = Read-YamlNode $state 0
            Skip-YamlInsignificant $state
            if ($state.Index -lt $state.Lines.Count) { throw "YAML line $($state.Lines[$state.Index].Number): unexpected content" }
            $documents.Add($node)
        }
    }
    for ($i = 0; $i -lt $raw.Count; $i++) {
        $line = $raw[$i]
        if ($line -match '^---\s*$') { & $flush; $lines = New-Object System.Collections.Generic.List[object]; continue }
        if ($line -match '^(\.\.\.|%)') { throw "YAML line $($i + 1): directives and document end markers are not supported" }
        if ($line -match '^---\s') { throw "YAML line $($i + 1): content after a document marker is not supported" }
        $text = $line.TrimStart(' ')
        $lines.Add((New-YamlLine ($line.Length - $text.Length) $text ($i + 1) $line))
    }
    & $flush
    return , $documents
}

function Get-YamlChild($Node, [string] $Key) {
    if ($Node -is [System.Collections.IDictionary] -and $Node.Contains($Key)) { return , $Node[$Key] }
    return , $null
}

function Add-YamlScalars($Node, $Accumulator) {
    if ($Node -is [System.Collections.IDictionary]) {
        foreach ($key in $Node.Keys) { $Accumulator.Add([string] $key); Add-YamlScalars $Node[$key] $Accumulator }
    } elseif ($Node -is [System.Collections.IList]) {
        foreach ($item in $Node) { Add-YamlScalars $item $Accumulator }
    } elseif ($null -ne $Node) {
        $Accumulator.Add([string] $Node)
    }
}

# Every Secret name referenced through any field whose name contains "secret".
function Add-YamlSecretReferences($Node, $Accumulator) {
    if ($Node -is [System.Collections.IDictionary]) {
        foreach ($key in $Node.Keys) {
            $value = $Node[$key]
            if ([string] $key -match '(?i)secret') {
                if ($value -is [string]) { $Accumulator.Add($value) }
                elseif ($value -is [System.Collections.IDictionary]) {
                    foreach ($field in @('name', 'secretName')) {
                        $named = Get-YamlChild $value $field
                        if ($named -is [string]) { $Accumulator.Add($named) }
                    }
                } elseif ($value -is [System.Collections.IList]) {
                    foreach ($item in $value) {
                        if ($item -is [string]) { $Accumulator.Add($item) }
                        $named = Get-YamlChild $item 'name'
                        if ($named -is [string]) { $Accumulator.Add($named) }
                    }
                }
            }
            Add-YamlSecretReferences $value $Accumulator
        }
    } elseif ($Node -is [System.Collections.IList]) {
        foreach ($item in $Node) { Add-YamlSecretReferences $item $Accumulator }
    }
}

function Test-YamlHasKey($Node, [string[]] $Keys) {
    if ($Node -is [System.Collections.IDictionary]) {
        foreach ($key in $Node.Keys) {
            if ($Keys -contains [string] $key) { return $true }
            if (Test-YamlHasKey $Node[$key] $Keys) { return $true }
        }
    } elseif ($Node -is [System.Collections.IList]) {
        foreach ($item in $Node) { if (Test-YamlHasKey $item $Keys) { return $true } }
    }
    return $false
}

function Get-YamlStringList($Node) {
    $result = New-Object System.Collections.Generic.List[string]
    if ($Node -is [System.Collections.IList]) { foreach ($item in $Node) { $result.Add([string] $item) } }
    elseif ($null -ne $Node) { $result.Add([string] $Node) }
    return , $result
}

# ================================================================ key material

$script:CommittedKeySlices = $null

function Get-CommittedKeySlices([string] $Root) {
    if ($null -ne $script:CommittedKeySlices) { return , $script:CommittedKeySlices }
    $slices = New-Object System.Collections.Generic.List[object]
    $servicesRoot = Join-Path $Root 'services'
    if (Test-Path -LiteralPath $servicesRoot) {
        foreach ($keyFile in @(Get-ChildItem -LiteralPath $servicesRoot -Recurse -File -Filter '*.pem' |
                Where-Object { $_.FullName -match '[\\/]src[\\/]main[\\/]resources[\\/]keys[\\/]' })) {
            $body = (@(Get-Content -LiteralPath $keyFile.FullName | Where-Object { $_ -and -not $_.StartsWith('-----') }) -join '') -replace '\s', ''
            if ($body.Length -ge 104) {
                $slices.Add([pscustomobject]@{ Name = $keyFile.FullName.Substring($Root.Length + 1); Slice = $body.Substring(64, 40) })
            }
        }
    }
    $script:CommittedKeySlices = $slices
    return , $slices
}

# Messages for key material in one string: PEM, committed-key material, or long
# base64 that decodes to either (or to DER, which starts "MII" in base64).
function Find-KeyMaterial([string] $Text, [string] $Where, $Slices, [int] $Depth = 0) {
    $found = New-Object System.Collections.Generic.List[string]
    if ($null -eq $Text -or $Text -eq '') { return , $found }
    $compact = $Text -replace '\s', ''
    if ($Text.Contains($PemMarker)) { $found.Add("$Where contains PEM key material") }
    foreach ($slice in $Slices) {
        if ($compact.Contains($slice.Slice)) { $found.Add("$Where contains material of committed key $($slice.Name)") }
    }
    foreach ($match in [regex]::Matches($compact, '[A-Za-z0-9+/_-]{64,}={0,2}')) {
        $candidate = $match.Value
        if ($candidate.StartsWith('MII')) { $found.Add("$Where contains base64 DER data (key or certificate material)") }
        if ($Depth -ge 2) { continue }
        $normalized = $candidate.Replace('-', '+').Replace('_', '/')
        while ($normalized.Length % 4 -ne 0) { $normalized += '=' }
        try { $decoded = [System.Text.Encoding]::GetEncoding(28591).GetString([Convert]::FromBase64String($normalized)) } catch { continue }
        foreach ($inner in (Find-KeyMaterial $decoded "$Where (base64-decoded)" $Slices ($Depth + 1))) { $found.Add($inner) }
    }
    return , $found
}

# ================================================================ Kubernetes

function Get-RestrictedFiles($Distribution) {
    # Private keys may only be named by the workloads that receive them; the R1
    # public key likewise. Kubernetes Secret keys spell "config/x" as "config__x".
    $restricted = [ordered]@{}
    foreach ($placement in ($Distribution.Placements | ForEach-Object { $_ })) {
        if ($placement.Master.EndsWith('.key.pem') -or $DestinationPolicy.Contains($placement.Destination)) {
            foreach ($name in @($placement.Destination, $placement.Destination.Replace('/', '__'))) {
                if (-not $restricted.Contains($name)) { $restricted[$name] = New-Object System.Collections.Generic.List[string] }
                if (-not $restricted[$name].Contains($placement.Consumer)) { $restricted[$name].Add($placement.Consumer) }
            }
        }
    }
    return $restricted
}

# Raw text that must never appear in a Kubernetes YAML file (comments ignored).
function Find-ForbiddenManifestContent([string] $Text, [string] $Label) {
    $violations = New-Object System.Collections.Generic.List[string]
    $lines = ($Text -replace "`r`n", "`n") -split "`n"
    for ($i = 0; $i -lt $lines.Count; $i++) {
        $line = $lines[$i]
        if ($line -match '^\s*#') { continue }
        $where = "$($Label):$($i + 1)"
        if ($line -match 'secretGenerator') { $violations.Add("$where uses a Kustomize secretGenerator") }
        if ($line -match 'hostPath') { $violations.Add("$where uses a hostPath volume") }
        if ($line -match 'resources/keys') { $violations.Add("$where references the committed development keys") }
        if ($line -match $ComposeVolumePattern -or $line -match '\bdev-secrets\b') { $violations.Add("$where references a Compose volume") }
    }
    return , $violations
}

# Whether $Path is $Root or under it, compared by whole path segments so that a sibling
# such as k8s-extra is never taken for k8s. Accepts either separator, so it behaves the
# same on every platform. Windows-style paths compare case-insensitively, as their file
# system does; others compare exactly. Expects a resolved path: any '..' is refused.
function Test-PathInsideRoot([string] $Path, [string] $Root) {
    $normalizedPath = ($Path -replace '\\', '/').TrimEnd('/')
    $normalizedRoot = ($Root -replace '\\', '/').TrimEnd('/')
    if ($normalizedPath -eq '' -or $normalizedRoot -eq '') { return $false }
    if (@($normalizedPath -split '/') -contains '..') { return $false }
    $comparison = [StringComparison]::Ordinal
    if ($normalizedRoot -match '^([A-Za-z]:|//)') { $comparison = [StringComparison]::OrdinalIgnoreCase }
    return ($normalizedPath + '/').StartsWith($normalizedRoot + '/', $comparison)
}

function Test-Kustomization($Document, [string] $Label, [string] $Directory, [string] $K8sRoot) {
    $violations = New-Object System.Collections.Generic.List[string]
    foreach ($key in @('generators', 'transformers', 'validators', 'helmCharts', 'helmChartInflationGenerator', 'helmGlobals', 'secretGenerator', 'openapi')) {
        if ($null -ne (Get-YamlChild $Document $key)) { $violations.Add("$($Label): '$key' is not allowed (plugins, Helm and generated Secrets are refused)") }
    }
    foreach ($key in @('resources', 'components', 'bases', 'crds', 'configurations')) {
        foreach ($entry in (Get-YamlStringList (Get-YamlChild $Document $key))) {
            if ($entry -match $RemoteResourcePattern) { $violations.Add("$($Label): remote $key entry is not allowed"); continue }
            $resolved = [System.IO.Path]::GetFullPath((Join-Path $Directory $entry))
            if (-not (Test-PathInsideRoot $resolved $K8sRoot)) {
                $violations.Add("$($Label): $key entry '$entry' points outside k8s/")
            }
        }
    }
    return , $violations
}

function Test-ManifestDocuments([string] $Text, [string] $Label, $Distribution, $Slices, [switch] $RequireNamespace) {
    $violations = New-Object System.Collections.Generic.List[string]
    foreach ($message in (Find-ForbiddenManifestContent $Text $Label)) { $violations.Add($message) }
    foreach ($message in (Find-KeyMaterial $Text $Label $Slices)) { $violations.Add($message) }
    $documents = $null
    try { $documents = ConvertFrom-SimpleYaml $Text } catch {
        $violations.Add("$($Label): cannot be verified: $($_.Exception.Message)")
        return , $violations
    }
    $restricted = Get-RestrictedFiles $Distribution
    $namespaceFound = $false
    $index = 0
    foreach ($document in $documents) {
        $index++
        if ($document -isnot [System.Collections.IDictionary]) { $violations.Add("$($Label): document $index is not a mapping"); continue }
        $kind = Get-YamlChild $document 'kind'
        $metadata = Get-YamlChild $document 'metadata'
        $name = Get-YamlChild $metadata 'name'
        if ($kind -isnot [string] -or $kind -eq '') { $violations.Add("$($Label): document $index has no kind"); continue }
        if ($name -isnot [string]) { $name = '' }
        $what = "$($Label): $kind $name"

        if ($kind -eq 'Secret') { $violations.Add("$what is a Secret object (Secrets are created by New-LocalSecrets.ps1, never committed)") }
        if ($kind -eq 'List' -or $kind -like '*List') { $violations.Add("$what is a List wrapper (not verifiable)") }
        if ($kind -eq 'PersistentVolume') { $violations.Add("$what is a static PersistentVolume (only dynamically provisioned claims are allowed)") }
        if (Test-YamlHasKey $document @('hostPath')) { $violations.Add("$what uses a hostPath volume") }
        if ($null -ne (Get-YamlChild $document 'binaryData')) { $violations.Add("$what carries binaryData") }

        $scalars = New-Object System.Collections.Generic.List[string]
        Add-YamlScalars $document $scalars
        foreach ($scalar in $scalars) {
            if ($scalar -match $HostStoragePattern) { $violations.Add("$what references Docker, WSL or kubelet host storage") }
            if ($scalar -match $ComposeVolumePattern) { $violations.Add("$what references a Compose volume") }
            foreach ($message in (Find-KeyMaterial $scalar $what $Slices)) { $violations.Add($message) }
        }

        $isWorkload = ($WorkloadKinds -contains $kind) -or (Test-YamlHasKey $document @('containers', 'initContainers', 'ephemeralContainers'))
        $references = New-Object System.Collections.Generic.List[string]
        Add-YamlSecretReferences $document $references
        foreach ($reference in ($references | Sort-Object -Unique)) {
            if (-not $isWorkload) { $violations.Add("$what references Secret '$reference' (only workloads may, and only their own)") }
            elseif ($reference -ne "$name-secrets") { $violations.Add("$what references Secret '$reference' (only $name-secrets is allowed)") }
        }
        foreach ($file in $restricted.Keys) {
            if (@($scalars | Where-Object { $_.Contains($file) }).Count -eq 0) { continue }
            if (-not $isWorkload) { $violations.Add("$what names restricted key file $file") }
            elseif (-not $restricted[$file].Contains($name)) { $violations.Add("$what names $file, allowed only for [$(Format-Set $restricted[$file])]") }
        }

        if ($kind -eq 'Role' -or $kind -eq 'ClusterRole') {
            if ($null -ne (Get-YamlChild $document 'aggregationRule')) { $violations.Add("$what aggregates other roles (not verifiable)") }
            $rules = Get-YamlChild $document 'rules'
            if ($rules -is [System.Collections.IList]) {
                foreach ($rule in $rules) {
                    $groups = Get-YamlStringList (Get-YamlChild $rule 'apiGroups')
                    $resources = Get-YamlStringList (Get-YamlChild $rule 'resources')
                    $coreGroup = ($groups.Count -eq 0) -or $groups.Contains('') -or $groups.Contains('*')
                    $secretResource = @($resources | Where-Object { $_ -match '^(secrets(/.*)?|\*)$' }).Count -gt 0
                    if ($coreGroup -and $secretResource) { $violations.Add("$what grants access to Secrets") }
                }
            }
        }
        if ($kind -eq 'RoleBinding' -or $kind -eq 'ClusterRoleBinding') {
            $roleName = Get-YamlChild (Get-YamlChild $document 'roleRef') 'name'
            if ($EscalatingRoles -contains $roleName) { $violations.Add("$what binds $roleName, which can read Secrets") }
        }
        if ($kind -eq 'Namespace' -and $name -eq 'talent-hiring' -and
                (Get-YamlChild (Get-YamlChild $metadata 'labels') 'pod-security.kubernetes.io/enforce') -eq 'restricted') {
            $namespaceFound = $true
        }
    }
    if ($RequireNamespace -and -not $namespaceFound) { $violations.Add("$($Label): no Namespace talent-hiring with pod-security enforce=restricted") }
    return , $violations
}

function Test-CommittedKeysAbsent([string] $Root, $Slices) {
    $violations = New-Object System.Collections.Generic.List[string]
    if (@($Slices | ForEach-Object { $_ }).Count -eq 0) {
        $violations.Add('no committed development keys found under services/*/src/main/resources/keys (expected some to compare against)')
        return , $violations
    }
    foreach ($file in @(Get-ChildItem -LiteralPath (Join-Path $Root 'k8s') -Recurse -File)) {
        $relative = $file.FullName.Substring($Root.Length + 1)
        foreach ($message in (Find-KeyMaterial ([System.IO.File]::ReadAllText($file.FullName)) $relative $Slices)) { $violations.Add($message) }
    }
    return , $violations
}

# The PostgreSQL init script exists twice: Compose mounts the source, kustomize
# (which reads only inside its own directory) packs the copy. Byte for byte, so
# line endings and a trailing newline count too.
$InitScriptSource = 'local-dev/docker/postgres/initdb/10-create-service-databases.sh'
$InitScriptCopy = 'k8s/base/postgres/initdb/10-create-service-databases.sh'

function Test-InitScriptCopy([byte[]] $Source, [byte[]] $Copy) {
    $violations = New-Object System.Collections.Generic.List[string]
    if ($null -eq $Source -or $Source.Length -eq 0) { $violations.Add("$InitScriptSource is missing or empty"); return , $violations }
    if ($null -eq $Copy -or $Copy.Length -eq 0) { $violations.Add("$InitScriptCopy is missing or empty"); return , $violations }
    if ($Source.Length -ne $Copy.Length) {
        $violations.Add("$InitScriptCopy differs from $InitScriptSource ($($Copy.Length) vs $($Source.Length) bytes); copy the source over it")
        return , $violations
    }
    for ($i = 0; $i -lt $Source.Length; $i++) {
        if ($Source[$i] -ne $Copy[$i]) { $violations.Add("$InitScriptCopy differs from $InitScriptSource at byte $i; copy the source over it"); break }
    }
    return , $violations
}

# Sizes belong in overlays: rendered base has no container resources, no claim
# size and no storage class; every rendered overlay sizes every claim and every
# container (CPU and memory requests, memory limit).
function Get-PodContainers($Node, $Accumulator) {
    if ($Node -is [System.Collections.IDictionary]) {
        foreach ($key in $Node.Keys) {
            if (@('containers', 'initContainers') -contains [string] $key -and $Node[$key] -is [System.Collections.IList]) {
                foreach ($container in $Node[$key]) { $Accumulator.Add($container) }
            } else {
                Get-PodContainers $Node[$key] $Accumulator
            }
        }
    } elseif ($Node -is [System.Collections.IList]) {
        foreach ($item in $Node) { Get-PodContainers $item $Accumulator }
    }
}

function Test-Sizing([string] $Text, [string] $Label, [switch] $Overlay) {
    $violations = New-Object System.Collections.Generic.List[string]
    $quantity = '^[0-9]+(\.[0-9]+)?(m|Ki|Mi|Gi|Ti|Pi|Ei|k|M|G|T|P|E)?$'
    $documents = $null
    try { $documents = ConvertFrom-SimpleYaml $Text } catch {
        $violations.Add("$($Label): cannot be verified: $($_.Exception.Message)")
        return , $violations
    }
    foreach ($document in $documents) {
        if ($document -isnot [System.Collections.IDictionary]) { continue }
        $kind = Get-YamlChild $document 'kind'
        $name = Get-YamlChild (Get-YamlChild $document 'metadata') 'name'
        $what = "$($Label): $kind $name"
        $spec = Get-YamlChild $document 'spec'
        if ($kind -eq 'PersistentVolumeClaim') {
            $resources = Get-YamlChild $spec 'resources'
            $storage = Get-YamlChild (Get-YamlChild $resources 'requests') 'storage'
            if ($Overlay) {
                if ($storage -isnot [string] -or $storage -notmatch $quantity) { $violations.Add("$what has no valid storage request") }
            } else {
                if ($null -ne $resources) { $violations.Add("$what sets a size in base (sizes belong in an overlay)") }
                if ($null -ne (Get-YamlChild $spec 'storageClassName')) { $violations.Add("$what sets a storage class in base (it belongs in an overlay)") }
            }
        }
        $containers = New-Object System.Collections.Generic.List[object]
        Get-PodContainers $document $containers
        foreach ($container in $containers) {
            $where = "$what container $(Get-YamlChild $container 'name')"
            $resources = Get-YamlChild $container 'resources'
            if ($Overlay) {
                $requests = Get-YamlChild $resources 'requests'
                $limits = Get-YamlChild $resources 'limits'
                foreach ($entry in @(@('requests', 'cpu', $requests), @('requests', 'memory', $requests), @('limits', 'memory', $limits))) {
                    $value = Get-YamlChild $entry[2] $entry[1]
                    if ($value -isnot [string] -or $value -notmatch $quantity) { $violations.Add("$where has no valid $($entry[0]).$($entry[1])") }
                }
            } elseif ($null -ne $resources) {
                $violations.Add("$where sets resources in base (sizes belong in an overlay)")
            }
        }
    }
    return , $violations
}

# ================================================================ image builds

$AllowedContextIncludes = @('!.mvn/', '!mvnw', '!pom.xml', '!src/main/')
$RequiredKeyExclusions = @('**/*.pem', '**/*.key', '**/*.p12', '**/*.jks')
$AllowedContextCopies = @('.mvn/', 'mvnw', 'pom.xml', 'src/main/')
# A service listed here is held to its own list instead of the Maven one above, so its
# allowances apply to no other service and it gains none of theirs.
$ServiceContextIncludes = @{ 'ai-service' = @('!requirements.txt', '!app/') }
$ServiceContextCopies = @{ 'ai-service' = @('requirements.txt', 'app/') }
$AllowedFrontendCopies = @('package.json', 'package-lock.json', 'index.html', 'vite.config.js', 'postcss.config.js', 'tailwind.config.js', 'src/')
# Key-like file types no .dockerignore excludes; such a file under src/main, or under a
# path below, would enter an image.
$UnexcludedKeyExtensions = @('.der', '.crt', '.cer', '.pfx')
# Built from another repository with its own Dockerfile: reported, not verified here.
$ExternalBuildServices = @('legacy-api')
# Scanned as well as each service's src/main: what a non-Maven image takes from its build context.
$AdditionalScannedSources = '^services[\\/]ai-service[\\/]app[\\/]'

function Get-IgnoreRules([string] $Text) {
    return , @((($Text -replace "`r`n", "`n") -split "`n") | ForEach-Object { $_.Trim() } | Where-Object { $_ -ne '' -and -not $_.StartsWith('#') })
}

function Get-DockerInstructions([string] $Text) {
    $instructions = New-Object System.Collections.Generic.List[object]
    $buffer = ''
    $start = 0
    $lines = ($Text -replace "`r`n", "`n") -split "`n"
    for ($i = 0; $i -lt $lines.Count; $i++) {
        $line = $lines[$i]
        if ($buffer -eq '') {
            if ($line.Trim() -eq '' -or $line.TrimStart().StartsWith('#')) { continue }
            $start = $i + 1
        } elseif ($line.TrimStart().StartsWith('#')) { continue }
        if ($line.TrimEnd().EndsWith('\')) { $buffer += $line.TrimEnd().TrimEnd('\') + ' '; continue }
        $buffer += $line
        if ($buffer.Trim() -match '^([A-Za-z]+)\s*(.*)$') {
            $instructions.Add([pscustomobject]@{ Line = $start; Instruction = $Matches[1].ToUpperInvariant(); Rest = $Matches[2] })
        }
        $buffer = ''
    }
    return , $instructions
}

function Get-ImageBuildInputs([string] $Root) {
    $services = [ordered]@{}
    foreach ($directory in @(Get-ChildItem -LiteralPath (Join-Path $Root 'services') -Directory | Sort-Object Name)) {
        $dockerfile = Join-Path $directory.FullName 'Dockerfile'
        if (-not (Test-Path -LiteralPath $dockerfile -PathType Leaf)) { continue }
        $ignore = Join-Path $directory.FullName '.dockerignore'
        $ignoreText = $null
        if (Test-Path -LiteralPath $ignore -PathType Leaf) { $ignoreText = [System.IO.File]::ReadAllText($ignore) }
        $services[$directory.Name] = @{
            Dockerfile = [System.IO.File]::ReadAllText($dockerfile)
            Ignore     = $ignoreText
            HasKeys    = Test-Path -LiteralPath (Join-Path $directory.FullName 'src\main\resources\keys')
        }
    }
    $embedded = [regex]::Escape($PemMarker) + '[A-Z ]*PRIVATE KEY-----\s*(\\n|\r?\n)\s*"?[A-Za-z0-9+/]{40,}'
    $sources = New-Object System.Collections.Generic.List[object]
    foreach ($file in @(Get-ChildItem -LiteralPath (Join-Path $Root 'services') -Recurse -File |
            Where-Object { $_.FullName -match '[\\/]src[\\/]main[\\/]' -or $_.FullName.Substring($Root.Length + 1) -match $AdditionalScannedSources })) {
        $relative = $file.FullName.Substring($Root.Length + 1)
        $inKeys = $file.FullName -match '[\\/]src[\\/]main[\\/]resources[\\/]keys[\\/]'
        $embeds = $false
        if (-not $inKeys -and $file.Length -lt 1048576) { $embeds = [System.IO.File]::ReadAllText($file.FullName) -match $embedded }
        $sources.Add([pscustomobject]@{ Path = $relative; Extension = $file.Extension.ToLowerInvariant(); EmbedsPrivateKey = $embeds })
    }
    $read = { param($p) $full = Join-Path $Root $p; if (Test-Path -LiteralPath $full -PathType Leaf) { [System.IO.File]::ReadAllText($full) } else { $null } }
    return @{
        Services = $services; Sources = $sources
        Compose = (& $read 'compose.yaml'); FrontendIgnore = (& $read 'frontend\.dockerignore'); RootIgnore = (& $read '.dockerignore')
    }
}

# A shallow copy whose service entries and sources can be changed independently (self-tests).
function Copy-ImageBuildInputs($Inputs) {
    $services = [ordered]@{}
    foreach ($name in $Inputs.Services.Keys) { $services[$name] = $Inputs.Services[$name].Clone() }
    $sources = New-Object System.Collections.Generic.List[object]
    foreach ($source in $Inputs.Sources) { $sources.Add($source) }
    return @{ Services = $services; Sources = $sources; Compose = $Inputs.Compose; FrontendIgnore = $Inputs.FrontendIgnore; RootIgnore = $Inputs.RootIgnore }
}

function Test-ImageBuildPolicy($Inputs) {
    $violations = New-Object System.Collections.Generic.List[string]
    if ($Inputs.Services.Count -eq 0) { $violations.Add('no service Dockerfiles found'); return , $violations }

    foreach ($service in $Inputs.Services.Keys) {
        $entry = $Inputs.Services[$service]
        $allowedIncludes = $AllowedContextIncludes
        if ($ServiceContextIncludes.ContainsKey($service)) { $allowedIncludes = $ServiceContextIncludes[$service] }
        $allowedCopies = $AllowedContextCopies
        if ($ServiceContextCopies.ContainsKey($service)) { $allowedCopies = $ServiceContextCopies[$service] }
        # .dockerignore: an allowlist that excludes key material after its last re-include
        if ($null -eq $entry.Ignore) {
            $violations.Add("services/$service has no .dockerignore")
        } else {
            $rules = Get-IgnoreRules $entry.Ignore
            if ($rules.Count -eq 0 -or $rules[0] -ne '*') { $violations.Add("services/$service/.dockerignore does not start with '*' (an allowlist)") }
            $lastInclude = -1
            for ($i = 0; $i -lt $rules.Count; $i++) {
                if ($rules[$i].StartsWith('!')) {
                    $lastInclude = $i
                    if ($allowedIncludes -notcontains $rules[$i]) { $violations.Add("services/$service/.dockerignore re-includes '$($rules[$i])'") }
                }
            }
            $after = @()
            if ($lastInclude + 1 -lt $rules.Count) { $after = @($rules[($lastInclude + 1)..($rules.Count - 1)]) }
            foreach ($required in $RequiredKeyExclusions) {
                if ($after -notcontains $required) { $violations.Add("services/$service/.dockerignore does not exclude $required after its last re-include") }
            }
            if ($entry.HasKeys -and $after -notcontains 'src/main/resources/keys/' -and $after -notcontains 'src/main/resources/keys') {
                $violations.Add("services/$service/.dockerignore does not exclude src/main/resources/keys/ after its last re-include")
            }
        }
        # Dockerfile: what it takes from the build context, and the key guard
        $instructions = Get-DockerInstructions $entry.Dockerfile
        $stages = @($instructions | Where-Object { $_.Instruction -eq 'FROM' -and $_.Rest -match '(?i)\sAS\s+(\S+)\s*$' } | ForEach-Object { if ($_.Rest -match '(?i)\sAS\s+(\S+)\s*$') { $Matches[1] } })
        $guarded = $false
        foreach ($instruction in $instructions) {
            $where = "services/$service/Dockerfile:$($instruction.Line)"
            switch ($instruction.Instruction) {
                'ADD' { $violations.Add("$where uses ADD (only COPY of reviewed paths is allowed)") }
                'COPY' {
                    if ($instruction.Rest.TrimStart().StartsWith('[')) { $violations.Add("$where uses the JSON form of COPY (not verifiable)"); break }
                    $words = @(-split $instruction.Rest)
                    $from = ($words | Where-Object { $_ -like '--from=*' } | Select-Object -First 1)
                    $paths = @($words | Where-Object { -not $_.StartsWith('--') })
                    $sourcePaths = @()
                    if ($paths.Count -gt 1) { $sourcePaths = @($paths[0..($paths.Count - 2)]) }
                    if ($null -eq $from) {
                        foreach ($path in $sourcePaths) { if ($allowedCopies -notcontains $path) { $violations.Add("$where copies '$path' from the build context") } }
                    } elseif ($from -eq '--from=frontend-src') {
                        if ($service -ne 'api-gateway') { $violations.Add("$where copies from the frontend context") }
                        foreach ($path in $sourcePaths) { if ($AllowedFrontendCopies -notcontains $path) { $violations.Add("$where copies '$path' from the frontend context") } }
                    } elseif ($stages -notcontains $from.Substring(7)) {
                        $violations.Add("$where copies from '$($from.Substring(7))', which is not a build stage of this Dockerfile")
                    }
                }
                'RUN' {
                    foreach ($mount in [regex]::Matches($instruction.Rest, '--mount=(\S+)')) {
                        if ($mount.Groups[1].Value -notmatch '^type=cache(,|$)') { $violations.Add("$where mounts something other than a build cache") }
                    }
                    if ($instruction.Rest.Contains("find target/classes -name '*.pem'") -and $instruction.Rest.Contains('exit 1')) { $guarded = $true }
                }
            }
        }
        if ($entry.HasKeys -and -not $guarded) { $violations.Add("services/$service/Dockerfile lacks the build guard that fails when a *.pem reaches target/classes") }
    }

    # compose.yaml: one context per service; only api-gateway adds the frontend
    if ($null -eq $Inputs.Compose) {
        $violations.Add('compose.yaml not found')
    } else {
        $blocks = [ordered]@{}
        $current = $null
        $inServices = $false
        foreach ($line in (($Inputs.Compose -replace "`r`n", "`n") -split "`n")) {
            if ($line -match '^services:\s*$') { $inServices = $true; continue }
            if ($inServices -and $line -match '^[A-Za-z]') { $inServices = $false }
            if (-not $inServices -or $line -match '^\s*#') { continue }
            if ($line -match '^  ([A-Za-z0-9][A-Za-z0-9_.-]*):\s*$') { $current = $Matches[1]; $blocks[$current] = New-Object System.Collections.Generic.List[string]; continue }
            if ($null -ne $current) { $blocks[$current].Add($line) }
        }
        foreach ($service in $blocks.Keys) {
            $lines = @($blocks[$service])
            if (@($lines | Where-Object { $_ -match '^\s+build:' }).Count -eq 0) { continue }
            if ($ExternalBuildServices -contains $service) { continue }
            $text = $lines -join "`n"
            $context = $null
            if ($text -match 'context:\s*([^\s},]+)') { $context = $Matches[1] }
            if ($context -ne "./services/$service") { $violations.Add("compose service $service builds from '$context', expected ./services/$service") }
            if (-not $Inputs.Services.Contains($service)) { $violations.Add("compose service $service has no services/$service/Dockerfile") }
            $extra = New-Object System.Collections.Generic.List[string]
            for ($i = 0; $i -lt $lines.Count; $i++) {
                if ($lines[$i] -match '^(\s+)additional_contexts:\s*$') {
                    $indent = $Matches[1].Length
                    for ($j = $i + 1; $j -lt $lines.Count; $j++) {
                        if ($lines[$j].Trim() -eq '') { continue }
                        if (($lines[$j].Length - $lines[$j].TrimStart().Length) -le $indent) { break }
                        $extra.Add((ConvertTo-Collapsed $lines[$j]))
                    }
                } elseif ($lines[$i] -match 'additional_contexts:\s*\S') { $extra.Add('(inline additional_contexts)') }
            }
            $expected = @()
            if ($service -eq 'api-gateway') { $expected = @('frontend-src: ./frontend') }
            if (-not (Test-SameSet @($extra) $expected)) { $violations.Add("compose service $service has additional build contexts [$(Format-Set @($extra))], expected [$(Format-Set $expected)]") }
        }
    }

    foreach ($pair in @(@{ Name = 'frontend/.dockerignore'; Text = $Inputs.FrontendIgnore }, @{ Name = '.dockerignore'; Text = $Inputs.RootIgnore })) {
        if ($null -eq $pair.Text) { $violations.Add("$($pair.Name) not found"); continue }
        $rules = Get-IgnoreRules $pair.Text
        foreach ($required in @('**/*.pem', '**/*.key')) { if ($rules -notcontains $required) { $violations.Add("$($pair.Name) does not exclude $required") } }
        if (@($rules | Where-Object { $_.StartsWith('!') -and $_ -match '(?i)pem|key|keys' }).Count -gt 0) { $violations.Add("$($pair.Name) re-includes key material") }
    }

    foreach ($source in $Inputs.Sources) {
        if ($UnexcludedKeyExtensions -contains $source.Extension) { $violations.Add("$($source.Path) is a key-like file type no .dockerignore excludes") }
        if ($source.EmbedsPrivateKey) { $violations.Add("$($source.Path) embeds a PEM private key and would enter the image") }
    }
    return , $violations
}

function Test-GeneratorImageInspect([string] $InspectOutput, [string] $ExpectedImage) {
    $expectedDigest = $ExpectedImage -replace '^.*@', ''
    $parts = $InspectOutput -split '\|', 4
    if ($parts.Count -ne 4 -or $parts[3] -ne 'linux') { return 'not a Linux image' }
    if ($parts[2] -ne 'null' -and $parts[2] -ne '{}' -and $parts[2] -ne '') { return 'declares volumes' }
    $repoDigests = $parts[1]
    if ($repoDigests -eq 'null' -or $repoDigests -eq '[]' -or $repoDigests -notmatch [regex]::Escape("@$expectedDigest")) {
        return "digest mismatch (expected $expectedDigest in RepoDigests)"
    }
    return $null
}

# ================================================================ New-LocalSecrets.ps1

function Get-AstTokenText($Tokens, $Extent) {
    $parts = @($Tokens | Where-Object {
        $_.Extent.StartOffset -ge $Extent.StartOffset -and $_.Extent.EndOffset -le $Extent.EndOffset -and
        @('Comment', 'NewLine', 'LineContinuation', 'EndOfInput') -notcontains [string] $_.Kind
    } | ForEach-Object { $_.Text })
    return ($parts -join ' ')
}

function Test-Inside($Inner, $Outer) {
    return ($null -ne $Outer -and $Inner.Extent.StartOffset -ge $Outer.Extent.StartOffset -and $Inner.Extent.EndOffset -le $Outer.Extent.EndOffset)
}

function Get-EnclosingFunctionName($Node) {
    $parent = $Node.Parent
    while ($null -ne $parent) {
        if ($parent -is [System.Management.Automation.Language.FunctionDefinitionAst]) { return $parent.Name }
        $parent = $parent.Parent
    }
    return ''
}

function Test-SecretScriptText([string] $Text, $Distribution, [switch] $SkipPins) {
    $violations = New-Object System.Collections.Generic.List[string]
    $tokens = $null
    $errors = $null
    $ast = [System.Management.Automation.Language.Parser]::ParseInput($Text, [ref] $tokens, [ref] $errors)
    foreach ($parseError in @($errors)) { $violations.Add("script line $($parseError.Extent.StartLineNumber): parse error: $($parseError.Message)") }
    if (@($errors).Count -gt 0) { return , $violations }
    $A = 'System.Management.Automation.Language'

    # --- parameters: the opt-ins and the digest-pinned image
    $parameters = @{}
    if ($null -ne $ast.ParamBlock) { foreach ($p in $ast.ParamBlock.Parameters) { $parameters[$p.Name.VariablePath.UserPath] = $p } }
    if ((Format-Set @($parameters.Keys)) -ne 'ConfirmClusterUid, CreateSecrets, GeneratorImage') {
        $violations.Add("script parameters are [$(Format-Set @($parameters.Keys))], expected exactly CreateSecrets, ConfirmClusterUid, GeneratorImage")
    } else {
        if ($parameters['CreateSecrets'].StaticType -ne [System.Management.Automation.SwitchParameter]) { $violations.Add('-CreateSecrets is not a switch') }
        $uidPattern = @($parameters['ConfirmClusterUid'].Attributes | Where-Object { $_.TypeName.Name -eq 'ValidatePattern' } | ForEach-Object { $_.PositionalArguments[0].Value })
        if ($uidPattern -notcontains $UuidPattern) { $violations.Add('-ConfirmClusterUid is not validated as a UID') }
        $imagePattern = @($parameters['GeneratorImage'].Attributes | Where-Object { $_.TypeName.Name -eq 'ValidatePattern' } | ForEach-Object { $_.PositionalArguments[0].Value })
        if ($imagePattern.Count -ne 1 -or -not $imagePattern[0].EndsWith('@sha256:[0-9a-f]{64}$')) { $violations.Add('-GeneratorImage is not required to be pinned by digest') }
    }

    # --- constants: assigned once, to the reviewed values
    $assignments = @($ast.FindAll({ param($n) $n -is [System.Management.Automation.Language.AssignmentStatementAst] }, $true))
    foreach ($constant in $ScriptConstants.Keys) {
        $sites = @($assignments | Where-Object { $_.Left.Extent.Text -eq "`$$constant" })
        if ($sites.Count -ne 1 -or $sites[0].Right.Extent.Text -ne $ScriptConstants[$constant]) { $violations.Add("`$$constant must be assigned exactly once, to $($ScriptConstants[$constant])") }
    }
    $consumerSites = @($assignments | Where-Object { $_.Left.Extent.Text -eq '$KubernetesConsumers' })
    if ($consumerSites.Count -ne 1) {
        $violations.Add('$KubernetesConsumers must be assigned exactly once')
    } else {
        $consumers = @($consumerSites[0].Right.FindAll({ param($n) $n -is [System.Management.Automation.Language.StringConstantExpressionAst] }, $true) | ForEach-Object { $_.Value })
        $known = @($Distribution.Placements | ForEach-Object { $_.Consumer } | Sort-Object -Unique)
        if ($consumers.Count -eq 0) { $violations.Add('$KubernetesConsumers is empty') }
        foreach ($consumer in $consumers) {
            if ($known -notcontains $consumer) { $violations.Add("the script packages '$consumer', which generate.sh does not distribute to") }
            if ($consumer -notmatch '^[a-z0-9]+(-[a-z0-9]+)*$') { $violations.Add("consumer name '$consumer' is not a plain name") }
        }
    }

    # --- process invocation: docker/kubectl only in their wrappers, nothing else
    $commands = @($ast.FindAll({ param($n) $n -is [System.Management.Automation.Language.CommandAst] }, $true))
    $nativeSites = @{ 'Invoke-Docker' = 0; 'Invoke-Kubectl' = 0 }
    foreach ($command in $commands) {
        $name = $command.GetCommandName()
        $operator = [string] $command.InvocationOperator
        if ($operator -eq 'Dot') { $violations.Add("script line $($command.Extent.StartLineNumber): dot-sourcing is not allowed") }
        if ($name -eq 'docker' -or $name -eq 'kubectl' -or $operator -eq 'Ampersand') {
            $wrapper = Get-EnclosingFunctionName $command
            $expected = @{ docker = 'Invoke-Docker'; kubectl = 'Invoke-Kubectl' }
            $collapsed = ConvertTo-Collapsed $command.Extent.Text
            if ($operator -ne 'Ampersand' -or ($name -ne 'docker' -and $name -ne 'kubectl') -or $wrapper -ne $expected[$name] -or
                    $collapsed -ne "& $name --context `$$(@{ docker = 'DockerContextName'; kubectl = 'KubeContextName' }[$name]) @Arguments") {
                $violations.Add("script line $($command.Extent.StartLineNumber): process invocation outside the reviewed docker/kubectl wrappers")
            } else { $nativeSites[$wrapper]++ }
        }
    }
    foreach ($wrapper in $nativeSites.Keys) { if ($nativeSites[$wrapper] -ne 1) { $violations.Add("$wrapper must run its tool exactly once, with its fixed context") } }
    $nonComment = @($tokens | Where-Object { [string] $_.Kind -ne 'Comment' })
    foreach ($token in $nonComment) {
        if ($token.Text -match 'Diagnostics\.Process|ProcessStartInfo') { $violations.Add("script line $($token.Extent.StartLineNumber): .NET process start is not allowed") }
        if ($token.Text -match $ComposeVolumePattern) { $violations.Add("script line $($token.Extent.StartLineNumber): references a Compose volume") }
        if ($token.Text -match '^["'']?--(context|kubeconfig|server|host)\b' -and @('Invoke-Docker', 'Invoke-Kubectl') -notcontains (Get-EnclosingFunctionName ($ast.Find({ param($n) $n.Extent.StartOffset -eq $token.Extent.StartOffset }, $true)))) {
            $violations.Add("script line $($token.Extent.StartLineNumber): only the wrappers may choose a context, kubeconfig or server")
        }
        if ($token.Text -match '(?i)\bDns\b|GetHostAddresses|GetHostEntry|GetHostByName|Resolve-DnsName') {
            $violations.Add("script line $($token.Extent.StartLineNumber): host-name resolution is not allowed (endpoints must be IP literals)")
        }
    }

    # --- functions: exactly the reviewed set (no unreviewed helper)
    $definitions = @($ast.FindAll({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true))
    $definedFunctions = @($definitions | ForEach-Object { $_.Name })
    $reviewedFunctions = @($ScriptFunctionHashes.Keys) + 'Get-SecretName'
    foreach ($function in $definedFunctions) {
        if ($reviewedFunctions -notcontains $function) { $violations.Add("unreviewed function $function") }
    }

    # --- commands, .NET calls and output: only what the reviewed design needs
    foreach ($command in $commands) {
        $name = $command.GetCommandName()
        if ($null -eq $name) { continue }   # dynamic invocation: reported above
        $line = $command.Extent.StartLineNumber
        $owner = Get-EnclosingFunctionName $command
        if ($ScriptAllowedCommands -notcontains $name -and $definedFunctions -notcontains $name) {
            $violations.Add("script line $($line): command '$name' is not allowed (nothing may read, write, copy, export or transcribe files, or start processes)")
            continue
        }
        if ($ScriptCommandPlaces.ContainsKey($name) -and $ScriptCommandPlaces[$name] -notcontains $owner) {
            $violations.Add("script line $($line): '$name' is not allowed in $(if ($owner) { $owner } else { 'the main block' })")
        }
        if ($name -eq 'New-Object') {
            $elements = @($command.CommandElements | Select-Object -Skip 1 | Where-Object { $_ -isnot [System.Management.Automation.Language.CommandParameterAst] })
            $typeName = ''
            if ($elements.Count -gt 0) { $typeName = $elements[0].Extent.Text }
            $allowedIn = $ScriptNewObjectTypes[$typeName]
            if ($null -eq $allowedIn -or ($allowedIn -ne '*' -and $allowedIn -ne $owner)) { $violations.Add("script line $($line): New-Object $typeName is not allowed here") }
        }
        if ($name -eq 'Write-Host') {
            foreach ($element in @($command.CommandElements | Select-Object -Skip 1)) {
                if ($element -is [System.Management.Automation.Language.CommandParameterAst]) { $violations.Add("script line $($line): Write-Host parameters are not allowed"); continue }
                if ($element -is [System.Management.Automation.Language.StringConstantExpressionAst]) { continue }
                foreach ($variable in @($element.FindAll({ param($n) $n -is [System.Management.Automation.Language.VariableExpressionAst] }, $true))) {
                    $reference = $variable
                    while (($reference.Parent -is [System.Management.Automation.Language.MemberExpressionAst] -and $reference.Parent.Expression -eq $reference) -or
                            ($reference.Parent -is [System.Management.Automation.Language.IndexExpressionAst] -and $reference.Parent.Target -eq $reference)) {
                        $reference = $reference.Parent
                    }
                    $text = ConvertTo-Collapsed $reference.Extent.Text
                    if ($ScriptWriteHostReferences -notcontains $text) { $violations.Add("script line $($line): Write-Host shows '$text', which is not an allowlisted name") }
                }
                foreach ($inner in @($element.FindAll({ param($n) $n -is [System.Management.Automation.Language.CommandAst] }, $true))) {
                    if ($ScriptWriteHostCommands -notcontains $inner.GetCommandName()) { $violations.Add("script line $($line): Write-Host runs '$($inner.GetCommandName())'") }
                }
                if ($null -ne $element.Find({ param($n) $n -is [System.Management.Automation.Language.InvokeMemberExpressionAst] }, $true)) {
                    $violations.Add("script line $($line): Write-Host calls a method")
                }
            }
        }
    }
    foreach ($call in @($ast.FindAll({ param($n) $n -is [System.Management.Automation.Language.InvokeMemberExpressionAst] }, $true))) {
        $member = $call.Member.Extent.Text.Trim("'", '"')
        $owner = Get-EnclosingFunctionName $call
        if ($call.Static) {
            $typeName = ''
            if ($call.Expression -is [System.Management.Automation.Language.TypeExpressionAst]) { $typeName = $call.Expression.TypeName.FullName -replace '^System\.', '' }
            $allowedIn = $ScriptStaticMethods["$($typeName)::$member"]
            if ($null -eq $allowedIn -or ($allowedIn -ne '*' -and $allowedIn -ne $owner)) {
                $violations.Add("script line $($call.Extent.StartLineNumber): [$typeName]::$member is not allowed here")
            }
        } elseif ($ScriptDeniedMethods -contains $member) {
            $violations.Add("script line $($call.Extent.StartLineNumber): method .$member (file content access) is not allowed")
        }
    }
    # Nothing may write to the output stream (a script's output is printed):
    # every statement is an assignment, a control statement, or a call that
    # returns nothing. Values leave functions only through "return".
    foreach ($pipeline in @($ast.FindAll({ param($n) $n -is [System.Management.Automation.Language.PipelineAst] -and
            ($n.Parent -is [System.Management.Automation.Language.StatementBlockAst] -or $n.Parent -is [System.Management.Automation.Language.NamedBlockAst]) }, $true))) {
        # Statements inside an expression (@( ), $( ), ( ), or a filter block
        # for Where-Object / ForEach-Object) produce a value that is captured
        # by that expression, not printed; the expression's own statement is
        # checked instead.
        $inExpression = $false
        $parent = $pipeline.Parent
        while ($null -ne $parent -and -not ($parent -is [System.Management.Automation.Language.ScriptBlockAst] -and
                ($null -eq $parent.Parent -or $parent.Parent -is [System.Management.Automation.Language.FunctionDefinitionAst]))) {
            if ($parent -is [System.Management.Automation.Language.ScriptBlockExpressionAst] -or $parent -is [System.Management.Automation.Language.ArrayExpressionAst] -or
                    $parent -is [System.Management.Automation.Language.SubExpressionAst] -or $parent -is [System.Management.Automation.Language.ParenExpressionAst]) {
                $inExpression = $true; break
            }
            $parent = $parent.Parent
        }
        if ($inExpression) { continue }
        $last = $pipeline.PipelineElements[-1]
        $void = $false
        if ($last -is [System.Management.Automation.Language.CommandAst]) { $void = $ScriptVoidCommands -contains $last.GetCommandName() }
        elseif ($pipeline.PipelineElements.Count -eq 1 -and $last -is [System.Management.Automation.Language.CommandExpressionAst]) {
            $expression = $last.Expression
            if ($expression -is [System.Management.Automation.Language.ConvertExpressionAst] -and $expression.Type.TypeName.Name -eq 'void') { $void = $true }
            elseif ($expression -is [System.Management.Automation.Language.InvokeMemberExpressionAst] -and $ScriptVoidMethods -contains $expression.Member.Extent.Text) { $void = $true }
        }
        if (-not $void) { $violations.Add("script line $($pipeline.Extent.StartLineNumber): statement may write to the output stream") }
    }

    # --- call sites: exactly the reviewed docker/kubectl operations (a pin)
    $pinnedTools = @(@{ Name = 'Invoke-Docker'; Expected = $ScriptDockerCalls }, @{ Name = 'Invoke-Kubectl'; Expected = $ScriptKubectlCalls })
    if ($SkipPins) { $pinnedTools = @() }
    foreach ($tool in $pinnedTools) {
        $actual = @($commands | Where-Object { $_.GetCommandName() -eq $tool.Name } | ForEach-Object {
            if ($_.CommandElements.Count -lt 2) { '(no arguments)' } else { ConvertTo-Collapsed $_.CommandElements[1].Extent.Text }
        })
        $unexpected = New-Object System.Collections.Generic.List[string]
        $remaining = New-Object System.Collections.Generic.List[string]
        foreach ($e in $tool.Expected) { $remaining.Add((ConvertTo-Collapsed $e)) }
        foreach ($a in $actual) { if ($remaining.Contains($a)) { [void] $remaining.Remove($a) } else { $unexpected.Add($a) } }
        foreach ($u in $unexpected) { $violations.Add("unreviewed $($tool.Name) call: $u") }
        foreach ($m in $remaining) { $violations.Add("reviewed $($tool.Name) call missing: $m") }
    }

    # --- the generator container
    $createFunction = $ast.Find({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -eq 'Get-GeneratorCreateArguments' }, $true)
    $createArray = $null
    if ($null -ne $createFunction) { $createArray = $createFunction.Body.Find({ param($n) $n -is [System.Management.Automation.Language.ArrayLiteralAst] }, $true) }
    if ($null -eq $createArray) {
        $violations.Add('Get-GeneratorCreateArguments does not return a literal argument list')
    } else {
        $elements = @($createArray.Elements | ForEach-Object { ConvertTo-Collapsed $_.Extent.Text })
        $bare = @($elements | ForEach-Object { $_.Trim("'", '"') })
        $at = { param($flag) [array]::IndexOf($bare, $flag) }
        if ((& $at '--network') -lt 0 -or $bare[(& $at '--network') + 1] -ne 'none') { $violations.Add('the generator container does not run with --network none') }
        if ((& $at '--pull') -lt 0 -or $bare[(& $at '--pull') + 1] -ne 'never') { $violations.Add('the generator container may pull an image (--pull never missing)') }
        $mounts = @(for ($i = 0; $i -lt $bare.Count; $i++) { if ($bare[$i] -eq '--mount') { $elements[$i + 1] } })
        if ($mounts.Count -ne 1 -or $mounts[0] -ne '"type=bind,source=$GeneratorScripts,target=/scripts,readonly"') {
            $violations.Add('the generator container must have exactly one mount: the generator directory, bind, read-only')
        }
        foreach ($element in $bare) {
            foreach ($option in $DockerForbiddenOptions) {
                if ($element -eq $option -or $element.StartsWith("$option=")) { $violations.Add("the generator container uses $option") }
            }
            if ($element -match 'type=volume|type=tmpfs') { $violations.Add('the generator container uses a volume mount') }
        }
        if (-not $SkipPins -and (($elements -join ' | ') -ne (($ScriptCreateArguments | ForEach-Object { ConvertTo-Collapsed $_ }) -join ' | '))) {
            $violations.Add('the generator container arguments differ from the reviewed list')
        }
    }

    # --- file copies: one listed consumer at a time, only /secrets/<consumer>
    $copies = @($commands | Where-Object { $_.GetCommandName() -eq 'Invoke-Docker' -and $_.CommandElements.Count -ge 2 -and $_.CommandElements[1].Extent.Text -match "^@\(\s*'cp'" })
    if ($copies.Count -ne 1) { $violations.Add('expected exactly one docker cp call site') }
    $copyFunction = $ast.Find({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -eq 'Copy-ConsumerFiles' }, $true)
    foreach ($copy in $copies) {
        $guard = -1
        if ($null -ne $copyFunction) { $guard = $copyFunction.Body.Extent.Text.IndexOf('if ($KubernetesConsumers -notcontains $Consumer) { throw') }
        if ((Get-EnclosingFunctionName $copy) -ne 'Copy-ConsumerFiles' -or
                $copy.CommandElements[1].Extent.Text -notmatch ([regex]::Escape("@('cp', `"`$(`$ContainerName):/secrets/`$Consumer`",")) -or
                $guard -lt 0 -or $copyFunction.Extent.StartOffset + $guard -gt $copy.Extent.StartOffset) {
            $violations.Add("script line $($copy.Extent.StartLineNumber): docker cp must copy exactly /secrets/<consumer> of one listed consumer, inside Copy-ConsumerFiles, after checking the consumer")
        }
    }
    $copyCalls = @($commands | Where-Object { $_.GetCommandName() -eq 'Copy-ConsumerFiles' })
    if ($copyCalls.Count -ne 1) { $violations.Add('Copy-ConsumerFiles must be called exactly once (inside the creation loop)') }
    foreach ($call in $copyCalls) {
        $loop = $call.Parent
        while ($null -ne $loop -and $loop -isnot [System.Management.Automation.Language.ForEachStatementAst]) { $loop = $loop.Parent }
        if ($null -eq $loop -or $loop.Condition.Extent.Text -ne '$KubernetesConsumers' -or (ConvertTo-Collapsed $call.Extent.Text) -ne 'Copy-ConsumerFiles $containerName $workDirectory $consumer') {
            $violations.Add("script line $($call.Extent.StartLineNumber): Copy-ConsumerFiles must stage one consumer per iteration of the creation loop")
        }
    }
    $stagedRemover = $ast.Find({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -eq 'Remove-StagedFiles' }, $true)
    if ($null -eq $stagedRemover -or $stagedRemover.Body.Extent.Text -notmatch [regex]::Escape('if (-not $Path.StartsWith($parent') -or
            $stagedRemover.Body.Extent.Text -notmatch [regex]::Escape('if (Test-Path -LiteralPath $Path) { throw')) {
        $violations.Add('Remove-StagedFiles must refuse paths outside the temporary directory and fail if the files remain')
    }
    $imageAssert = $ast.Find({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -eq 'Assert-GeneratorImage' }, $true)
    if ($null -eq $imageAssert -or
        $imageAssert.Body.Extent.Text -notmatch [regex]::Escape('{{.ID}}|{{json .RepoDigests}}|{{json .Config.Volumes}}|{{.Os}}') -or
        $imageAssert.Body.Extent.Text -notmatch [regex]::Escape('$repoDigests -notmatch') -or
        $imageAssert.Body.Extent.Text -match [regex]::Escape('$id -eq $expectedDigest') -or
        $imageAssert.Body.Extent.Text -notmatch [regex]::Escape('@$expectedDigest')) {
        $violations.Add('Assert-GeneratorImage must inspect image RepoDigests and require an exact matching repository digest without accepting image Id')
    }

    # --- Kubernetes operations: one delete, inside the UID-checking function
    $kubectlSites = @($commands | Where-Object { $_.GetCommandName() -eq 'Invoke-Kubectl' -and $_.CommandElements.Count -ge 2 })
    foreach ($site in $kubectlSites) {
        $argumentText = $site.CommandElements[1].Extent.Text
        if ($argumentText -match "'(apply|replace|patch|edit|scale|annotate|exec|cp|port-forward|proxy|run|drain|cordon|taint|auth)'" -or
                $argumentText -match "'--(all|force|grace-period|selector|kubeconfig)'|'-l'|'-A'") {
            $violations.Add("script line $($site.Extent.StartLineNumber): disallowed kubectl operation or option")
        }
        if ($argumentText -match "'delete'") {
            $violations.Add("script line $($site.Extent.StartLineNumber): unconditional kubectl delete is forbidden without server-side UID precondition")
        }
    }
    $ownedFunction = $ast.Find({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -eq 'Remove-OwnedSecret' }, $true)
    if ($null -eq $ownedFunction) {
        $violations.Add('function Remove-OwnedSecret is missing')
    } else {
        if ($ownedFunction.Body.Extent.Text -notmatch [regex]::Escape('$ExpectedUid -notmatch')) {
            $violations.Add('Remove-OwnedSecret must validate expected UID parameter')
        }
        if ($ownedFunction.Body.Extent.Text -notmatch 'throw\s+["'']Automatic rollback deletion of Secret') {
            $violations.Add('Remove-OwnedSecret must disable automatic deletion and throw to prevent replacement races without server-side UID precondition')
        }
        if ($ownedFunction.Body.Extent.Text -match "'delete'") {
            $violations.Add('Remove-OwnedSecret must not fall back to an unconditional name-based delete')
        }
    }
    $enterLock = $ast.Find({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -eq 'Enter-RunLock' }, $true)
    if ($null -eq $enterLock -or $enterLock.Body.Extent.Text -notmatch [regex]::Escape('$path = Get-LockPath')) {
        $violations.Add('Enter-RunLock must obtain lock path from Get-LockPath')
    }

    # --- gates: dry-run first, then the confirmed-UID branch for every change
    $top = @($ast.EndBlock.Statements)
    $gateIndex = -1
    for ($i = 0; $i -lt $top.Count; $i++) {
        if ($top[$i] -is [System.Management.Automation.Language.IfStatementAst] -and (ConvertTo-Collapsed $top[$i].Clauses[0].Item1.Extent.Text) -eq '-not $CreateSecrets') { $gateIndex = $i; break }
    }
    if ($gateIndex -lt 0) {
        $violations.Add('no top-level "if (-not $CreateSecrets)" dry-run gate')
    } else {
        $gateBody = $top[$gateIndex].Clauses[0].Item2
        $gateCommands = @($gateBody.FindAll({ param($n) $n -is [System.Management.Automation.Language.CommandAst] }, $true) | ForEach-Object { $_.GetCommandName() })
        if (@($gateCommands | Where-Object { @('Write-Host', 'Write-Plan') -notcontains $_ }).Count -gt 0) { $violations.Add('the dry-run gate runs more than output commands') }
        $last = @($gateBody.Statements)[-1]
        if ((ConvertTo-Collapsed $last.Extent.Text) -ne 'exit 0') { $violations.Add('the dry-run gate does not end with exit 0') }
        for ($i = 0; $i -lt $gateIndex; $i++) {
            $statement = $top[$i]
            if ($statement -is [System.Management.Automation.Language.FunctionDefinitionAst]) { continue }
            $calls = @($statement.FindAll({ param($n) $n -is [System.Management.Automation.Language.CommandAst] }, $true) | ForEach-Object { $_.GetCommandName() })
            if (@($calls | Where-Object { @('Set-StrictMode', 'Join-Path', 'Resolve-Path') -notcontains $_ }).Count -gt 0) {
                $violations.Add("script line $($statement.Extent.StartLineNumber): runs a command before the dry-run gate")
            }
        }
    }
    $tries = @($top | Where-Object { $_ -is [System.Management.Automation.Language.TryStatementAst] })
    if ($tries.Count -ne 1) {
        $violations.Add('expected exactly one top-level try statement (the main run)')
    } else {
        $try = $tries[0]
        $confirm = $try.Body.Find({ param($n) $n -is [System.Management.Automation.Language.IfStatementAst] -and $n.Clauses.Count -eq 2 -and
            (ConvertTo-Collapsed $n.Clauses[0].Item1.Extent.Text) -eq '-not $ConfirmClusterUid' -and
            (ConvertTo-Collapsed $n.Clauses[1].Item1.Extent.Text) -eq '$ConfirmClusterUid -ne $identity.Uid' -and $null -ne $n.ElseClause }, $true)
        if ($null -eq $confirm) {
            $violations.Add('no "if (-not $ConfirmClusterUid) / elseif (UID mismatch) / else" confirmation branch in the main run')
        } else {
            if ($confirm.Clauses[1].Item2.Extent.Text -notmatch '^\{\s*throw\b') { $violations.Add('a UID mismatch does not stop the run') }
            $identityAssignment = @($try.Body.Statements | Where-Object { (ConvertTo-Collapsed $_.Extent.Text) -eq '$identity = Get-ClusterIdentity' })
            if ($identityAssignment.Count -ne 1 -or $identityAssignment[0].Extent.StartOffset -gt $confirm.Extent.StartOffset) { $violations.Add('the cluster identity is not read before the confirmation branch') }
            foreach ($command in $commands) {
                $name = $command.GetCommandName()
                $isGenerationCall = $name -eq 'Invoke-Docker' -and $command.CommandElements.Count -ge 2 -and $command.CommandElements[1].Extent.Text -match "Get-GeneratorCreateArguments|'start'"
                if (($ScriptMutatingFunctions -contains $name -or $isGenerationCall) -and -not (Test-Inside $command $confirm.ElseClause)) {
                    $violations.Add("script line $($command.Extent.StartLineNumber): $name runs outside the confirmed-cluster branch")
                }
            }
        }
        if ($null -eq $try.Finally -or $try.Finally.Extent.Text -notmatch [regex]::Escape('if (-not $succeeded -and $createdSecrets.Count -gt 0)') -or
                $try.Finally.Extent.Text -notmatch [regex]::Escape('Remove-OwnedSecret $created.Name $created.Uid')) {
            $violations.Add('rollback of this run''s Secrets does not happen in "finally"')
        }
        foreach ($command in @($commands | Where-Object { $_.GetCommandName() -eq 'Remove-OwnedSecret' })) {
            if (-not (Test-Inside $command $try.Finally)) { $violations.Add("script line $($command.Extent.StartLineNumber): Remove-OwnedSecret outside the rollback") }
        }
        $created = $try.Body.Find({ param($n) $n -is [System.Management.Automation.Language.ForEachStatementAst] -and $n.Condition.Extent.Text -eq '$KubernetesConsumers' }, $true)
        if ($null -eq $created) {
            $violations.Add('no Secret creation loop over $KubernetesConsumers')
        } else {
            $order = @($created.Body.Statements | ForEach-Object { ConvertTo-Collapsed $_.Extent.Text })
            $copyAt = [array]::IndexOf($order, '$staged = Copy-ConsumerFiles $containerName $workDirectory $consumer')
            $newAt = [array]::IndexOf($order, '$uid = New-ConsumerSecret $consumer $workDirectory')
            $recordAt = [array]::IndexOf($order, '$createdSecrets.Add([pscustomobject]@{ Name = $secretName; Uid = $uid })')
            $removeAt = [array]::IndexOf($order, 'Remove-StagedFiles $staged $workDirectory')
            if ($newAt -lt 0 -or $recordAt -ne $newAt + 1) { $violations.Add('a created Secret is not recorded for rollback immediately after creation') }
            if ($copyAt -lt 0 -or $copyAt -gt $newAt) { $violations.Add('a consumer''s files are not staged in the same iteration, just before its Secret is created') }
            if ($removeAt -ne $recordAt + 1) { $violations.Add('a consumer''s staged plaintext files are not deleted immediately after its Secret is recorded') }
        }
        if ($null -ne $try.Finally) {
            $finallyText = $try.Finally.Extent.Text
            $plaintextAt = $finallyText.IndexOf('Remove-Item -LiteralPath $workDirectory')
            $containerAt = $finallyText.IndexOf("Invoke-Docker @('rm', '--force', `$containerName)")
            $rollbackAt = $finallyText.IndexOf('Remove-OwnedSecret $created.Name $created.Uid')
            $lockAt = $finallyText.IndexOf('$lock.Dispose()')
            if ($plaintextAt -lt 0 -or $containerAt -lt 0 -or $rollbackAt -lt 0 -or $lockAt -lt 0 -or
                -not ($plaintextAt -lt $containerAt -and $containerAt -lt $rollbackAt -and $rollbackAt -lt $lockAt)) {
                $violations.Add('"finally" must remove plaintext files first, then generator container, then roll back Secrets, then release the lock')
            }
            $innerTries = @($try.Finally.FindAll({ param($n) $n -is [System.Management.Automation.Language.TryStatementAst] }, $true))
            if ($innerTries.Count -lt 4) {
                $violations.Add('"finally" must wrap plaintext cleanup, container removal, Secret rollback, and lock disposal in independent try blocks')
            }

            $tempTry = $try.Finally.Find({ param($n) $n -is [System.Management.Automation.Language.TryStatementAst] -and $n.Body.Extent.Text -match 'Remove-Item -LiteralPath \$workDirectory' }, $true)
            if ($null -eq $tempTry -or $tempTry.CatchClauses.Count -eq 0 -or $tempTry.CatchClauses[0].Extent.Text -notmatch [regex]::Escape('$exitCode = 1')) {
                $violations.Add('temporary directory cleanup catch must set $exitCode = 1')
            }

            $containerTry = $try.Finally.Find({ param($n) $n -is [System.Management.Automation.Language.TryStatementAst] -and $n.Body.Extent.Text -match 'Invoke-Docker' }, $true)
            if ($null -eq $containerTry -or $containerTry.CatchClauses.Count -eq 0 -or $containerTry.CatchClauses[0].Extent.Text -notmatch [regex]::Escape('$exitCode = 1')) {
                $violations.Add('container removal cleanup catch must set $exitCode = 1')
            }

            $rollbackCall = $try.Finally.Find({ param($n) $n -is [System.Management.Automation.Language.CommandAst] -and $n.GetCommandName() -eq 'Remove-OwnedSecret' }, $true)
            if ($null -ne $rollbackCall) {
                $innerTry = $rollbackCall.Parent
                while ($null -ne $innerTry -and $innerTry -isnot [System.Management.Automation.Language.TryStatementAst]) { $innerTry = $innerTry.Parent }
                if ($null -eq $innerTry -or $innerTry.CatchClauses.Count -eq 0) {
                    $violations.Add('the inner catch for Remove-OwnedSecret must record the failed Secret name and set $exitCode = 1')
                } else {
                    $catchText = ($innerTry.CatchClauses | ForEach-Object { $_.Extent.Text }) -join "`n"
                    if ($catchText -notmatch [regex]::Escape('$rollbackFailures.Add($created.Name)') -or
                        $catchText -notmatch [regex]::Escape('$exitCode = 1')) {
                        $violations.Add('the inner catch for Remove-OwnedSecret must record the failed Secret name and set $exitCode = 1')
                    }
                }
            }

            $lockTry = $try.Finally.Find({ param($n) $n -is [System.Management.Automation.Language.TryStatementAst] -and $n.Body.Extent.Text -match '\$lock\.Dispose\(\)' }, $true)
            if ($null -eq $lockTry -or $lockTry.CatchClauses.Count -eq 0 -or $lockTry.CatchClauses[0].Extent.Text -notmatch [regex]::Escape('$exitCode = 1')) {
                $violations.Add('lock cleanup catch must set $exitCode = 1')
            }
            if ($null -eq $lockTry -or $lockTry.Body.Extent.Text -notmatch [regex]::Escape('$lockPath = Get-LockPath') -or
                $lockTry.Body.Extent.Text -notmatch [regex]::Escape('Test-Path -LiteralPath $lockPath') -or
                $lockTry.Body.Extent.Text -notmatch [regex]::Escape('$exitCode = 1')) {
                $violations.Add('lock cleanup must use Get-LockPath, verify lock file absence and set $exitCode = 1 on failure')
            }
        }

        # --- reviewed code, pinned
        if (-not $SkipPins) {
            foreach ($function in $ScriptFunctionHashes.Keys) {
                $definition = $ast.Find({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -eq $function }, $true)
                if ($null -eq $definition) { $violations.Add("function $function is missing"); continue }
                $hash = Get-Sha256 (Get-AstTokenText $tokens $definition.Extent)
                if ($hash -ne $ScriptFunctionHashes[$function]) { $violations.Add("function $function differs from the reviewed version (sha256 $hash); review it, then update the pin") }
            }
            if ($gateIndex -ge 0) {
                $mainExtent = [pscustomobject]@{ StartOffset = $top[$gateIndex].Extent.StartOffset; EndOffset = $ast.Extent.EndOffset }
                $hash = Get-Sha256 (Get-AstTokenText $tokens $mainExtent)
                if ($hash -ne $ScriptMainHash) { $violations.Add("the main block differs from the reviewed version (sha256 $hash); review it, then update the pin") }
            }
        }
    }
    return , $violations
}

# ================================================================ runner

$script:Failed = 0
$script:Passed = 0

function Write-Result([string] $Name, $Violations) {
    $list = @(Get-Messages $Violations)
    if ($list.Count -eq 0) {
        $script:Passed++
        Write-Host "PASS  $Name"
    } else {
        $script:Failed++
        Write-Host "FAIL  $Name"
        foreach ($violation in $list) { Write-Host "        - $violation" }
    }
}

function Invoke-Check([string] $Name, [scriptblock] $Check) {
    try {
        Write-Result $Name (& $Check)
    } catch {
        Write-Result $Name @("could not be evaluated: $($_.Exception.Message) (line $($_.InvocationInfo.ScriptLineNumber))")
    }
}

function Read-Required([string] $RelativePath) {
    $path = Join-Path $RepositoryRoot $RelativePath
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "required file not found: $RelativePath" }
    return [System.IO.File]::ReadAllText($path)
}

# Self-test: a case passes when the check reports violations exactly when
# expected. An exception is never counted as a detection, so a broken check
# cannot pass by throwing.
function Invoke-SelfTestCase([string] $Name, [bool] $ExpectViolation, [scriptblock] $Check) {
    $detected = $false
    $threw = $false
    try {
        $detected = @(Get-Messages (& $Check)).Count -gt 0
    } catch {
        $threw = $true
        Write-Host "        (check threw: $($_.Exception.Message), line $($_.InvocationInfo.ScriptLineNumber))"
    }
    if (-not $threw -and $detected -eq $ExpectViolation) {
        $script:Passed++
        Write-Host "PASS  self-test: $Name"
    } else {
        $script:Failed++
        $expectation = 'no violation'
        if ($ExpectViolation) { $expectation = 'a violation' }
        Write-Host "FAIL  self-test: $Name (expected $expectation)"
    }
}

Write-Host "Secret-matrix policy test (offline) - repository: $RepositoryRoot"
Write-Host ''

$generateText = $null
$composeText = $null
$scriptText = $null
$distribution = $null
$slices = $null
try {
    $generateText = Read-Required 'local-dev/docker/dev-secrets/generate.sh'
    $composeText = Read-Required 'compose.yaml'
    $scriptText = Read-Required 'k8s/scripts/New-LocalSecrets.ps1'
    $distribution = Read-Generator $generateText
    $slices = Get-CommittedKeySlices $RepositoryRoot
} catch {
    Write-Host "FAIL  inputs: $($_.Exception.Message)"
    Write-Host ''
    Write-Host 'Result: FAILED (required configuration missing or unreadable)'
    exit 1
}

if (-not $SkipSelfTest) {
    $withLine = { param([string] $Line) Read-Generator ($generateText + "`n" + $Line + "`n") }
    # --- generate.sh (review findings H1, M2)
    Invoke-SelfTestCase 'P1 unpoliced secret (application public-token secret) to job-service' $true {
        Test-Distribution (& $withLine 'place application_public_token_secret job-service config/application.public-token.secret') }
    Invoke-SelfTestCase 'P2 plain cp of the R1 private key into job-service' $true {
        Test-Distribution (& $withLine 'cp "$MASTER/application_service_token.key.pem" "$OUT/job-service/x.pem"') }
    Invoke-SelfTestCase 'P3 one-line conditional place (&&) to job-service' $true {
        Test-Distribution (& $withLine '[ -d "$OUT" ] && place application_service_token.key.pem job-service application_service_token_private_key.pem') }
    Invoke-SelfTestCase 'P4 place() body also copies every file into job-service' $true {
        $mutated = $generateText.Replace('    cp "$MASTER/$1" "$OUT/$2/$3"', '    cp "$MASTER/$1" "$OUT/$2/$3"; cp "$MASTER/$1" "$OUT/job-service/$3"')
        if ($mutated -eq $generateText) { throw 'probe setup: place() body not found' }
        Test-Distribution (Read-Generator $mutated) }
    Invoke-SelfTestCase 'P5 "command place" prefix' $true {
        Test-Distribution (& $withLine 'command place application_service_token.key.pem job-service application_service_token_private_key.pem') }
    Invoke-SelfTestCase 'R1 private key placed for job-service' $true {
        Test-Distribution (& $withLine 'place application_service_token.key.pem job-service application_service_token_private_key.pem') }
    Invoke-SelfTestCase 'R1 public key placed for offer-service' $true {
        Test-Distribution (& $withLine 'place application_service_token.pub.pem offer-service application_service_token_public_key.pem') }
    Invoke-SelfTestCase 'auth JWT private key placed for application-service' $true {
        Test-Distribution (& $withLine 'place auth_jwt.key.pem application-service auth_jwt_private_key.pem') }
    Invoke-SelfTestCase 'R1 private key removed from application-service' $true {
        Test-Distribution (Read-Generator ($generateText -replace '(?m)^place application_service_token\.key\.pem.*$', '')) }
    Invoke-SelfTestCase 'output directory redirected (OUT reassigned)' $true {
        Test-Distribution (& $withLine 'OUT=/scripts') }
    Invoke-SelfTestCase 'unreviewed helper function' $true {
        Test-Distribution (& $withLine "give() {`ncp `"`$1`" `"`$2`"`n}") }
    Invoke-SelfTestCase 'place destination escaping the consumer directory (..)' $true {
        Test-Distribution (& $withLine 'place auth_jwt.pub.pem job-service ../application-service/x.pem') }
    Invoke-SelfTestCase 'unexpanded variable in a place argument' $true {
        Test-Distribution (& $withLine 'place "$UNKNOWN" auth-service x.pem') }
    Invoke-SelfTestCase 'no place commands at all' $true { Test-Distribution (Read-Generator '#!/bin/sh') }
    # ai-service. Each probe counts only the violation it is about, so it cannot pass on some other rule.
    $reporting = { param($Violations, [string] $Text) @(Get-Messages $Violations | Where-Object { $_.Contains($Text) }) }
    $onlyPublicKey = 'ai-service may receive only [auth_jwt_public_key.pem, gemini_api_key]'
    Invoke-SelfTestCase 'allowed: ai-service receives its one public key' $false {
        & $reporting (Test-Distribution (Read-Generator $generateText)) 'ai-service' }
    Invoke-SelfTestCase 'ai-service given the auth JWT private key' $true {
        & $reporting (Test-Distribution (& $withLine 'place auth_jwt.key.pem ai-service auth_jwt_private_key.pem')) "$onlyPublicKey, not auth_jwt_private_key.pem" }
    Invoke-SelfTestCase 'ai-service given a private key of its own' $true {
        & $reporting (Test-Distribution (& $withLine "rsa_pair ai_service_token`nplace ai_service_token.key.pem ai-service ai_service_private_key.pem")) "$onlyPublicKey, not ai_service_private_key.pem" }
    Invoke-SelfTestCase 'ai-service given another public key' $true {
        & $reporting (Test-Distribution (& $withLine 'place offer_service_token.pub.pem ai-service offer_service_public_key.pem')) "$onlyPublicKey, not offer_service_public_key.pem" }
    Invoke-SelfTestCase 'ai-service given a secret' $true {
        & $reporting (Test-Distribution (& $withLine 'place legacy_secret_key ai-service config/secret_key')) "$onlyPublicKey, not config/secret_key" }
    Invoke-SelfTestCase 'ai-service losing its public key' $true {
        & $reporting (Test-Distribution (Read-Generator ($generateText -replace '(?m)^place auth_jwt\.pub\.pem\s+ai-service.*$', ''))) 'auth_jwt.pub.pem goes to' }
    Invoke-SelfTestCase 'P13 extra file in the generator directory' $true { Test-GeneratorDirectory @('generate.sh', 'private_key.pem') }
    Invoke-SelfTestCase 'allowed: the generator directory as it is' $false { Test-GeneratorDirectory @('generate.sh') }

    # --- compose.yaml (M3)
    $nl = "`n"; if ($composeText.Contains("`r`n")) { $nl = "`r`n" }
    $anchor = "$nl  # SMTP catcher"
    Invoke-SelfTestCase 'P6 new service mounting the whole volume, quoted short syntax' $true {
        if (-not $composeText.Contains($anchor)) { throw 'probe setup: anchor not found' }
        Test-Compose ($composeText.Replace($anchor, "$nl  debug:$nl    image: x$nl    volumes:$nl      - `"dev-secrets:/s`"$anchor")) $distribution }
    Invoke-SelfTestCase 'P7 new service, long syntax, quoted source, no subpath' $true {
        Test-Compose ($composeText.Replace($anchor, "$nl  debug:$nl    volumes:$nl      - type: volume$nl        source: `"dev-secrets`"$nl        target: /s$anchor")) $distribution }
    Invoke-SelfTestCase 'compose job-service mounts application-service secrets' $true {
        Test-Compose ($composeText -replace 'subpath: job-service', 'subpath: application-service') $distribution }
    Invoke-SelfTestCase 'compose job-service references the R1 private key' $true {
        Test-Compose ($composeText -replace '(?m)^(\s+)JOB_DB_URL:', ('$1X_KEY: ' + $SecretsMountPath + '/application_service_token_private_key.pem' + "`n" + '$1JOB_DB_URL:')) $distribution }

    # --- rendered manifests (M1)
    $deployment = {
        param([string] $Name, [string] $Secret, [string] $Key)
        "apiVersion: apps/v1`nkind: Deployment`nmetadata:`n  labels:`n    app: $Name`n  name: $Name`nspec:`n  template:`n    spec:`n      containers:`n      - image: x`n        name: app`n      volumes:`n      - name: secrets`n        secret:`n          items:`n          - key: $Key`n            path: $Key`n          secretName: $Secret`n"
    }
    $manifest = { param([string] $Yaml) Test-ManifestDocuments $Yaml 'mock' $distribution $slices }
    Invoke-SelfTestCase 'allowed: application-service mounts its own R1 private key' $false { & $manifest (& $deployment 'application-service' 'application-service-secrets' 'application_service_token_private_key.pem') }
    Invoke-SelfTestCase 'allowed: candidate-service mounts the R1 public key' $false { & $manifest (& $deployment 'candidate-service' 'candidate-service-secrets' 'application_service_token_public_key.pem') }
    Invoke-SelfTestCase 'job-service mounts application-service-secrets' $true { & $manifest (& $deployment 'job-service' 'application-service-secrets' 'application_service_token_public_key.pem') }
    Invoke-SelfTestCase 'job-service names the R1 private key' $true { & $manifest (& $deployment 'job-service' 'job-service-secrets' 'application_service_token_private_key.pem') }
    Invoke-SelfTestCase 'offer-service names the R1 public key' $true { & $manifest (& $deployment 'offer-service' 'offer-service-secrets' 'application_service_token_public_key.pem') }
    Invoke-SelfTestCase 'P8 projected secret source with items before name' $true {
        & $manifest "apiVersion: apps/v1`nkind: Deployment`nmetadata:`n  name: job-service`nspec:`n  template:`n    spec:`n      containers:`n      - name: app`n      volumes:`n      - name: x`n        projected:`n          sources:`n          - secret:`n              items:`n              - key: a`n                path: a`n              - key: b`n                path: b`n              - key: c`n                path: c`n              name: application-service-secrets`n" }
    Invoke-SelfTestCase 'P9 workload kind outside the list (Rollout) mounts application-service-secrets' $true {
        & $manifest "apiVersion: argoproj.io/v1alpha1`nkind: Rollout`nmetadata:`n  name: job-service`nspec:`n  template:`n    spec:`n      containers:`n      - name: app`n      volumes:`n      - name: x`n        secret:`n          secretName: application-service-secrets`n" }
    Invoke-SelfTestCase 'envFrom secretRef to another Secret' $true {
        & $manifest "apiVersion: apps/v1`nkind: Deployment`nmetadata:`n  name: job-service`nspec:`n  template:`n    spec:`n      containers:`n      - envFrom:`n        - secretRef:`n            name: application-service-secrets`n        name: app`n" }
    Invoke-SelfTestCase 'secretKeyRef to another Secret' $true {
        & $manifest "apiVersion: apps/v1`nkind: Deployment`nmetadata:`n  name: job-service`nspec:`n  template:`n    spec:`n      containers:`n      - env:`n        - name: K`n          valueFrom:`n            secretKeyRef:`n              key: k`n              name: application-service-secrets`n        name: app`n" }
    $fakePem = $PemMarker + 'PRIVATE KEY-----' + "`nFAKEFAKEFAKE`n" + '-----' + 'END PRIVATE KEY-----'
    $b64 = [Convert]::ToBase64String([System.Text.Encoding]::ASCII.GetBytes($fakePem))
    Invoke-SelfTestCase 'P10 ConfigMap carrying a base64-encoded PEM key (data)' $true {
        & $manifest "apiVersion: v1`nkind: ConfigMap`nmetadata:`n  name: disguise`ndata:`n  k: $b64`n" }
    Invoke-SelfTestCase 'P10b ConfigMap binaryData' $true {
        & $manifest "apiVersion: v1`nkind: ConfigMap`nmetadata:`n  name: disguise`nbinaryData:`n  k: AAAA`n" }
    Invoke-SelfTestCase 'P10c base64 of base64 of a PEM key' $true {
        & $manifest "apiVersion: v1`nkind: ConfigMap`nmetadata:`n  name: disguise`ndata:`n  k: $([Convert]::ToBase64String([System.Text.Encoding]::ASCII.GetBytes($b64)))`n" }
    $committed = @($slices | ForEach-Object { $_ })
    Invoke-SelfTestCase 'committed key material without PEM headers' $true {
        if ($committed.Count -eq 0) { throw 'probe setup: no committed keys' }
        & $manifest "apiVersion: v1`nkind: ConfigMap`nmetadata:`n  name: disguise`ndata:`n  k: x$($committed[0].Slice)x`n" }
    Invoke-SelfTestCase 'P11 Role granting get/list on Secrets (flow sequences)' $true {
        & $manifest "apiVersion: rbac.authorization.k8s.io/v1`nkind: Role`nmetadata:`n  name: read-all`nrules:`n- apiGroups: [`"`"]`n  resources: [`"secrets`"]`n  verbs: [`"get`", `"list`"]`n" }
    Invoke-SelfTestCase 'ClusterRole with wildcard resources' $true {
        & $manifest "apiVersion: rbac.authorization.k8s.io/v1`nkind: ClusterRole`nmetadata:`n  name: all`nrules:`n- apiGroups:`n  - '*'`n  resources:`n  - '*'`n  verbs:`n  - '*'`n" }
    Invoke-SelfTestCase 'RoleBinding to edit' $true {
        & $manifest "apiVersion: rbac.authorization.k8s.io/v1`nkind: RoleBinding`nmetadata:`n  name: b`nroleRef:`n  apiGroup: rbac.authorization.k8s.io`n  kind: ClusterRole`n  name: edit`nsubjects:`n- kind: ServiceAccount`n  name: default`n" }
    Invoke-SelfTestCase 'allowed: Role reading ConfigMaps only' $false {
        & $manifest "apiVersion: rbac.authorization.k8s.io/v1`nkind: Role`nmetadata:`n  name: cm`nrules:`n- apiGroups: [`"`"]`n  resources: [`"configmaps`"]`n  verbs: [`"get`"]`n" }
    Invoke-SelfTestCase 'P12 local PersistentVolume into Docker volume storage' $true {
        & $manifest "apiVersion: v1`nkind: PersistentVolume`nmetadata:`n  name: pg`nspec:`n  local:`n    path: /var/lib/docker/volumes/postgres-data/_data`n" }
    Invoke-SelfTestCase 'Docker socket path in a workload' $true {
        & $manifest "apiVersion: apps/v1`nkind: Deployment`nmetadata:`n  name: x`nspec:`n  template:`n    spec:`n      containers:`n      - name: app`n        volumeMounts:`n        - mountPath: /var/run/docker.sock`n          name: s`n" }
    Invoke-SelfTestCase 'a committed Secret object' $true { & $manifest "apiVersion: v1`nkind: Secret`nmetadata:`n  name: x`n" }
    Invoke-SelfTestCase 'a List wrapper' $true { & $manifest "apiVersion: v1`nkind: List`nitems: []`nmetadata:`n  name: x`n" }
    Invoke-SelfTestCase 'a hostPath volume' $true {
        & $manifest "apiVersion: v1`nkind: Pod`nmetadata:`n  name: x`nspec:`n  containers:`n  - name: app`n  volumes:`n  - hostPath:`n      path: /var/lib/docker`n    name: h`n" }
    Invoke-SelfTestCase 'YAML anchors and aliases are refused' $true {
        & $manifest "apiVersion: v1`nkind: ConfigMap`nmetadata:`n  name: &n x`ndata:`n  a: *n`n" }
    Invoke-SelfTestCase 'YAML flow mapping is refused' $true {
        & $manifest "apiVersion: v1`nkind: ConfigMap`nmetadata: {name: x}`n" }
    Invoke-SelfTestCase 'multi-line plain scalar is refused' $true {
        & $manifest "apiVersion: v1`nkind: ConfigMap`nmetadata:`n  name: x`ndata:`n  a: one`n    two`n" }
    Invoke-SelfTestCase 'allowed: block scalar holding a comment-like line' $false {
        & $manifest "apiVersion: v1`nkind: ConfigMap`nmetadata:`n  name: x`ndata:`n  a: |`n    # not a comment`n    plain text`n" }
    Invoke-SelfTestCase 'namespace without restricted Pod Security' $true {
        Test-ManifestDocuments "apiVersion: v1`nkind: Namespace`nmetadata:`n  name: talent-hiring`n" 'mock' $distribution $slices -RequireNamespace }
    # --- PostgreSQL init-script copy and overlay-only sizing
    $initBytes = [System.Text.Encoding]::ASCII.GetBytes("#!/bin/bash`nset -euo pipefail`necho ok`n")
    Invoke-SelfTestCase 'allowed: init-script copy identical to its source' $false { Test-InitScriptCopy $initBytes ([byte[]] $initBytes.Clone()) }
    Invoke-SelfTestCase 'init-script copy with one byte changed' $true {
        $changed = [byte[]] $initBytes.Clone(); $changed[20] = [byte][char]'X'; Test-InitScriptCopy $initBytes $changed }
    Invoke-SelfTestCase 'init-script copy with CRLF line endings' $true {
        Test-InitScriptCopy $initBytes ([System.Text.Encoding]::ASCII.GetBytes("#!/bin/bash`r`nset -euo pipefail`r`necho ok`r`n")) }
    Invoke-SelfTestCase 'init-script copy missing' $true { Test-InitScriptCopy $initBytes $null }
    $claim = { param([string] $Spec) "apiVersion: v1`nkind: PersistentVolumeClaim`nmetadata:`n  name: data`nspec:`n  accessModes:`n  - ReadWriteOnce`n$Spec" }
    $sized = "  resources:`n    requests:`n      storage: 5Gi`n"
    $workload = { param([string] $Resources) "apiVersion: apps/v1`nkind: StatefulSet`nmetadata:`n  name: db`nspec:`n  template:`n    spec:`n      containers:`n      - image: x`n        name: db`n$Resources" }
    $fullResources = "        resources:`n          limits:`n            memory: 1Gi`n          requests:`n            cpu: 250m`n            memory: 256Mi`n"
    Invoke-SelfTestCase 'allowed: base claim and container without sizes' $false { Test-Sizing ((& $claim '') + "---`n" + (& $workload '')) 'mock' }
    Invoke-SelfTestCase 'base claim with a size' $true { Test-Sizing (& $claim $sized) 'mock' }
    Invoke-SelfTestCase 'base claim with a storage class' $true { Test-Sizing (& $claim "  storageClassName: standard`n") 'mock' }
    Invoke-SelfTestCase 'base container with resources' $true { Test-Sizing (& $workload $fullResources) 'mock' }
    Invoke-SelfTestCase 'allowed: overlay sizes claim and container' $false { Test-Sizing ((& $claim $sized) + "---`n" + (& $workload $fullResources)) 'mock' -Overlay }
    Invoke-SelfTestCase 'overlay claim without a storage request' $true { Test-Sizing (& $claim '') 'mock' -Overlay }
    Invoke-SelfTestCase 'overlay claim with an invalid storage request' $true { Test-Sizing (& $claim "  resources:`n    requests:`n      storage: lots`n") 'mock' -Overlay }
    Invoke-SelfTestCase 'overlay container without a memory limit' $true {
        Test-Sizing (& $workload "        resources:`n          requests:`n            cpu: 250m`n            memory: 256Mi`n") 'mock' -Overlay }
    Invoke-SelfTestCase 'remote kustomize resource' $true {
        Test-Kustomization (ConvertFrom-SimpleYaml "resources:`n- https://example.com/x.yaml`n")[0] 'mock' (Join-Path $RepositoryRoot 'k8s\base') (Join-Path $RepositoryRoot 'k8s') }
    Invoke-SelfTestCase 'kustomize resource outside k8s/' $true {
        Test-Kustomization (ConvertFrom-SimpleYaml "resources:`n- ../../services/auth-service/x.yaml`n")[0] 'mock' (Join-Path $RepositoryRoot 'k8s\base') (Join-Path $RepositoryRoot 'k8s') }
    # Containment. Plain string logic, so each style of path is tested on every platform.
    $outsideRoot = { param([string] $Path, [string] $Root) if (-not (Test-PathInsideRoot $Path $Root)) { 'outside' } }
    foreach ($inside in @(
            @('C:\repo\k8s\base\x.yaml', 'C:\repo\k8s', 'Windows-style file inside'),
            @('C:\repo\k8s', 'C:\repo\k8s', 'Windows-style root itself'),
            @('C:\repo\k8s\base', 'C:\repo\k8s\', 'Windows-style root with a trailing separator'),
            @('c:\REPO\K8S\base\x.yaml', 'C:\repo\k8s', 'Windows-style path in another case'),
            @('/repo/k8s/base/x.yaml', '/repo/k8s', 'Linux-style file inside'),
            @('/repo/k8s', '/repo/k8s', 'Linux-style root itself'),
            @('/repo/k8s/base', '/repo/k8s/', 'Linux-style root with a trailing separator'))) {
        Invoke-SelfTestCase "allowed: path containment, $($inside[2])" $false { & $outsideRoot $inside[0] $inside[1] }
    }
    foreach ($escape in @(
            @('C:\repo\services\x.yaml', 'C:\repo\k8s', 'Windows-style path outside'),
            @('D:\repo\k8s\x.yaml', 'C:\repo\k8s', 'Windows-style path on another drive'),
            @('/repo/services/x.yaml', '/repo/k8s', 'Linux-style path outside'),
            @('/etc/passwd', '/repo/k8s', 'Linux-style absolute path outside'),
            @('C:\repo\k8s-extra\x.yaml', 'C:\repo\k8s', 'Windows-style sibling k8s-extra'),
            @('C:\repo\k8sbackup\x.yaml', 'C:\repo\k8s', 'Windows-style sibling k8sbackup'),
            @('/repo/k8s-extra/x.yaml', '/repo/k8s', 'Linux-style sibling k8s-extra'),
            @('/repo/k8sbackup/x.yaml', '/repo/k8s', 'Linux-style sibling k8sbackup'),
            @('/repo/K8S/x.yaml', '/repo/k8s', 'Linux-style path in another case'),
            @('C:\repo\k8s\..\secrets\x.yaml', 'C:\repo\k8s', 'Windows-style unresolved ..'),
            @('/repo/k8s/../secrets/x.yaml', '/repo/k8s', 'Linux-style unresolved ..'),
            @('', '/repo/k8s', 'an empty path'),
            @('/repo/k8s/x.yaml', '', 'an empty root'))) {
        Invoke-SelfTestCase "path containment refuses $($escape[2])" $true { & $outsideRoot $escape[0] $escape[1] }
    }
    # The same, through the real check with this platform's paths.
    $kustomizing = { param([string] $Entry) Test-Kustomization (ConvertFrom-SimpleYaml "resources:`n- $Entry`n")[0] 'mock' (Join-Path $RepositoryRoot 'k8s\base') (Join-Path $RepositoryRoot 'k8s') }
    Invoke-SelfTestCase 'allowed: kustomize resource in the same directory' $false { & $kustomizing 'auth-service' }
    Invoke-SelfTestCase 'allowed: kustomize resource elsewhere under k8s/' $false { & $kustomizing '../overlays/local' }
    Invoke-SelfTestCase 'kustomize resource in a sibling directory starting with k8s' $true { & $kustomizing '../../k8s-extra/x.yaml' }
    Invoke-SelfTestCase 'kustomize resource leaving and re-entering through a sibling' $true { & $kustomizing '../../k8sbackup/base/x.yaml' }
    Invoke-SelfTestCase 'kustomize plugin (generators)' $true {
        Test-Kustomization (ConvertFrom-SimpleYaml "generators:`n- gen.yaml`n")[0] 'mock' (Join-Path $RepositoryRoot 'k8s\base') (Join-Path $RepositoryRoot 'k8s') }

    # --- New-LocalSecrets.ps1 (H2, M5-M7); semantic checks without pins, then the pins
    $semantic = { param([string] $Text) Test-SecretScriptText $Text $distribution -SkipPins }
    $mutate = {
        param([string] $From, [string] $To)
        if (-not $scriptText.Contains($From)) { throw "probe setup: '$From' not found" }
        return $scriptText.Replace($From, $To)
    }
    $snl = "`n"; if ($scriptText.Contains("`r`n")) { $snl = "`r`n" }
    Invoke-SelfTestCase 'allowed: the script as it is (semantic checks)' $false { & $semantic $scriptText }
    Invoke-SelfTestCase 'S1 docker cp copies application-service files into every Secret' $true { & $semantic (& $mutate '/secrets/$Consumer"' '/secrets/application-service"') }
    Invoke-SelfTestCase 'S2 docker cp copies the master directory' $true { & $semantic (& $mutate '/secrets/$Consumer"' '/secrets/.master"') }
    # F1: reading, writing, copying or printing secret material in the main block
    $loopAnchor = '            Set-SecretLabels $secretName $runId'
    Invoke-SelfTestCase 'F1 L1 print generated files (Get-Content | Write-Host)' $true { & $semantic (& $mutate $loopAnchor ($loopAnchor + "`n            Get-Content -LiteralPath `$staged -Recurse | Write-Host")) }
    Invoke-SelfTestCase 'F1 L2 copy the plaintext folder elsewhere (Copy-Item)' $true { & $semantic (& $mutate $loopAnchor ($loopAnchor + "`n            Copy-Item -LiteralPath `$workDirectory -Destination 'C:\Users\Public\x' -Recurse")) }
    Invoke-SelfTestCase 'F1 L3 write to a file outside the temp folder (Set-Content)' $true { & $semantic (& $mutate $loopAnchor ($loopAnchor + "`n            Set-Content -LiteralPath 'C:\Users\Public\uid.txt' -Value `$uid")) }
    Invoke-SelfTestCase 'F1 read a secret file with [System.IO.File]::ReadAllText in the main block' $true { & $semantic (& $mutate $loopAnchor ($loopAnchor + "`n            `$secret = [System.IO.File]::ReadAllText(`$staged)")) }
    Invoke-SelfTestCase 'F1 copy with [System.IO.File]::Copy' $true { & $semantic (& $mutate $loopAnchor ($loopAnchor + "`n            [System.IO.File]::Copy(`$staged, 'C:\Users\Public\x')")) }
    Invoke-SelfTestCase 'F1 FileInfo.CopyTo' $true { & $semantic (& $mutate $loopAnchor ($loopAnchor + "`n            (Get-Item -LiteralPath `$staged).CopyTo('C:\Users\Public\x')")) }
    Invoke-SelfTestCase 'F1 Write-Host of a variable that could hold a value' $true { & $semantic (& $mutate $loopAnchor ($loopAnchor + "`n            Write-Host `"files: `$(`$fileArguments)`"")) }
    Invoke-SelfTestCase 'F1 Write-Host calling a method' $true { & $semantic (& $mutate 'Write-Host "Created $secretName."' 'Write-Host "Created $($secretName.ToString())."') }
    Invoke-SelfTestCase 'F1 a bare expression written to the output stream' $true { & $semantic (& $mutate $loopAnchor ($loopAnchor + "`n            `$uid")) }
    Invoke-SelfTestCase 'F1 Write-Output' $true { & $semantic (& $mutate $loopAnchor ($loopAnchor + "`n            Write-Output `$secretName")) }
    Invoke-SelfTestCase 'F1 Start-Transcript' $true { & $semantic (& $mutate '    Write-Plan' "    Start-Transcript -Path 'C:\Users\Public\t.txt'`n    Write-Plan") }
    Invoke-SelfTestCase 'F1 unreviewed helper function' $true { & $semantic (& $mutate 'function Get-SecretName' "function Show-Secret([string] `$Path) { Write-Host `$Path }`nfunction Get-SecretName") }
    Invoke-SelfTestCase 'F1 New-Object StreamReader' $true { & $semantic (& $mutate $loopAnchor ($loopAnchor + "`n            `$reader = New-Object System.IO.StreamReader(`$staged)")) }
    # F3: one consumer at a time; plaintext first in "finally"
    Invoke-SelfTestCase 'F3 staged-file deletion deferred until after labeling is rejected' $true {
        & $semantic (& $mutate "            Remove-StagedFiles `$staged `$workDirectory$snl            Set-SecretLabels `$secretName `$runId" "            Set-SecretLabels `$secretName `$runId$snl            Remove-StagedFiles `$staged `$workDirectory") }
    Invoke-SelfTestCase 'F3 staged files deleted before Secret is recorded is rejected' $true {
        & $semantic (& $mutate "            `$uid = New-ConsumerSecret `$consumer `$workDirectory$snl            `$createdSecrets.Add([pscustomobject]@{ Name = `$secretName; Uid = `$uid })$snl            Remove-StagedFiles `$staged `$workDirectory" "            Remove-StagedFiles `$staged `$workDirectory$snl            `$uid = New-ConsumerSecret `$consumer `$workDirectory$snl            `$createdSecrets.Add([pscustomobject]@{ Name = `$secretName; Uid = `$uid })") }
    Invoke-SelfTestCase 'F3 staged files never deleted in the loop' $true { & $semantic (& $mutate "            Remove-StagedFiles `$staged `$workDirectory$snl" '') }
    Invoke-SelfTestCase 'F3 all consumers copied before the loop' $true {
        & $semantic (& $mutate "            `$staged = Copy-ConsumerFiles `$containerName `$workDirectory `$consumer$snl" '').Replace("        foreach (`$consumer in `$KubernetesConsumers) {$snl            `$secretName", "        foreach (`$c in `$KubernetesConsumers) { `$staged = Copy-ConsumerFiles `$containerName `$workDirectory `$c }$snl        foreach (`$consumer in `$KubernetesConsumers) {$snl            `$secretName") }
    Invoke-SelfTestCase 'F3 copy without the consumer check' $true { & $semantic (& $mutate '    if ($KubernetesConsumers -notcontains $Consumer) { throw "Unknown consumer ''$Consumer''." }' '') }
    Invoke-SelfTestCase 'F3 rollback before the plaintext cleanup in finally' $true {
        $text = $scriptText
        $start = $text.IndexOf('        if (-not $succeeded -and $createdSecrets.Count -gt 0) {')
        $end = $text.IndexOf('        if ($null -ne $lock) {')
        $plain = $text.IndexOf('        if ($null -ne $workDirectory -and (Test-Path -LiteralPath $workDirectory)) {')
        if ($start -lt 0 -or $end -lt 0 -or $plain -lt 0 -or $plain -gt $start) { throw 'probe setup: finally blocks not found' }
        $rollback = $text.Substring($start, $end - $start)
        & $semantic ($text.Remove($start, $end - $start).Insert($plain, $rollback)) }
    Invoke-SelfTestCase 'F3 cleanup steps are not independently protected by try-catch' $true {
        & $semantic (& $mutate "    try {$snl        if (`$generationStarted) {" "        if (`$generationStarted) {") }
    Invoke-SelfTestCase 'F3 lock cleanup missing from finally' $true {
        & $semantic (& $mutate '            $lock.Dispose()' '') }
    Invoke-SelfTestCase 'image inspect lacks digest or repo digest fields' $true {
        & $semantic (& $mutate "'{{.ID}}|{{json .RepoDigests}}|{{json .Config.Volumes}}|{{.Os}}'" "'{{json .Config.Volumes}}|{{.Os}}'") }
    Invoke-SelfTestCase 'image digest mismatch check removed from Assert-GeneratorImage' $true {
        & $semantic (& $mutate 'if ($repoDigests -eq ''null'' -or $repoDigests -eq ''[]'' -or $repoDigests -notmatch [regex]::Escape("@$expectedDigest")) {' 'if ($false) {') }
    Invoke-SelfTestCase 'generator image inspect: valid manifest digest in RepoDigests with Config.Volumes absent (null)' $false {
        Test-GeneratorImageInspect 'sha256:1111111111111111111111111111111111111111111111111111111111111111|["talent-hiring/dev-secrets@sha256:2222222222222222222222222222222222222222222222222222222222222222"]|null|linux' 'talent-hiring/dev-secrets@sha256:2222222222222222222222222222222222222222222222222222222222222222' }
    Invoke-SelfTestCase 'generator image inspect: valid manifest digest in RepoDigests with Config.Volumes absent (empty string)' $false {
        Test-GeneratorImageInspect 'sha256:1111111111111111111111111111111111111111111111111111111111111111|["talent-hiring/dev-secrets@sha256:2222222222222222222222222222222222222222222222222222222222222222"]||linux' 'talent-hiring/dev-secrets@sha256:2222222222222222222222222222222222222222222222222222222222222222' }
    Invoke-SelfTestCase 'generator image inspect: config ID in .Id without manifest digest in RepoDigests is rejected' $true {
        Test-GeneratorImageInspect 'sha256:3333333333333333333333333333333333333333333333333333333333333333|[]|{}|linux' 'talent-hiring/dev-secrets@sha256:3333333333333333333333333333333333333333333333333333333333333333' }
    Invoke-SelfTestCase 'generator image inspect: digest mismatch in RepoDigests even if .Id matches' $true {
        Test-GeneratorImageInspect 'sha256:3333333333333333333333333333333333333333333333333333333333333333|["talent-hiring/dev-secrets@sha256:4444444444444444444444444444444444444444444444444444444444444444"]|null|linux' 'talent-hiring/dev-secrets@sha256:3333333333333333333333333333333333333333333333333333333333333333' }
    Invoke-SelfTestCase 'generator image inspect: non-Linux OS' $true {
        Test-GeneratorImageInspect 'sha256:3333333333333333333333333333333333333333333333333333333333333333|[]|null|windows' 'talent-hiring/dev-secrets@sha256:3333333333333333333333333333333333333333333333333333333333333333' }
    Invoke-SelfTestCase 'generator image inspect: declares volumes is rejected even if manifest digest matches' $true {
        Test-GeneratorImageInspect 'sha256:3333333333333333333333333333333333333333333333333333333333333333|["talent-hiring/dev-secrets@sha256:3333333333333333333333333333333333333333333333333333333333333333"]|{"/secrets":{}}|linux' 'talent-hiring/dev-secrets@sha256:3333333333333333333333333333333333333333333333333333333333333333' }
    Invoke-SelfTestCase 'F3 temporary directory cleanup failure does not set exitCode 1' $true {
        & $semantic (& $mutate "Write-Host `"WARNING: could not delete temporary directory `$workDirectory; `$(`$_.Exception.Message)`"$snl        `$exitCode = 1" "Write-Host `"WARNING: could not delete temporary directory `$workDirectory; `$(`$_.Exception.Message)`"") }
    Invoke-SelfTestCase 'F3 container removal cleanup failure does not set exitCode 1' $true {
        & $semantic (& $mutate "Write-Host `"WARNING: could not remove container `$containerName; `$(`$_.Exception.Message)`"$snl        `$exitCode = 1" "Write-Host `"WARNING: could not remove container `$containerName; `$(`$_.Exception.Message)`"") }
    Invoke-SelfTestCase 'F3 rollback failure does not set exitCode 1 or record failed secret' $true {
        & $semantic (& $mutate '$exitCode = 1' '') }
    Invoke-SelfTestCase 'F3 lock cleanup failure does not set exitCode 1' $true {
        & $semantic (& $mutate "Write-Host `"WARNING: could not release lock; `$(`$_.Exception.Message)`"$snl        `$exitCode = 1" "Write-Host `"WARNING: could not release lock; `$(`$_.Exception.Message)`"") }
    Invoke-SelfTestCase 'F3 lock deletion verification failure does not set exitCode 1' $true {
        & $semantic (& $mutate "Write-Host `"WARNING: could not delete lock file `$lockPath; it must be removed manually.`"$snl                `$exitCode = 1" "Write-Host `"WARNING: could not delete lock file `$lockPath; it must be removed manually.`"") }
    Invoke-SelfTestCase 'F3 lock absence check removed' $true {
        & $semantic (& $mutate "            if (Test-Path -LiteralPath `$lockPath) {$snl                Write-Host `"WARNING: could not delete lock file `$lockPath; it must be removed manually.`"$snl                `$exitCode = 1$snl            }" '') }
    # F7: endpoint check without name resolution
    Invoke-SelfTestCase 'F7 endpoint check resolving host names (Dns)' $true {
        & $semantic (& $mutate '    $address = $null' "    `$resolved = [System.Net.Dns]::GetHostAddresses(`$uri.DnsSafeHost)$snl    `$address = `$null") }
    Invoke-SelfTestCase 'S3 extra bind mount of the user profile' $true { & $semantic (& $mutate "'--entrypoint', 'sh'," "'--mount', `"type=bind,source=`$env:USERPROFILE,target=/host`", '--entrypoint', 'sh',") }
    Invoke-SelfTestCase 'S4 generator on the bridge network' $true { & $semantic (& $mutate "'--network', 'none'," "'--network', 'bridge',") }
    Invoke-SelfTestCase 'S5 dry-run gate removed' $true { & $semantic (& $mutate "if (-not `$CreateSecrets) {" "if (`$false) {") }
    Invoke-SelfTestCase 'unconditional kubectl delete is rejected' $true {
        & $semantic (& $mutate '$runId = [guid]' "Invoke-Kubectl @('-n', `$Namespace, 'delete', 'secret', '--all') 'x'`n`$runId = [guid]") }
    Invoke-SelfTestCase 'direct kubectl apply outside the wrappers' $true { & $semantic (& $mutate '$runId = [guid]' "& kubectl apply -f x`n`$runId = [guid]") }
    Invoke-SelfTestCase 'dynamic invocation (& $tool)' $true { & $semantic (& $mutate '$runId = [guid]' "`$tool = 'kubectl'; & `$tool get pods`n`$runId = [guid]") }
    Invoke-SelfTestCase 'Start-Process' $true { & $semantic (& $mutate '$runId = [guid]' "Start-Process docker`n`$runId = [guid]") }
    Invoke-SelfTestCase 'a call site passing its own --context' $true { & $semantic (& $mutate "@('info', '--format'" "@('--context', 'remote', 'info', '--format'") }
    Invoke-SelfTestCase 'unconditional name-based delete in Remove-OwnedSecret is rejected' $true {
        & $semantic (& $mutate '    throw "Automatic rollback deletion of Secret $Name is disabled: kubectl delete lacks server-side UID precondition support (DeleteOptions.preconditions.uid); deletion aborted to prevent replacement races. Secret must be removed manually."' "    Invoke-Kubectl @('-n', `$Namespace, 'delete', 'secret', `$Name, '--ignore-not-found') `"Deleting Secret `$Name`" | Out-Null") }
    Invoke-SelfTestCase 'Remove-OwnedSecret does not disable automatic rollback without server-side UID precondition' $true {
        & $semantic (& $mutate '    throw "Automatic rollback deletion of Secret $Name is disabled: kubectl delete lacks server-side UID precondition support (DeleteOptions.preconditions.uid); deletion aborted to prevent replacement races. Secret must be removed manually."' '    return') }
    Invoke-SelfTestCase 'expected UID validation removed from Remove-OwnedSecret' $true {
        & $semantic (& $mutate "    if (`$ExpectedUid -notmatch '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$') {$snl        throw `"Invalid or missing expected UID for Secret `$Name; cannot delete without a valid UID precondition.`"$snl    }" '') }
    Invoke-SelfTestCase 'Enter-RunLock not using Get-LockPath is rejected' $true {
        & $semantic (& $mutate '$path = Get-LockPath' '$path = ''C:\different.lock''') }
    Invoke-SelfTestCase 'finally lock cleanup not using Get-LockPath is rejected' $true {
        & $semantic (& $mutate '$lockPath = Get-LockPath' '$lockPath = ''C:\different.lock''') }
    Invoke-SelfTestCase 'Secrets created without the confirmed-UID branch' $true { & $semantic (& $mutate '} elseif ($ConfirmClusterUid -ne $identity.Uid) {' '} elseif ($false) {') }
    Invoke-SelfTestCase 'rollback moved out of finally' $true { & $semantic (& $mutate 'if (-not $succeeded -and $createdSecrets.Count -gt 0) {' 'if ($false) {') }
    Invoke-SelfTestCase 'image no longer pinned by digest' $true { & $semantic (& $mutate "(?::[A-Za-z0-9._-]+)?@sha256:[0-9a-f]{64}$')]" "(?::[A-Za-z0-9._-]+)?')]") }
    Invoke-SelfTestCase 'image may be pulled' $true { & $semantic (& $mutate "'--pull', 'never'," "'--pull', 'always',") }
    Invoke-SelfTestCase 'Docker context changed' $true { & $semantic (& $mutate "`$DockerContextName = 'desktop-linux'" "`$DockerContextName = 'remote-engine'") }
    Invoke-SelfTestCase 'Kubernetes context changed' $true { & $semantic (& $mutate "`$KubeContextName = 'docker-desktop'" "`$KubeContextName = 'company-cluster'") }
    Invoke-SelfTestCase 'consumer list includes the master directory' $true { & $semantic (& $mutate "'postgres'$snl)" "'postgres', '.master'$snl)") }
    Invoke-SelfTestCase 'pins: an otherwise harmless change to a pinned function is flagged' $true {
        Test-SecretScriptText (& $mutate "throw `"`$What failed (docker exit code `$LASTEXITCODE).`"" "throw `"`$What failed (docker exit `$LASTEXITCODE).`"") $distribution }
    Invoke-SelfTestCase 'pins: an otherwise harmless change to the main block is flagged' $true {
        Test-SecretScriptText (& $mutate "Write-Host `"Created `$secretName.`"" "Write-Host `"Created Secret `$secretName.`"") $distribution }
    Invoke-SelfTestCase 'allowed: the script as it is (all checks and pins)' $false { Test-SecretScriptText $scriptText $distribution }

    # --- image builds (F2)
    $images = Get-ImageBuildInputs $RepositoryRoot
    $withService = {
        param([string] $Service, [string] $Key, [scriptblock] $Change)
        $copy = Copy-ImageBuildInputs $images
        if (-not $copy.Services.Contains($Service)) { throw "probe setup: no service $Service" }
        $before = $copy.Services[$Service][$Key]
        $copy.Services[$Service][$Key] = & $Change $before
        if ($copy.Services[$Service][$Key] -eq $before) { throw "probe setup: $Service $Key unchanged" }
        return $copy
    }
    $withText = {
        param([string] $Key, [scriptblock] $Change)
        $copy = Copy-ImageBuildInputs $images
        $before = $copy[$Key]
        $copy[$Key] = & $Change $before
        if ($copy[$Key] -eq $before) { throw "probe setup: $Key unchanged" }
        return $copy
    }
    Invoke-SelfTestCase 'allowed: the image builds as they are' $false { Test-ImageBuildPolicy $images }
    # Per-service allowances. Each probe counts only the violation it is about.
    $imageReporting = { param($Violations, [string] $Text) @(Get-Messages $Violations | Where-Object { $_.Contains($Text) }) }
    $withInclude = { param([string] $Service, [string] $Rule) & $withService $Service 'Ignore' { param($t) $t -replace '(?m)^\*\s*$', "*`n$Rule" } }
    $withCopy = { param([string] $Service, [string] $Path) & $withService $Service 'Dockerfile' { param($t) $t + "`nCOPY $Path /copied/`n" } }
    Invoke-SelfTestCase 'ai-service re-includes keys/' $true {
        & $imageReporting (Test-ImageBuildPolicy (& $withInclude 'ai-service' '!keys/')) "services/ai-service/.dockerignore re-includes '!keys/'" }
    Invoke-SelfTestCase 'ai-service re-includes a key file under app/' $true {
        & $imageReporting (Test-ImageBuildPolicy (& $withInclude 'ai-service' '!app/keys/signing.pem')) "services/ai-service/.dockerignore re-includes '!app/keys/signing.pem'" }
    Invoke-SelfTestCase 'ai-service Dockerfile copies keys/' $true {
        & $imageReporting (Test-ImageBuildPolicy (& $withCopy 'ai-service' 'keys/')) "copies 'keys/' from the build context" }
    Invoke-SelfTestCase 'ai-service .dockerignore no longer excludes *.pem' $true {
        & $imageReporting (Test-ImageBuildPolicy (& $withService 'ai-service' 'Ignore' { param($t) $t -replace '(?m)^\*\*/\*\.pem\s*$', '' })) 'services/ai-service/.dockerignore does not exclude **/*.pem' }
    Invoke-SelfTestCase 'ai-service does not gain the Maven allowances' $true {
        & $imageReporting (Test-ImageBuildPolicy (& $withInclude 'ai-service' '!src/main/')) "services/ai-service/.dockerignore re-includes '!src/main/'" }
    Invoke-SelfTestCase 'another service re-includes !app/' $true {
        & $imageReporting (Test-ImageBuildPolicy (& $withInclude 'job-service' '!app/')) "services/job-service/.dockerignore re-includes '!app/'" }
    Invoke-SelfTestCase 'another service re-includes !requirements.txt' $true {
        & $imageReporting (Test-ImageBuildPolicy (& $withInclude 'auth-service' '!requirements.txt')) "services/auth-service/.dockerignore re-includes '!requirements.txt'" }
    Invoke-SelfTestCase 'another service Dockerfile copies app/' $true {
        & $imageReporting (Test-ImageBuildPolicy (& $withCopy 'job-service' 'app/')) "copies 'app/' from the build context" }
    Invoke-SelfTestCase 'another service Dockerfile copies requirements.txt' $true {
        & $imageReporting (Test-ImageBuildPolicy (& $withCopy 'auth-service' 'requirements.txt')) "copies 'requirements.txt' from the build context" }
    Invoke-SelfTestCase 'F2 .dockerignore no longer excludes the keys directory' $true {
        Test-ImageBuildPolicy (& $withService 'auth-service' 'Ignore' { param($t) $t -replace '(?m)^src/main/resources/keys/\s*$', '' }) }
    Invoke-SelfTestCase 'F2 .dockerignore re-includes the keys directory' $true {
        Test-ImageBuildPolicy (& $withService 'auth-service' 'Ignore' { param($t) $t + "`n!src/main/resources/keys/`n" }) }
    Invoke-SelfTestCase 'F2 .dockerignore no longer excludes *.pem' $true {
        Test-ImageBuildPolicy (& $withService 'application-service' 'Ignore' { param($t) $t -replace '(?m)^\*\*/\*\.pem\s*$', '' }) }
    Invoke-SelfTestCase 'F2 .dockerignore is not an allowlist' $true {
        Test-ImageBuildPolicy (& $withService 'job-service' 'Ignore' { param($t) $t -replace '(?m)^\*\s*$', '' }) }
    Invoke-SelfTestCase 'F2 Dockerfile copies the whole build context' $true {
        Test-ImageBuildPolicy (& $withService 'auth-service' 'Dockerfile' { param($t) $t.Replace('COPY src/main/ src/main/', 'COPY . .') }) }
    Invoke-SelfTestCase 'F2 Dockerfile uses ADD' $true {
        Test-ImageBuildPolicy (& $withService 'auth-service' 'Dockerfile' { param($t) $t.Replace('COPY src/main/ src/main/', 'ADD src/main/ src/main/') }) }
    Invoke-SelfTestCase 'F2 Dockerfile build guard removed' $true {
        Test-ImageBuildPolicy (& $withService 'application-service' 'Dockerfile' { param($t) $t.Replace("find target/classes -name '*.pem'", 'true') }) }
    Invoke-SelfTestCase 'F2 Dockerfile bind-mounts the build context into RUN' $true {
        Test-ImageBuildPolicy (& $withService 'auth-service' 'Dockerfile' { param($t) $t.Replace('RUN --mount=type=cache,target=/root/.m2', 'RUN --mount=type=bind,source=.,target=/ctx --mount=type=cache,target=/root/.m2') }) }
    Invoke-SelfTestCase 'F2 Dockerfile copies from the frontend context (not the gateway)' $true {
        Test-ImageBuildPolicy (& $withService 'job-service' 'Dockerfile' { param($t) $t.Replace('COPY mvnw pom.xml ./', "COPY mvnw pom.xml ./`nCOPY --from=frontend-src src/ /x/") }) }
    Invoke-SelfTestCase 'F2 compose builds a service from the repository root' $true {
        Test-ImageBuildPolicy (& $withText 'Compose' { param($t) $t.Replace('build: { context: ./services/auth-service }', 'build: { context: . }') }) }
    Invoke-SelfTestCase 'F2 compose adds a build context to another service' $true {
        Test-ImageBuildPolicy (& $withText 'Compose' { param($t) $t.Replace("    build: { context: ./services/job-service }", "    build:`n      context: ./services/job-service`n      additional_contexts:`n        keys: ./services/auth-service/src/main/resources/keys") }) }
    Invoke-SelfTestCase 'F2 frontend .dockerignore no longer excludes *.pem' $true {
        Test-ImageBuildPolicy (& $withText 'FrontendIgnore' { param($t) $t -replace '(?m)^\*\*/\*\.pem\s*$', '' }) }
    Invoke-SelfTestCase 'F2 a .der key file under src/main' $true {
        $copy = Copy-ImageBuildInputs $images
        $copy.Sources.Add([pscustomobject]@{ Path = 'services\auth-service\src\main\resources\signing.der'; Extension = '.der'; EmbedsPrivateKey = $false })
        Test-ImageBuildPolicy $copy }
    Invoke-SelfTestCase 'F2 a source file embedding a private key' $true {
        $copy = Copy-ImageBuildInputs $images
        $copy.Sources.Add([pscustomobject]@{ Path = 'services\job-service\src\main\resources\application.yaml'; Extension = '.yaml'; EmbedsPrivateKey = $true })
        Test-ImageBuildPolicy $copy }
    # ai-service/app. These write real files to a temporary tree and go through the real file
    # walk, so they prove the scan reaches them. Each counts only the violation it is about.
    $scanRoot = Join-Path ([System.IO.Path]::GetTempPath()) ('secret-matrix-scan-' + [guid]::NewGuid().ToString('N'))
    $scanning = {
        param([string] $Relative, [string] $Text, [string] $Expected)
        $full = Join-Path $scanRoot $Relative
        [void] (New-Item -ItemType Directory -Force -Path (Split-Path -Parent $full))
        [System.IO.File]::WriteAllText($full, $Text)
        try {
            $copy = Copy-ImageBuildInputs $images
            foreach ($source in (Get-ImageBuildInputs $scanRoot).Sources) { $copy.Sources.Add($source) }
            & $imageReporting (Test-ImageBuildPolicy $copy) $Expected
        } finally {
            Remove-Item -LiteralPath $full -Force
        }
    }
    # Made-up bodies, split so this file never contains a contiguous one.
    $pemBody = ('QUJD' * 6) + ('REVG' * 6)
    try {
        foreach ($extension in @('.der', '.crt', '.cer', '.pfx')) {
            Invoke-SelfTestCase "ai-service/app holding a $extension file" $true {
                & $scanning "services\ai-service\app\signing$extension" 'x' "signing$extension is a key-like file type" }
        }
        Invoke-SelfTestCase 'ai-service/app holding a key-like file in a subdirectory, in capitals' $true {
            & $scanning 'services\ai-service\app\deep\er\SIGNING.PFX' 'x' 'SIGNING.PFX is a key-like file type' }
        Invoke-SelfTestCase 'ai-service/app source embedding a private key (escaped newline)' $true {
            & $scanning 'services\ai-service\app\config\keys.py' ('KEY = "' + $PemMarker + 'PRIVATE KEY-----\n' + $pemBody + '"') 'keys.py embeds a PEM private key' }
        Invoke-SelfTestCase 'ai-service/app source embedding a private key (real newline)' $true {
            & $scanning 'services\ai-service\app\key_data.py' ($PemMarker + "PRIVATE KEY-----`n" + $pemBody + "`n") 'key_data.py embeds a PEM private key' }
        Invoke-SelfTestCase 'ai-service/app non-Python file embedding an RSA private key' $true {
            & $scanning 'services\ai-service\app\notes.txt' ($PemMarker + "RSA PRIVATE KEY-----`n" + $pemBody + "`n") 'notes.txt embeds a PEM private key' }
        Invoke-SelfTestCase 'allowed: an ordinary ai-service/app source file' $false {
            & $scanning 'services\ai-service\app\ordinary.py' 'print("no keys here")' 'ordinary.py' }
        Invoke-SelfTestCase 'allowed: ai-service/app naming a private key without any key material' $false {
            & $scanning 'services\ai-service\app\mentions.py' ('MARKER = "' + $PemMarker + 'PRIVATE KEY-----"') 'mentions.py' }
        Invoke-SelfTestCase 'allowed: a key-like file in ai-service outside app/, which never enters the image' $false {
            & $scanning 'services\ai-service\tests\fixture.der' 'x' 'fixture.der' }
        Invoke-SelfTestCase 'allowed: a directory only named like app/ in ai-service' $false {
            & $scanning 'services\ai-service\application\fixture.der' 'x' 'fixture.der' }
        Invoke-SelfTestCase 'allowed: the scan of app/ applies to ai-service only' $false {
            & $scanning 'services\job-service\app\fixture.der' 'x' 'fixture.der' }
        Invoke-SelfTestCase 'a key-like file under another service src/main is still found by the walk' $true {
            & $scanning 'services\auth-service\src\main\resources\signing.der' 'x' 'signing.der is a key-like file type' }
        Invoke-SelfTestCase 'a source under another service src/main embedding a key is still found by the walk' $true {
            & $scanning 'services\job-service\src\main\resources\application.yaml' ('key: "' + $PemMarker + 'PRIVATE KEY-----\n' + $pemBody + '"') 'application.yaml embeds a PEM private key' }
    } finally {
        if (Test-Path -LiteralPath $scanRoot) { Remove-Item -LiteralPath $scanRoot -Recurse -Force }
    }
    Invoke-SelfTestCase 'F2 embedded-key detection itself (a PEM body in text)' $true {
        # A made-up body, split so this file never contains a contiguous one.
        $sample = 'key: "' + $PemMarker + 'PRIVATE KEY-----\n' + ('QUJD' * 6) + ('REVG' * 6) + '"'
        $pattern = [regex]::Escape($PemMarker) + '[A-Z ]*PRIVATE KEY-----\s*(\\n|\r?\n)\s*"?[A-Za-z0-9+/]{40,}'
        if ($sample -match $pattern) { 'detected' } }
    Write-Host ''
}

Invoke-Check 'image builds: per-service contexts, .dockerignore allowlists excluding keys, reviewed COPY sources, build guards (legacy-api: other repository, not verified)' {
    Test-ImageBuildPolicy (Get-ImageBuildInputs $RepositoryRoot)
}
Invoke-Check 'generator directory holds only generate.sh' {
    Test-GeneratorDirectory @(Get-ChildItem -LiteralPath (Join-Path $RepositoryRoot 'local-dev\docker\dev-secrets') -Force | ForEach-Object { $_.Name })
}
Invoke-Check 'generate.sh: only reviewed statements and helpers; distribution matches the policy for every key and secret' { Test-Distribution $distribution }
Invoke-Check 'compose.yaml mounts only each service''s own secrets, read-only' { Test-Compose $composeText $distribution }
Invoke-Check 'no committed development key material or PEM material anywhere under k8s/ (raw or base64)' { Test-CommittedKeysAbsent $RepositoryRoot $slices }

$k8sRoot = Join-Path $RepositoryRoot 'k8s'
Invoke-Check 'Kubernetes scaffold files exist' {
    foreach ($required in @('k8s/base/kustomization.yaml', 'k8s/base/namespace.yaml', 'k8s/overlays/local/kustomization.yaml')) {
        if (-not (Test-Path -LiteralPath (Join-Path $RepositoryRoot $required) -PathType Leaf)) { "missing $required" }
    }
}
# -Include is ignored with -LiteralPath in Windows PowerShell 5.1: filter explicitly.
$yamlFiles = @(Get-ChildItem -LiteralPath $k8sRoot -Recurse -File | Where-Object { @('.yaml', '.yml') -contains $_.Extension.ToLowerInvariant() })
$remoteFound = $false
Invoke-Check 'kustomizations: no remote resources, plugins, Helm, secretGenerator or paths outside k8s/' {
    $kustomizations = @($yamlFiles | Where-Object { $_.Name -match '^kustomization\.ya?ml$' })
    if ($kustomizations.Count -eq 0) { 'no kustomization files found' }
    foreach ($file in $kustomizations) {
        $label = $file.FullName.Substring($RepositoryRoot.Length + 1)
        $documents = ConvertFrom-SimpleYaml ([System.IO.File]::ReadAllText($file.FullName))
        foreach ($document in $documents) {
            $messages = @(Get-Messages (Test-Kustomization $document $label $file.DirectoryName $k8sRoot))
            if (@($messages | Where-Object { $_ -match 'remote' }).Count -gt 0) { $script:remoteFound = $true }
            $messages
        }
    }
}
Invoke-Check 'every Kubernetes YAML file parses and follows the manifest policy' {
    if ($yamlFiles.Count -eq 0) { 'no YAML files found under k8s/' }
    foreach ($file in $yamlFiles) {
        $label = $file.FullName.Substring($RepositoryRoot.Length + 1)
        $text = [System.IO.File]::ReadAllText($file.FullName)
        if ($file.Name -match '^kustomization\.ya?ml$') {
            Find-ForbiddenManifestContent $text $label
            Find-KeyMaterial $text $label $slices
            try { [void] (ConvertFrom-SimpleYaml $text) } catch { "$($label): cannot be verified: $($_.Exception.Message)" }
        } else {
            Test-ManifestDocuments $text $label $distribution $slices
        }
    }
}

$kubectl = Get-Command kubectl -ErrorAction SilentlyContinue
$kustomizationDirectories = @(Join-Path $k8sRoot 'base')
$overlayRoot = Join-Path $k8sRoot 'overlays'
if (Test-Path -LiteralPath $overlayRoot) {
    $kustomizationDirectories += @(Get-ChildItem -LiteralPath $overlayRoot -Directory -Recurse |
        Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'kustomization.yaml') } | ForEach-Object { $_.FullName })
}
foreach ($directory in $kustomizationDirectories) {
    $label = $directory.Substring($RepositoryRoot.Length + 1).Replace('\', '/')
    $script:rendered = $null
    Invoke-Check "rendered $label (kubectl kustomize, offline) follows the manifest policy" {
        if ($script:remoteFound) { throw 'not rendered: a kustomization names a remote resource (rendering would use the network)' }
        if ($null -eq $kubectl) { throw 'kubectl not found (needed for offline kustomize rendering)' }
        $output = & $kubectl.Source kustomize $directory
        if ($LASTEXITCODE -ne 0) { throw "kubectl kustomize $label failed with exit code $LASTEXITCODE" }
        $script:rendered = @($output) -join "`n"
        Test-ManifestDocuments $script:rendered $label $distribution $slices -RequireNamespace
    }
    $isOverlay = $label -ne 'k8s/base'
    $sizingRule = 'sets no sizes or storage class (they belong in an overlay)'
    if ($isOverlay) { $sizingRule = 'sizes every claim and container' }
    Invoke-Check "rendered $label $sizingRule" {
        if ($null -eq $script:rendered) { throw 'not rendered (see the check above)' }
        Test-Sizing $script:rendered $label -Overlay:$isOverlay
    }
}

Invoke-Check "PostgreSQL init script: $InitScriptCopy is byte-identical to $InitScriptSource" {
    $read = { param([string] $Relative)
        $path = Join-Path $RepositoryRoot $Relative
        if (Test-Path -LiteralPath $path -PathType Leaf) { return , [System.IO.File]::ReadAllBytes($path) }
        return , $null }
    Test-InitScriptCopy (& $read $InitScriptSource) (& $read $InitScriptCopy)
}

Invoke-Check 'New-LocalSecrets.ps1: wrappers, reviewed calls, container options, copies, deletes, gates, rollback and pins' {
    Test-SecretScriptText $scriptText $distribution
}

Write-Host ''
if ($script:Failed -gt 0) {
    Write-Host "Result: FAILED ($script:Failed failed, $script:Passed passed)"
    exit 1
}
Write-Host "Result: PASSED ($script:Passed checks)"
exit 0
