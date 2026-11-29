<#
.SYNOPSIS
    Creates the Talent Hiring Secrets in the LOCAL Docker Desktop Kubernetes
    cluster from freshly generated development keys, secrets and passwords.

.DESCRIPTION
    Three levels, each an explicit opt-in:

      (no switches)        Prints the plan. Generates nothing, starts no
                           container and contacts neither Docker nor Kubernetes.

      -CreateSecrets       Read-only checks of the local Docker engine, the
                           generator image and the cluster, then prints the
                           cluster's identity (including the UID of its
                           kube-system namespace) and stops. Changes nothing.

      -CreateSecrets -ConfirmClusterUid <uid>
                           Only when <uid> is the UID just shown: generates the
                           material and creates the Secrets.

    Targets are fixed, never taken from the environment: the kubectl context
    "docker-desktop" and the Docker context "desktop-linux" (Docker Desktop's
    local engine pipe). Every docker and kubectl call names its context
    explicitly. The cluster must answer on a loopback IP address (given as an
    IP literal: no host name is resolved), have only Docker Desktop node names,
    and match the confirmed UID: a loopback address alone is never accepted as
    proof that a cluster is local (a tunnel to a shared cluster also listens on
    127.0.0.1).

    Generation:
      * runs the existing local-dev/docker/dev-secrets/generate.sh, unchanged,
        in a throwaway container: image pinned by digest (-GeneratorImage) and
        already present locally (--pull never), declaring no volumes; no
        network; its only mount is the generator directory, read-only. No
        Docker volume is used, so the Compose "dev-secrets" volume and every
        Compose data volume are never mounted, read, changed or deleted;
      * inside the container, before anything is copied out, deletes the
        generator's master directory (every key in one place) and the
        directories of consumers that do not run in Kubernetes;
      * then, one consumer at a time: copies that consumer's directory into a
        temporary directory outside the repository that only the current user
        can read, creates its Secret, and deletes the copied files at once. At
        most one consumer's plaintext files exist on this disk at any moment.

    Secrets: one "<consumer>-secrets" per consumer, holding exactly the files
    generate.sh placed for it (the per-service split Compose uses: only
    application-service gets the application-service token's private key;
    auth-service, candidate-service and job-service get its public key). Values
    are passed as files (--from-file), never on a command line or in output.
    Secret keys are the file paths with "/" written as "__".

    Safety:
      * never overwrites: refuses if any of the Secrets already exists;
      * on a failure, cleans up in this order: plaintext files on this disk, the
        generator container, then the Secrets this run created (each only while
        its UID is still the one recorded from this run's own create call);
      * one run at a time (a lock file opened delete-on-close);
      * leftovers of an earlier run that was killed (its generator container,
        its temporary directory) are removed only if their names match this
        script's exact pattern and, for directories, they carry this user's
        ownership marker; anything else is reported and left alone.

    Output names Secrets, keys, files and resources; never a value.

    VERIFICATION STATUS
      Checked offline by k8s/tests/Test-SecretMatrix.ps1 (from this script's
      syntax tree; the script is never run by that test): which docker and
      kubectl operations exist and with which arguments, the generator container
      options, the single-consumer copy, the gates, the order of the creation
      steps and of the cleanup, that nothing else reads, writes, copies or
      prints files or values, and the reviewed code (pinned by hash).
      Intended, NOT yet verified by a runtime test:
        - cleanup and rollback also run on Ctrl+C ("finally" during a stopped
          pipeline, including its docker/kubectl calls);
        - the lock file disappears when the process is killed;
        - Docker Desktop's node names and provider IDs match the patterns
          below, and its kubeconfig server is an IP literal;
        - "kubectl config current-context" and "config view --minify" behave as
          expected together with --context;
        - "docker create --pull never" with a digest reference, "kubectl create
          secret ... -o jsonpath={.metadata.uid}", Set-Acl on the temporary
          directory and "docker cp" to a Windows path;
        - docker and kubectl error messages never contain file contents.
      Known, accepted until a runtime probe decides: automatic rollback deletion
      is disabled because kubectl delete does not support server-side UID
      preconditions (DeleteOptions.preconditions.uid), and raw API calls would
      leak Secret values in output; unconditional name-based deletion is
      refused to prevent accidental deletion of replacement objects.

    BEFORE ANY DEPLOYMENT
      The production-profile configuration must be assessed. Under a non-prod
      profile, a missing Secret file makes application-service, auth-service and
      offer-service fall back to the publicly known "local-development-..." HMAC
      defaults in their application.yaml (their guards reject those defaults
      only under the "prod"/"production" profile). This script does not set or
      change any profile.

.PARAMETER CreateSecrets
    Opt-in to contact Docker and Kubernetes (read-only without -ConfirmClusterUid).

.PARAMETER ConfirmClusterUid
    The kube-system namespace UID printed by a -CreateSecrets run. Required to
    change anything.

.PARAMETER GeneratorImage
    The generator image by digest, e.g. eclipse-temurin@sha256:<64 hex>. It must
    already be present locally. Required with -CreateSecrets.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File k8s\scripts\New-LocalSecrets.ps1

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File k8s\scripts\New-LocalSecrets.ps1 -CreateSecrets -GeneratorImage eclipse-temurin@sha256:<digest>

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File k8s\scripts\New-LocalSecrets.ps1 -CreateSecrets -GeneratorImage eclipse-temurin@sha256:<digest> -ConfirmClusterUid <uid>
#>
[CmdletBinding()]
param(
    [switch] $CreateSecrets,
    [ValidatePattern('^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$')]
    [string] $ConfirmClusterUid,
    [ValidatePattern('^[a-z0-9]+(?:[._/-][a-z0-9]+)*(?::[A-Za-z0-9._-]+)?@sha256:[0-9a-f]{64}$')]
    [string] $GeneratorImage
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$Namespace = 'talent-hiring'
$KubeContextName = 'docker-desktop'
$DockerContextName = 'desktop-linux'
$DockerEndpoint = 'npipe:////./pipe/dockerDesktopLinuxEngine'
$ResourcePrefix = 'talent-hiring-k8s-secrets-'
$ContainerLabel = 'talent-hiring.purpose=k8s-local-secrets'
$OwnerMarkerName = '.talent-hiring-k8s-secrets-owner'
# Assumed Docker Desktop names (kubeadm mode: "docker-desktop"; kind mode:
# "desktop-control-plane", "desktop-worker*"); to be confirmed by a runtime test.
$DockerDesktopNodePattern = '^(docker-desktop|desktop-control-plane|desktop-worker[0-9]*)$'
$DockerDesktopProviderPrefix = 'kind://docker/desktop/'
$RepositoryRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..\..')).Path
$GeneratorScripts = Join-Path $RepositoryRoot 'local-dev\docker\dev-secrets'

# The consumers that run in Kubernetes. Not here: discovery-server and the API
# gateway's registry account (Eureka is not deployed), legacy-api (not part of
# the Kubernetes plan). Their directories are deleted inside the container.
$KubernetesConsumers = @(
    'auth-service', 'job-service', 'candidate-service', 'application-service',
    'document-service', 'interview-service', 'offer-service', 'notification-service',
    'audit-service', 'ai-service', 'postgres'
)

# ---------------------------------------------------------------- native calls
# The only two places that run docker or kubectl. Each names its fixed context,
# so neither the environment nor the current context can redirect a call.

function Invoke-Docker([string[]] $Arguments, [string] $What) {
    $output = & docker --context $DockerContextName @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$What failed (docker exit code $LASTEXITCODE)." }
    return ((@($output) -join "`n").Trim())
}

function Invoke-Kubectl([string[]] $Arguments, [string] $What) {
    $output = & kubectl --context $KubeContextName @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$What failed (kubectl exit code $LASTEXITCODE)." }
    return ((@($output) -join "`n").Trim())
}

function Get-SecretName([string] $Consumer) { return "$Consumer-secrets" }

# ---------------------------------------------------------------- checks

function Assert-Prerequisites {
    foreach ($command in @('docker', 'kubectl')) {
        if ($null -eq (Get-Command $command -ErrorAction SilentlyContinue)) { throw "$command was not found on PATH." }
    }
    foreach ($consumer in $KubernetesConsumers) {
        if ($consumer -notmatch '^[a-z0-9]+(-[a-z0-9]+)*$') { throw "Invalid consumer name '$consumer'." }
    }
    # Only generate.sh may be visible to the generator container.
    $entries = @(Get-ChildItem -LiteralPath $GeneratorScripts -Force | ForEach-Object { $_.Name })
    if ($entries.Count -ne 1 -or $entries[0] -ne 'generate.sh') {
        throw "$GeneratorScripts must contain only generate.sh (found: $($entries -join ', '))."
    }
    # --mount is a comma-separated list: a comma or quote in the path would change it.
    if ($GeneratorScripts -match '[,"]') { throw 'The repository path contains a comma or quote; it cannot be passed safely to docker --mount.' }
}

function Assert-LocalDocker {
    if ($env:DOCKER_HOST) { throw 'DOCKER_HOST is set; refusing to use any Docker engine but the local Docker Desktop one.' }
    if ($env:DOCKER_CONTEXT -and $env:DOCKER_CONTEXT -ne $DockerContextName) { throw "DOCKER_CONTEXT is '$($env:DOCKER_CONTEXT)'; refusing to continue." }
    $endpoint = Invoke-Docker @('context', 'inspect', $DockerContextName, '--format', '{{.Endpoints.docker.Host}}') 'Inspecting the Docker context'
    if ($endpoint -ne $DockerEndpoint) { throw "Docker context '$DockerContextName' points at '$endpoint', not Docker Desktop's local engine." }
    $info = Invoke-Docker @('info', '--format', '{{.Name}}|{{.OperatingSystem}}') 'Contacting the Docker engine'
    $parts = $info -split '\|', 2
    if ($parts.Count -ne 2 -or $parts[0] -ne 'docker-desktop' -or $parts[1] -notlike 'Docker Desktop*') {
        throw 'The Docker engine does not identify itself as Docker Desktop; refusing to continue.'
    }
}

function Assert-GeneratorImage {
    $inspect = Invoke-Docker @('image', 'inspect', $GeneratorImage, '--format', '{{.ID}}|{{json .RepoDigests}}|{{json .Config.Volumes}}|{{.Os}}') 'Inspecting the generator image (it must be present locally)'
    $parts = $inspect -split '\|', 4
    if ($parts.Count -ne 4 -or $parts[3] -ne 'linux') { throw 'The generator image is not a Linux image.' }
    if ($parts[2] -ne 'null' -and $parts[2] -ne '{}' -and $parts[2] -ne '') {
        throw 'The generator image declares volumes, which could retain generated key material; refusing to use it.'
    }
    $expectedDigest = $GeneratorImage -replace '^.*@', ''
    $repoDigests = $parts[1]
    if ($repoDigests -eq 'null' -or $repoDigests -eq '[]' -or $repoDigests -notmatch [regex]::Escape("@$expectedDigest")) {
        throw "The generator image does not match the expected repository digest '$expectedDigest'."
    }
}

# IP literals only: a host name (even "localhost") would need a hosts-file or
# DNS lookup whose answer this script does not control, so it is refused.
function Test-LoopbackServer([string] $Server) {
    $uri = $null
    if (-not [Uri]::TryCreate($Server, [UriKind]::Absolute, [ref] $uri) -or $uri.Scheme -ne 'https') { return $false }
    if ($uri.HostNameType -ne [UriHostNameType]::IPv4 -and $uri.HostNameType -ne [UriHostNameType]::IPv6) { return $false }
    $address = $null
    if (-not [System.Net.IPAddress]::TryParse($uri.Host.Trim('[', ']'), [ref] $address)) { return $false }
    return [System.Net.IPAddress]::IsLoopback($address)
}

# Read-only. Returns the cluster's identity; throws unless it is Docker Desktop's.
function Get-ClusterIdentity {
    $current = Invoke-Kubectl @('config', 'current-context') 'Reading the current kubectl context'
    if ($current -ne $KubeContextName) { throw "The current kubectl context is '$current', not '$KubeContextName'. Refusing to continue." }
    $server = Invoke-Kubectl @('config', 'view', '--minify', '-o', 'jsonpath={.clusters[0].cluster.server}') 'Reading the API server address'
    if (-not (Test-LoopbackServer $server)) { throw "Context '$KubeContextName' points at '$server', which is not an HTTPS endpoint on a loopback IP address." }
    $ready = ''
    try { $ready = Invoke-Kubectl @('get', '--raw', '/readyz', '--request-timeout=5s') 'Checking the API server' } catch { $ready = '' }
    if ($ready -ne 'ok') { throw 'The Kubernetes API server is not reachable or not ready. This script never starts Kubernetes; start it yourself and re-run.' }
    $nodes = @((Invoke-Kubectl @('get', 'nodes', '-o', 'jsonpath={.items[*].metadata.name}') 'Listing nodes') -split '\s+' | Where-Object { $_ })
    if ($nodes.Count -eq 0) { throw 'The cluster reports no nodes.' }
    foreach ($node in $nodes) {
        if ($node -notmatch $DockerDesktopNodePattern) { throw "Node '$node' is not a Docker Desktop node; refusing to continue." }
    }
    $providers = @((Invoke-Kubectl @('get', 'nodes', '-o', 'jsonpath={.items[*].spec.providerID}') 'Reading node provider IDs') -split '\s+' | Where-Object { $_ })
    foreach ($provider in $providers) {
        if (-not $provider.StartsWith($DockerDesktopProviderPrefix)) { throw "A node's provider ID is not Docker Desktop's; refusing to continue." }
    }
    $uid = Invoke-Kubectl @('get', 'namespace', 'kube-system', '-o', 'jsonpath={.metadata.uid}') 'Reading the cluster identity'
    if ($uid -notmatch '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$') { throw 'The cluster identity (kube-system UID) could not be read.' }
    return [pscustomobject]@{ Server = $server; Nodes = $nodes; Uid = $uid }
}

function Assert-TargetNamespace {
    $enforce = Invoke-Kubectl @('get', 'namespace', $Namespace, '--ignore-not-found', '-o', 'jsonpath={.metadata.labels.pod-security\.kubernetes\.io/enforce}') 'Looking up the namespace'
    if ($enforce -ne 'restricted') {
        throw "Namespace '$Namespace' does not exist or does not enforce the restricted Pod Security profile. Create it from k8s/ first; this script does not create namespaces."
    }
}

function Assert-NoExistingSecrets {
    $names = @($KubernetesConsumers | ForEach-Object { Get-SecretName $_ })
    $existing = Invoke-Kubectl (@('-n', $Namespace, 'get', 'secret') + $names + @('--ignore-not-found', '-o', 'name')) 'Looking up existing Secrets'
    if ($existing -ne '') {
        $list = (($existing -split "`n") | ForEach-Object { $_.Trim() }) -join ', '
        throw "These Secrets already exist: $list. Nothing was changed. Delete them deliberately before re-running (their passwords may already be in use by a database)."
    }
}

# ---------------------------------------------------------------- local state

function Get-LockPath {
    return (Join-Path ([System.IO.Path]::GetTempPath()) ($ResourcePrefix + 'run.lock'))
}

# Held for the whole run and opened delete-on-close, so the file is intended to
# disappear when the run ends, however it ends (not yet verified for a killed
# process).
function Enter-RunLock {
    $path = Get-LockPath
    try {
        return New-Object System.IO.FileStream($path, [System.IO.FileMode]::OpenOrCreate, [System.IO.FileAccess]::ReadWrite,
            [System.IO.FileShare]::None, 1, [System.IO.FileOptions]::DeleteOnClose)
    } catch {
        throw 'Another New-LocalSecrets.ps1 run is in progress (its lock is held); refusing to continue.'
    }
}

# With the run lock held, no other run is active: what matches this script's
# exact patterns is a leftover of a killed run and may still hold key material.
function Remove-Leftovers {
    $containerPattern = '^' + [regex]::Escape($ResourcePrefix) + '[0-9a-f]{12}$'
    $listed = Invoke-Docker @('ps', '--all', '--filter', "label=$ContainerLabel", '--format', '{{.ID}}|{{.Names}}') 'Looking for leftover generator containers'
    foreach ($line in @($listed -split "`n" | Where-Object { $_.Trim() })) {
        $parts = $line.Trim() -split '\|', 2
        if ($parts.Count -eq 2 -and $parts[0] -match '^[0-9a-f]{12,64}$' -and $parts[1] -match $containerPattern) {
            Invoke-Docker @('rm', '--force', $parts[0]) "Removing leftover container $($parts[1])" | Out-Null
            Write-Host "Removed leftover generator container $($parts[1])."
        } else {
            Write-Host "WARNING: container '$($parts[-1])' carries the generator label but not its name pattern; left alone."
        }
    }
    $sid = [System.Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    $directoryPattern = '^' + [regex]::Escape($ResourcePrefix) + '[0-9a-f]{32}$'
    foreach ($directory in @(Get-ChildItem -LiteralPath ([System.IO.Path]::GetTempPath()) -Directory -Filter ($ResourcePrefix + '*') -ErrorAction SilentlyContinue)) {
        $marker = Join-Path $directory.FullName $OwnerMarkerName
        $owned = $directory.Name -match $directoryPattern -and
            (Test-Path -LiteralPath $marker -PathType Leaf) -and
            ([System.IO.File]::ReadAllText($marker) -eq $sid) -and
            ((Get-Acl -LiteralPath $directory.FullName).GetOwner([System.Security.Principal.SecurityIdentifier]).Value -eq $sid)
        if ($owned) {
            Remove-Item -LiteralPath $directory.FullName -Recurse -Force
            Write-Host "Removed leftover temporary directory $($directory.Name)."
        } else {
            Write-Host "WARNING: '$($directory.Name)' is not provably a leftover of this script for this user; left alone."
        }
    }
}

# A new directory outside the repository, readable by the current user only,
# carrying this user's ownership marker. Returns its canonical full path.
function New-PrivateTemporaryDirectory([string] $RunId) {
    $full = [System.IO.Path]::GetFullPath((Join-Path ([System.IO.Path]::GetTempPath()) ($ResourcePrefix + $RunId)))
    $repository = [System.IO.Path]::GetFullPath($RepositoryRoot).TrimEnd('\') + '\'
    if ($full.StartsWith($repository, [StringComparison]::OrdinalIgnoreCase)) { throw 'The temporary directory would be inside the repository.' }
    New-Item -ItemType Directory -Path $full | Out-Null
    $user = [System.Security.Principal.WindowsIdentity]::GetCurrent().User
    $acl = Get-Acl -LiteralPath $full
    $acl.SetAccessRuleProtection($true, $false)
    foreach ($rule in @($acl.Access)) { [void] $acl.RemoveAccessRule($rule) }
    $acl.AddAccessRule((New-Object System.Security.AccessControl.FileSystemAccessRule(
        $user, 'FullControl', 'ContainerInherit,ObjectInherit', 'None', 'Allow')))
    Set-Acl -LiteralPath $full -AclObject $acl
    $check = Get-Acl -LiteralPath $full
    $others = @($check.Access | Where-Object { $_.IdentityReference.Translate([System.Security.Principal.SecurityIdentifier]).Value -ne $user.Value })
    if (-not $check.AreAccessRulesProtected -or $others.Count -gt 0) { throw 'Could not restrict the temporary directory to the current user.' }
    [System.IO.File]::WriteAllText((Join-Path $full $OwnerMarkerName), $user.Value)
    return (Get-Item -LiteralPath $full).FullName
}

# ---------------------------------------------------------------- generation

# Runs generate.sh, then deletes, inside the container, everything Kubernetes
# does not need: the master directory and the other consumers' directories.
function Get-GeneratorShellCommand {
    $keep = ($KubernetesConsumers | ForEach-Object { "! -name $_" }) -join ' '
    return "tr -d '\r' < /scripts/generate.sh > /tmp/generate.sh && sh /tmp/generate.sh > /dev/null && rm -f /tmp/generate.sh && find /secrets -mindepth 1 -maxdepth 1 $keep -exec rm -rf {} + && test ! -e /secrets/.master"
}

function Get-GeneratorCreateArguments([string] $ContainerName) {
    return @(
        'create', '--name', $ContainerName,
        '--pull', 'never',
        '--network', 'none',
        '--user', '0:0',
        '--label', $ContainerLabel,
        '--env', 'GEMINI_API_KEY',
        '--mount', "type=bind,source=$GeneratorScripts,target=/scripts,readonly",
        '--entrypoint', 'sh',
        $GeneratorImage, '-c', (Get-GeneratorShellCommand)
    )
}

# Copies ONE consumer's files out of the container; returns the staged directory.
function Copy-ConsumerFiles([string] $ContainerName, [string] $WorkDirectory, [string] $Consumer) {
    if ($KubernetesConsumers -notcontains $Consumer) { throw "Unknown consumer '$Consumer'." }
    $destination = Join-Path $WorkDirectory $Consumer
    Invoke-Docker @('cp', "$($ContainerName):/secrets/$Consumer", $destination) "Copying the $Consumer files" | Out-Null
    return (Get-Item -LiteralPath $destination).FullName
}

# Deletes one consumer's staged plaintext files as soon as its Secret exists.
function Remove-StagedFiles([string] $Path, [string] $WorkDirectory) {
    $parent = (Get-Item -LiteralPath $WorkDirectory).FullName.TrimEnd('\') + '\'
    if (-not $Path.StartsWith($parent, [StringComparison]::OrdinalIgnoreCase)) { throw 'Refusing to delete outside the temporary directory.' }
    Remove-Item -LiteralPath $Path -Recurse -Force
    if (Test-Path -LiteralPath $Path) { throw "Could not delete the staged files at $Path." }
}

# ---------------------------------------------------------------- Secrets

function Get-SecretFileArguments([string] $Consumer, [string] $WorkDirectory) {
    $directory = (Get-Item -LiteralPath (Join-Path $WorkDirectory $Consumer)).FullName
    $files = @(Get-ChildItem -LiteralPath $directory -Recurse -File | Sort-Object FullName)
    if ($files.Count -eq 0) { throw "generate.sh produced no files for $Consumer." }
    $arguments = New-Object System.Collections.Generic.List[string]
    foreach ($file in $files) {
        if (-not $file.FullName.StartsWith($directory + '\', [StringComparison]::OrdinalIgnoreCase)) { throw "Unexpected file location for $Consumer." }
        $relative = $file.FullName.Substring($directory.Length + 1).Replace('\', '/')
        if ($relative.Contains('__')) { throw "Generated file name '$relative' for $Consumer contains '__' and cannot be encoded as a Secret key." }
        $key = $relative.Replace('/', '__')
        if ($key -notmatch '^[-._a-zA-Z0-9]+$' -or $key.Length -gt 253) { throw "Generated file name '$relative' for $Consumer is not a valid Secret key." }
        $arguments.Add("--from-file=$key=$($file.FullName)")
    }
    return , $arguments
}

# Creates the Secret and returns the UID the API server gave it.
function New-ConsumerSecret([string] $Consumer, [string] $WorkDirectory) {
    $fileArguments = Get-SecretFileArguments $Consumer $WorkDirectory
    $uid = Invoke-Kubectl (@('-n', $Namespace, 'create', 'secret', 'generic', (Get-SecretName $Consumer)) + $fileArguments + @('-o', 'jsonpath={.metadata.uid}')) "Creating Secret $(Get-SecretName $Consumer)"
    if ($uid -notmatch '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$') { throw "No UID returned for Secret $(Get-SecretName $Consumer)." }
    return $uid
}

function Set-SecretLabels([string] $Name, [string] $RunId) {
    Invoke-Kubectl @('-n', $Namespace, 'label', 'secret', $Name, 'app.kubernetes.io/part-of=talent-hiring', "talent-hiring.io/created-by-run=$RunId") "Labelling Secret $Name" | Out-Null
}

# Automatic rollback deletion is disabled: kubectl delete CLI does not support
# server-side UID preconditions (DeleteOptions.preconditions.uid), and raw API
# calls stream the deleted Secret's data to stdout. Unconditional name-based
# deletion is refused to prevent accidental deletion of replacement objects.
function Remove-OwnedSecret([string] $Name, [string] $ExpectedUid) {
    if ($ExpectedUid -notmatch '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$') {
        throw "Invalid or missing expected UID for Secret $Name; cannot delete without a valid UID precondition."
    }
    throw "Automatic rollback deletion of Secret $Name is disabled: kubectl delete lacks server-side UID precondition support (DeleteOptions.preconditions.uid); deletion aborted to prevent replacement races. Secret must be removed manually."
}

function Write-Plan {
    Write-Host "Kubernetes: context $KubeContextName only (HTTPS API server on a loopback IP literal, Docker Desktop nodes, confirmed kube-system UID)"
    Write-Host "Docker: context $DockerContextName only ($DockerEndpoint); DOCKER_HOST must be unset"
    Write-Host "Namespace (must already exist, Pod Security restricted): $Namespace"
    Write-Host "Generator: $GeneratorScripts\generate.sh in an image pinned by digest, present locally, no volumes declared; no network; scripts mounted read-only"
    Write-Host 'Secrets to create (none may exist yet), one consumer staged at a time:'
    foreach ($consumer in $KubernetesConsumers) { Write-Host "  $(Get-SecretName $consumer)" }
}

# ---------------------------------------------------------------- main

if (-not $CreateSecrets) {
    Write-Host 'DRY RUN: nothing is generated, no container is started, neither Docker nor Kubernetes is contacted.'
    Write-Plan
    Write-Host ''
    Write-Host 'Next: -CreateSecrets -GeneratorImage <name>@sha256:<digest> (read-only checks, prints the cluster identity).'
    exit 0
}
if (-not $GeneratorImage) {
    Write-Host 'ERROR: -GeneratorImage <name>@sha256:<digest> is required with -CreateSecrets.'
    exit 1
}

$runId = [guid]::NewGuid().ToString('N')
$containerName = $ResourcePrefix + $runId.Substring(0, 12)
$lock = $null
$workDirectory = $null
$generationStarted = $false
$createdSecrets = New-Object System.Collections.Generic.List[object]
$succeeded = $false
$exitCode = 1

try {
    Write-Plan
    Write-Host ''
    Assert-Prerequisites
    $lock = Enter-RunLock
    Assert-LocalDocker
    Assert-GeneratorImage
    $identity = Get-ClusterIdentity
    Write-Host "Cluster: server $($identity.Server); nodes $($identity.Nodes -join ', '); kube-system UID $($identity.Uid)"

    if (-not $ConfirmClusterUid) {
        Write-Host ''
        Write-Host 'Read-only checks passed; nothing was changed. If this is your local Docker Desktop cluster, re-run with:'
        Write-Host "  -ConfirmClusterUid $($identity.Uid)"
        $succeeded = $true
        $exitCode = 2
    } elseif ($ConfirmClusterUid -ne $identity.Uid) {
        throw 'The confirmed cluster UID does not match this cluster; nothing was changed.'
    } else {
        Assert-TargetNamespace
        Assert-NoExistingSecrets
        Remove-Leftovers
        $workDirectory = New-PrivateTemporaryDirectory $runId

        $generationStarted = $true
        Invoke-Docker (Get-GeneratorCreateArguments $containerName) 'Creating the generator container' | Out-Null
        Write-Host 'Generating keys, secrets and passwords (values are never shown)...'
        Invoke-Docker @('start', '--attach', $containerName) 'Running generate.sh' | Out-Null

        # One consumer at a time: its plaintext files exist on this disk only
        # until its Secret has been created.
        foreach ($consumer in $KubernetesConsumers) {
            $secretName = Get-SecretName $consumer
            $staged = Copy-ConsumerFiles $containerName $workDirectory $consumer
            $uid = New-ConsumerSecret $consumer $workDirectory
            $createdSecrets.Add([pscustomobject]@{ Name = $secretName; Uid = $uid })
            Remove-StagedFiles $staged $workDirectory
            Set-SecretLabels $secretName $runId
            Write-Host "Created $secretName."
        }
        Invoke-Docker @('rm', '--force', $containerName) 'Removing the generator container' | Out-Null
        $generationStarted = $false

        Write-Host ''
        Write-Host "Done: $($createdSecrets.Count) Secrets created in namespace $Namespace (context $KubeContextName)."
        $succeeded = $true
        $exitCode = 0
    }
} catch {
    Write-Host "ERROR: $($_.Exception.Message)"
} finally {
    # Order: plaintext on this disk first, then the container (which still
    # holds the consumers' files inside Docker Desktop's VM), then the rollback,
    # whose kubectl calls may be slow, and finally the lock. Each step is
    # independently attempted so a failure in an earlier cleanup action does
    # not prevent the remaining essential cleanup steps from executing.
    try {
        if ($null -ne $workDirectory -and (Test-Path -LiteralPath $workDirectory)) {
            Remove-Item -LiteralPath $workDirectory -Recurse -Force -ErrorAction SilentlyContinue
            if (Test-Path -LiteralPath $workDirectory) {
                Write-Host "WARNING: could not delete temporary directory $workDirectory; it is removed by the next run, or delete it manually."
                $exitCode = 1
            }
        }
    } catch {
        Write-Host "WARNING: could not delete temporary directory $workDirectory; $($_.Exception.Message)"
        $exitCode = 1
    }

    try {
        if ($generationStarted) {
            Invoke-Docker @('rm', '--force', $containerName) 'Removing the generator container' | Out-Null
        }
    } catch {
        Write-Host "WARNING: could not remove container $containerName; $($_.Exception.Message)"
        $exitCode = 1
    }

    try {
        if (-not $succeeded -and $createdSecrets.Count -gt 0) {
            Write-Host 'Removing the Secrets this run created...'
            $rollbackFailures = New-Object System.Collections.Generic.List[string]
            foreach ($created in $createdSecrets) {
                try {
                    Remove-OwnedSecret $created.Name $created.Uid
                } catch {
                    $rollbackFailures.Add($created.Name)
                    $exitCode = 1
                    Write-Host "WARNING: could not remove Secret $($created.Name); $($_.Exception.Message)"
                }
            }
        }
    } catch {
        $exitCode = 1
        Write-Host "WARNING: could not remove Secret; $($_.Exception.Message)"
    }

    try {
        if ($null -ne $lock) {
            $lock.Dispose()
            $lockPath = Get-LockPath
            if (Test-Path -LiteralPath $lockPath) {
                Remove-Item -LiteralPath $lockPath -Force -ErrorAction SilentlyContinue
            }
            if (Test-Path -LiteralPath $lockPath) {
                Write-Host "WARNING: could not delete lock file $lockPath; it must be removed manually."
                $exitCode = 1
            }
        }
    } catch {
        Write-Host "WARNING: could not release lock; $($_.Exception.Message)"
        $exitCode = 1
    }
}

exit $exitCode
