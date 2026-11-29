# Jenkins – Kubernetes Manifests

Generated for a private registry at **192.168.1.7**, using the `mini-sc` StorageClass
(same as the registry PV in `minikube-sc.yaml`).

```
k8s-new/jenkins/
├── 00-namespace.yaml          # namespace: jenkins
├── 01-pv-pvc.yaml             # PV (100 Gi, hostPath /container) + PVC
├── 02-rbac.yaml               # ServiceAccount + Role + RoleBinding (Kubernetes plugin)
├── 03-registry-secret.yaml    # docker-registry pull secret for 192.168.1.7
├── 04-configmap-casc.yaml     # JCasC config: Kubernetes cloud + agent pod template
├── 05-deployment.yaml         # Jenkins controller: image 192.168.1.7:5000/jenkins:2.580.3
├── 06-service.yaml            # ClusterIP (agent tunnel) + NodePort :30880 (browser)
└── 07-agent-podtemplate.yaml  # Reference pod shape + Jenkinsfile usage examples
```

## Architecture

```
┌─────────────────────────────────────────────────────────────┐
│  Node: /container  (hostPath, 100 Gi, StorageClass mini-sc) │
│           │                                                   │
│           ▼                                                   │
│  PV: jenkins-pv ──► PVC: jenkins-pvc                         │
│                           │                                   │
│                           ▼                                   │
│  Pod: jenkins (controller)                                    │
│    image:  192.168.1.7:5000/jenkins:2.580.3                        │
│    mounts: /var/jenkins_home  ◄── PVC                         │
│            /var/jenkins_home/casc_configs ◄── JCasC ConfigMap │
│                                                               │
│  Service: jenkins       (ClusterIP :8080 / :50000)           │
│  Service: jenkins-ui    (NodePort  :30880)                    │
│                                                               │
│  Kubernetes plugin (JCasC) spins up per-build agent pods:    │
│                                                               │
│  Pod: jenkins-agent-<id>                                      │
│    containers:                                                │
│      jnlp   192.168.1.7:5000/jenkins/inbound-agent:latest         │
│      docker 192.168.1.7:5000/library/docker:dind  (DinD sidecar)  │
└─────────────────────────────────────────────────────────────┘
```

## Quick start

```bash
# NOTE: Registry at 192.168.1.7:5000 is unauthenticated (plain registry:2).
# No pull secret is needed. Skip step 1 and do NOT apply 03-registry-secret.yaml.
#
# REQUIRED BEFORE APPLYING: allow the insecure HTTP registry on each node.
# For containerd – add to /etc/containerd/config.toml on every node:
#   [plugins."io.containerd.grpc.v1.cri".registry.mirrors."192.168.1.7:5000"]
#     endpoint = ["http://192.168.1.7:5000"]
# Then: sudo systemctl restart containerd
#
# For Minikube: minikube start --insecure-registry="192.168.1.7:5000"

# Apply all manifests in order (skip 03-registry-secret.yaml)
kubectl apply -f k8s-new/jenkins/00-namespace.yaml
kubectl apply -f k8s-new/jenkins/01-pv-pvc.yaml
kubectl apply -f k8s-new/jenkins/02-rbac.yaml
kubectl apply -f k8s-new/jenkins/04-configmap-casc.yaml
kubectl apply -f k8s-new/jenkins/05-deployment.yaml
kubectl apply -f k8s-new/jenkins/06-service.yaml

# 3. Verify
kubectl -n jenkins get pods,pv,pvc,svc -l app.kubernetes.io/name=jenkins

# 4. Open Jenkins in browser
#    http://<node-ip>:30880
```

## Agent pod usage in Jenkinsfile

```groovy
// Label declared in JCasC (04-configmap-casc.yaml)
pipeline {
  agent { label 'k8s-agent' }
  stages {
    stage('Build & Push') {
      steps {
        container('docker') {
          sh 'docker build -t 192.168.1.7:5000/myapp:${BUILD_NUMBER} .'
          sh 'docker push 192.168.1.7:5000/myapp:${BUILD_NUMBER}'
        }
      }
    }
  }
}
```

## Notes

- **StorageClass**: uses `mini-sc` (no-provisioner, `Retain`) matching `minikube-sc.yaml`.
- **hostPath `/container`**: the directory must exist on the node before applying. Create it with `mkdir -p /container` on the node if needed.
- **JCasC**: the Kubernetes plugin reads `04-configmap-casc.yaml` on startup and whenever the ConfigMap is updated (no Jenkins restart needed if the auto-reload plugin is installed).
- **DinD sidecar**: the `docker` container is privileged. For a rootless alternative, swap it for `kaniko` or `buildah`.
- **NodePort :30880** is for development only. Add an `Ingress` resource for production.
- **`07-agent-podtemplate.yaml`** is a reference document only — not applied by `kubectl`. It shows the agent pod shape and Jenkinsfile examples.

