<!--
  IzyKube
  Copyright (c) 2026-present Izylife Solutions s.r.l.
  Author: Giuseppe Cassata

  This program is free software: you can redistribute it and/or modify
  it under the terms of the GNU Affero General Public License as published
  by the Free Software Foundation, either version 3 of the License,
  or (at your option) any later version.

  This program is distributed in the hope that it will be useful,
  but WITHOUT ANY WARRANTY; without even the implied warranty of
  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
  GNU Affero General Public License for more details.

  You should have received a copy of the GNU Affero General Public License
  along with this program. If not, see <https://www.gnu.org/licenses/>.
-->

# IzyKube

**A live diagram of your Kubernetes cluster, namespace by namespace, with k9s-style actions on every block.**

IzyKube runs in its own namespace and opens on a dashboard with the health of every namespace.
Pick one and every object in it is drawn with its kind icon, linked to the objects it relates to,
with live health and activity. Click a block to read its YAML, describe it, follow its logs,
open a shell, scale it, restart it or delete it.

![IzyKube](docs/demo.png)

## Install

The image is published on Docker Hub as `gcassata/izykube` (`latest` follows `main`). One manifest
installs everything:

~~~bash
kubectl apply -f https://raw.githubusercontent.com/Izylife-Solutions/izykube/main/deploy/izykube.yaml
kubectl -n izykube rollout status deployment/izykube
kubectl -n izykube port-forward service/izykube 8090:80
~~~

Then open <http://localhost:8090>. The **Help** page of the dashboard repeats these steps.

It creates the namespace `izykube` (ServiceAccount, Deployment, ClusterIP Service) and the
ClusterRole and ClusterRoleBinding `izykube` ([deploy/izykube.yaml](deploy/izykube.yaml)):

- **read** in every namespace: the objects the diagram draws, events, endpoints and `pods/log`.
  Secret values are read on the server to draw "uses" links and are never sent to the browser.
- **actions**: `patch` on Deployments, StatefulSets and DaemonSets (scale, rollout restart),
  `delete` on the objects shown, `create` on `pods/exec` (shell).

> **There is no login yet.** Anyone who can reach the dashboard can delete objects and open a shell
> in any container of the cluster. Do not expose it with an Ingress or a LoadBalancer: use
> `kubectl port-forward`. Actions also require a custom header that browsers only send from the
> dashboard's own origin, so another web page cannot trigger them through your port-forward.

Uninstall: `kubectl delete -f https://raw.githubusercontent.com/Izylife-Solutions/izykube/main/deploy/izykube.yaml`
(removes the namespace `izykube` and the ClusterRole; nothing else is touched).

From a clone, with a local k3s: `make deploy` builds the image and imports it into k3s,
`make dashboard` opens the port-forward, `make undeploy` removes it. `LOAD=none` uses the published
image; `KUBE_CONTEXT` / `KUBECONFIG` target another cluster, `PORT` sets the local port.

## What you see

- **Dashboard**: a donut with all the pods of the cluster (ready, not ready, failing) and one donut
  widget per namespace, problems first. Click a widget to open its diagram. The `izykube`
  namespace itself is not listed.
- **Namespaces**: the same namespaces as a table (health, ready pods, workloads, age).
- **Diagram**: Deployments, StatefulSets, DaemonSets, Jobs, CronJobs, Pods, containers (main, init,
  sidecar), Services, Ingresses, Istio VirtualServices, ConfigMaps, Secrets, PVCs, ServiceAccounts,
  Roles, RoleBindings, HPAs, PodDisruptionBudgets and NetworkPolicies, linked by their
  relationships (Service → workload, workload → ConfigMap / Secret / volume, workload → Service it
  calls, ServiceAccount bindings, RBAC, policies, CronJob → Job). Each block shows its status;
  blocks that need attention get a warning badge, blocks that are changing get a spinner. The view
  refreshes every 10 s, every 3 s while something is in progress.

## Block actions

Click a block to see its pods and its actions. With the panel open, the keys work like in k9s:

| Key | Action |
|---|---|
| `y` | YAML of the object (Secret values redacted) |
| `d` | Describe, `kubectl describe`-style, with conditions, containers and recent events |
| `l` | Logs: last 100–5000 lines, **follow** as they are written, previous instance, pick pod and container |
| `s` | **Shell** in a container (pods, containers, workloads) — or **Scale** on Deployments and StatefulSets |
| `r` | Rollout restart (Deployments, StatefulSets, DaemonSets) |
| `Ctrl+D` | Delete the object; on a pod, kill it (its controller creates a new one) |

Each pod in the panel also has its own Logs, Shell and Kill buttons. Scale, restart and delete ask
for confirmation.

## Development

~~~bash
make test                                   # backend (JUnit) and frontend (Karma, headless Chrome) unit tests
./mvnw -B -ntp package                      # jar with the Angular app inside
npm -C frontend install --legacy-peer-deps
npm -C frontend start                       # Angular dev server on http://localhost:4200, API proxied to :8090
~~~

To run the backend outside the cluster with your kubeconfig:
`KUBECONFIG=~/.kube/config java -jar backend/target/*.jar` (the namespace hidden from the dashboard is
`izykube`, or `IZYKUBE_NAMESPACE`).

## Repository layout

- `backend/` — Spring Boot API: reads the cluster and builds the diagram (`services/topology`),
  describe, logs, actions (`WorkloadActionsService`) and the shell WebSocket (`web/ws`)
- `frontend/` — Angular dashboard
- `deploy/izykube.yaml` — install manifest (namespace, ClusterRole, Deployment, Service)
- `docs/` — GitHub Pages product site
- `.github/workflows/` — CI (tests, image push to Docker Hub) and release pipelines

## License

IzyKube is distributed under the GNU Affero General Public License v3.0 or later. See [LICENSE.md](LICENSE.md).
