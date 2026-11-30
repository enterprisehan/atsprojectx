# Node Registry Configuration

Permanent solution for configuring every Kubernetes node (current and future)
to pull from the insecure HTTP registry at **10.10.9.212:5000**.

```
k8s-new/node-config/
├── 01-registry-config-daemonset.yaml   ← PRIMARY: Kubernetes DaemonSet (auto, recommended)
├── 02-configure-registry.ansible.yml   ← BACKUP: Ansible playbook for provisioning
├── 03-bootstrap-node.sh                ← BACKUP: Shell script for cloud-init / Terraform
└── README.md
```

---

## Option 1 – Kubernetes DaemonSet (recommended)

**Why this is the best permanent solution:**

| Problem | How DaemonSet solves it |
|---|---|
| New node joins → you forget to configure it | DaemonSet pod schedules automatically on the new node |
| Node reboots and config is lost | Pod re-runs and rewrites the config |
| Config needs to change (new registry IP) | Update the DaemonSet; it rolls out to all nodes |
| You SSH into nodes manually | You don't need to — ever |

### Apply once, works forever

```bash
kubectl apply -f k8s-new/node-config/01-registry-config-daemonset.yaml

# Verify: one pod per node, all Running
kubectl -n kube-system get pods -l app=registry-node-config -o wide

# Inspect logs on a specific node
kubectl -n kube-system logs -l app=registry-node-config --tail=30
```

### What it does on each node

```
initContainer: configure-registry
  → mkdir -p /etc/containerd/certs.d/10.10.9.212:5000/
  → write hosts.toml  (containerd >= 1.5)
  → patch config.toml (containerd < 1.5, if present)

initContainer: restart-containerd
  → nsenter --target 1 ... systemctl restart containerd

container: done
  → sleep infinity   (keeps pod Running so you can inspect logs)
```

### Updating the registry config

Change the registry address or add another registry:

```bash
# Edit the DaemonSet (bump the config-version annotation to force a re-run)
kubectl -n kube-system edit daemonset registry-node-config

# Or apply the updated file
kubectl apply -f k8s-new/node-config/01-registry-config-daemonset.yaml
```

---

## Option 2 – Ansible playbook

Use this when nodes are provisioned with Ansible (bare-metal, on-prem VMs).

```bash
# All nodes
ansible-playbook -i inventory.ini k8s-new/node-config/02-configure-registry.ansible.yml

# New node only (run after kubeadm join)
ansible-playbook -i inventory.ini k8s-new/node-config/02-configure-registry.ansible.yml \
  --limit new-node-hostname
```

Combine with your existing node-provisioning playbook so it runs automatically:

```yaml
# In your main site.yml
- import_playbook: k8s-new/node-config/02-configure-registry.ansible.yml
```

---

## Option 3 – cloud-init / Terraform / Packer (bake into the node image)

Baking the config into the base image is the most robust option for cloud nodes —
the registry is configured before Kubernetes even starts.

```yaml
# cloud-config userdata snippet
write_files:
  - path: /usr/local/bin/bootstrap-node.sh
    permissions: '0755'
    content: |
      # paste contents of 03-bootstrap-node.sh here

runcmd:
  - /usr/local/bin/bootstrap-node.sh
```

For Terraform `remote-exec`:

```hcl
provisioner "remote-exec" {
  script = "${path.module}/k8s-new/node-config/03-bootstrap-node.sh"
}
```

---

## What gets written to the node

### `/etc/containerd/certs.d/10.10.9.212:5000/hosts.toml`
*(containerd >= 1.5, Kubernetes >= 1.24 — preferred)*

```toml
server = "http://10.10.9.212:5000"

[host."http://10.10.9.212:5000"]
  capabilities = ["pull", "resolve", "push"]
  skip_verify   = true
```

### `/etc/containerd/config.toml` patch
*(containerd < 1.5 — applied only if config.toml exists)*

```toml
[plugins."io.containerd.grpc.v1.cri".registry.mirrors."10.10.9.212:5000"]
  endpoint = ["http://10.10.9.212:5000"]
```

---

## Verify on a node

```bash
# Check the written config
cat /etc/containerd/certs.d/10.10.9.212:5000/hosts.toml

# Pull a test image directly
crictl pull 10.10.9.212:5000/library/alpine:latest

# Or with docker (if docker runtime)
docker pull 10.10.9.212:5000/library/alpine:latest
```

