#!/bin/bash
# ── Node bootstrap script ─────────────────────────────────────────────────────
#
# Drop this script into your node provisioning pipeline so every new node
# arrives registry-ready.  Works with:
#   • cloud-init (Ubuntu / Debian / RHEL userdata)
#   • Terraform provisioner "remote-exec"
#   • Packer image baking
#   • Manual one-liner: curl <url>/bootstrap-node.sh | sudo bash
#
# USAGE IN CLOUD-INIT (place in userdata / cloud-config write_files):
#
#   #cloud-config
#   write_files:
#     - path: /usr/local/bin/bootstrap-node.sh
#       permissions: '0755'
#       content: |
#         <contents of this file>
#   runcmd:
#     - /usr/local/bin/bootstrap-node.sh
#
set -euo pipefail

REGISTRY="10.10.9.212:5000"
CERTS_DIR="/etc/containerd/certs.d/${REGISTRY}"

echo "==> [bootstrap] Configuring containerd mirror for ${REGISTRY}"

# ── 1. Write modern certs.d config (containerd >= 1.5) ───────────────────────
mkdir -p "${CERTS_DIR}"
cat > "${CERTS_DIR}/hosts.toml" << EOF
# Managed by bootstrap-node.sh – do not edit by hand.
server = "http://${REGISTRY}"

[host."http://${REGISTRY}"]
  capabilities = ["pull", "resolve", "push"]
  skip_verify   = true
EOF
echo "==> Written ${CERTS_DIR}/hosts.toml"

# ── 2. Patch legacy config.toml if present (containerd < 1.5) ────────────────
CONFIG="/etc/containerd/config.toml"
MARKER="# insecure-registry: ${REGISTRY}"

if [ -f "${CONFIG}" ] && ! grep -q "${MARKER}" "${CONFIG}"; then
  cat >> "${CONFIG}" << EOF

${MARKER}
[plugins."io.containerd.grpc.v1.cri".registry.mirrors."${REGISTRY}"]
  endpoint = ["http://${REGISTRY}"]
EOF
  echo "==> Patched ${CONFIG}"
fi

# ── 3. Restart containerd ─────────────────────────────────────────────────────
if command -v systemctl &> /dev/null; then
  systemctl restart containerd
  systemctl enable containerd
  echo "==> containerd restarted and enabled"
else
  echo "WARN: systemctl not found – restart containerd manually"
fi

echo "==> [bootstrap] Done. Node is ready to pull from http://${REGISTRY}"

