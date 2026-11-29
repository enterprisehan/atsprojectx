# Frontend – Kubernetes Manifests (Nginx)

Built from [`frontend/Dockerfile`](../../frontend/Dockerfile) (`node:20-alpine` build → `nginx:1.27-alpine` runtime) and pushed to the local registry at `192.168.1.7:5000`.

```
k8s-new/frontend/
├── 00-namespace.yaml         # Namespace: projectx
├── 01-configmap-nginx.yaml   # ConfigMap: nginx default.conf (SPA + /api/ proxy)
├── 02-deployment.yaml        # Deployment: 192.168.1.7:5000/frontend:latest (port 80)
├── 03-service.yaml           # Service (ClusterIP): internal access on port 80
└── 04-service-nodeport.yaml  # Service (NodePort): optional dev access on port 30080
```

## 1. Build & Push the Image

```bash
docker build -t 192.168.1.7:5000/frontend:latest ./frontend
docker push 192.168.1.7:5000/frontend:latest
```

## 2. Deploy to Kubernetes

```bash
kubectl apply -f k8s-new/frontend/
kubectl -n projectx get pods,svc -l app.kubernetes.io/name=frontend
```

Access in browser: `http://192.168.1.7:30080` (or `minikube service frontend-nodeport -n projectx --url`).

## Notes

- **API Proxy**: [`01-configmap-nginx.yaml`](./01-configmap-nginx.yaml) overrides `/etc/nginx/conf.d/default.conf` so `/api/` proxies to `http://api-gateway:8080` inside the `projectx` namespace. Update `proxy_pass` there if your backend service name/port differs.

