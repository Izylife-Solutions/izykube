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

**A live, read-only relationship diagram of your Kubernetes namespaces.**

Install IzyKube into a namespace and open its dashboard: every object of a namespace is drawn
with its kind icon and linked to the objects it relates to, with live health and activity
indicators. It never changes anything in the cluster.

![IzyKube](docs/demo.png)

## What you see

- **Namespace grid** (cluster scope): every namespace with its health, ready pods, failing pods,
  workloads and age, refreshed every 10 s. Click a row to open its diagram; "Namespaces" goes back.
- **Objects**: Deployments, StatefulSets, DaemonSets, Jobs, CronJobs, Pods, containers (main, init,
  sidecar), Services, Ingresses, Istio VirtualServices, ConfigMaps, Secrets, PVCs, ServiceAccounts,
  Roles, RoleBindings, HPAs, PodDisruptionBudgets and NetworkPolicies.
- **Relationships**: Service → workload, workload → ConfigMap / Secret / volume, workload → Service
  it calls (e.g. a database URL in its env or Secret), ServiceAccount bindings, RBAC, policies, and
  controller ownership (CronJob → Job).
- **Health**: each block shows its status (`2/3 ready`, `Bound`, `CrashLoopBackOff`…); objects that
  need attention get a warning badge and are counted in the toolbar.
- **Activity**: a spinning indicator marks objects that are changing right now (a rollout, pods
  starting or terminating, a running Job); the view refreshes every 10 s, every 3 s while something
  is in progress.
- **Block details**: click a block to see its pods (status, readiness, restarts, node, age) and open
  - **YAML**: the manifest, read-only (Secret values redacted);
  - **Describe**: a `kubectl describe`-style view with conditions, containers and recent events
    (Secret keys and sizes only, never values);
  - **Logs**: the last 100–5000 lines of a container, with pod and container selection and the
    previous instance after a restart.
- Filter, search, zoom, drag blocks around (remembered in the browser), minimap and legend.

## Deploy into a namespace

Requirements: Docker, kubectl, and a cluster context (default: context `k3s` in `~/.kube/config`).

~~~bash
make deploy NS=my-namespace      # build the image, load it into k3s, install IzyKube in my-namespace
make dashboard NS=my-namespace   # port-forward http://localhost:8090 and open the browser (Ctrl+C to stop)
make undeploy NS=my-namespace    # remove IzyKube from my-namespace (nothing else is touched)
make status NS=my-namespace      # IzyKube's own pod and service
~~~

### Two scopes

- `SCOPE=namespace` (default): IzyKube diagrams only the namespace it is installed in.
- `SCOPE=cluster`: IzyKube lives in its own namespace and the dashboard opens on the grid of all
  the namespaces of the cluster; selecting one shows its diagram.

~~~bash
kubectl create namespace izykube
make deploy NS=izykube SCOPE=cluster   # adds the read-only ClusterRole izykube-viewer-izykube
make dashboard NS=izykube
~~~

In cluster scope IzyKube can read every namespace, Secrets included (values stay on the server).
Keep the dashboard behind `kubectl port-forward`, or put authentication in front of it, before
exposing it. Switching back with `make deploy NS=izykube` (namespace scope) removes the ClusterRole.

The namespace must already exist. `make deploy` installs, in that namespace only:
a ServiceAccount, a **Role** with `get`/`list`/`watch` on the objects above (no cluster-wide
permissions), its RoleBinding, the Deployment and a ClusterIP Service ([deploy/izykube.yaml](deploy/izykube.yaml)).
With `SCOPE=cluster` it also installs a ClusterRole and ClusterRoleBinding with the same read-only
rules plus `namespaces` ([deploy/izykube-cluster.yaml](deploy/izykube-cluster.yaml)).
The UI has no login, so it is not exposed outside the cluster: `make dashboard` reaches it through
`kubectl port-forward`.

Secrets are read because their values are scanned for references to other Services (to draw
"uses" links); values are never sent to the browser. `pods/log`, `events` and `endpoints` are read
for the Logs and Describe views.

Options: `KUBE_CONTEXT` / `KUBECONFIG` to target another cluster, `PORT` for the local port,
`OPEN=0` to not open the browser, `IMAGE` for the image name. With `LOAD=k3s` (default) the image
is built locally and imported into the k3s containerd (`sudo`); with `LOAD=none` the cluster pulls
`IMAGE` from a registry.

## Development

~~~bash
make test                                   # backend (JUnit) and frontend (Karma, headless Chrome) unit tests
./mvnw -B -ntp package                      # jar with the Angular app inside
npm -C frontend install --legacy-peer-deps
npm -C frontend start                       # Angular dev server on http://localhost:4200, API proxied to :8090
~~~

To run the backend outside the cluster, point it at a kubeconfig and a namespace:
`IZYKUBE_NAMESPACE=my-namespace KUBECONFIG=~/.kube/config java -jar backend/target/*.jar`
(in the cluster the namespace is the one IzyKube runs in). Add `IZYKUBE_SCOPE=cluster` to browse
every namespace your kubeconfig can read.

## Repository layout

- `backend/` — Spring Boot API: reads the namespace and builds the diagram (`services/topology`)
- `frontend/` — Angular dashboard
- `deploy/izykube.yaml` — install manifest used by `make deploy`
- `deploy/izykube-cluster.yaml` — read-only ClusterRole added by `make deploy SCOPE=cluster`
- `docs/` — GitHub Pages product site
- `.github/workflows/` — CI and release pipelines

## License

IzyKube is distributed under the GNU Affero General Public License v3.0 or later. See [LICENSE.md](LICENSE.md).
