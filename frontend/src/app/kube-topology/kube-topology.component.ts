/*
 * IzyKube
 * Copyright (c) 2026-present Izylife Solutions s.r.l.
 * Author: Giuseppe Cassata
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License,
 * or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

import { ChangeDetectorRef, Component, NgZone, OnDestroy, OnInit } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { ConfirmationService } from 'primeng/api';
import { Subscription } from 'rxjs';
import { DiagramAction, DiagramFilters } from '../diagram/diagram.component';
import { Topology, TopologyNode, parseNodeId } from '../model/topology';
import { KubeExplorerService } from '../services/kube-explorer.service';
import { NotificationService } from '../services/notification.service';

const LAST_NAMESPACE_KEY = 'izykube:namespace';
const FILTERS_KEY = 'izykube:filters';
const REFRESH_MS = 10000;
const FAST_REFRESH_MS = 3000;
const RESTART_TIMEOUT_MS = 180000;
const RESTART_MIN_MS = 6000;

/**
 * Live diagram of one namespace of the connected cluster, refreshed periodically.
 */
@Component({
  selector: 'app-kube-topology',
  templateUrl: './kube-topology.component.html',
  styleUrls: ['./kube-topology.component.scss']
})
export class KubeTopologyComponent implements OnInit, OnDestroy {
  namespace: string | null = null;
  topology: Topology | null = null;
  loading = false;
  loadError: string | null = null;
  refreshedAt: Date | null = null;
  autoRefresh = true;
  readOnly = true;
  filterText = '';
  filters: DiagramFilters = { containers: true, configuration: true, rbac: true, policies: true };
  restarting = new Set<string>();

  yamlDialog: { visible: boolean; kind: string | null; name: string | null } = { visible: false, kind: null, name: null };
  shellDialog: { visible: boolean; pod: string | null; container: string | null } = { visible: false, pod: null, container: null };
  logsDialog: { visible: boolean; pod: string | null; container: string | null } = { visible: false, pod: null, container: null };

  private readonly restartStartedAt = new Map<string, number>();
  private subscriptions = new Subscription();
  private loadSubscription?: Subscription;
  private refreshTimer?: ReturnType<typeof setTimeout>;

  constructor(
    private route: ActivatedRoute,
    private router: Router,
    private kube: KubeExplorerService,
    private notifications: NotificationService,
    private confirmation: ConfirmationService,
    private zone: NgZone,
    private cdr: ChangeDetectorRef
  ) {
    this.filters = this.restoreFilters();
  }

  ngOnInit(): void {
    this.subscriptions.add(this.kube.getCapabilities().subscribe({
      next: capabilities => this.readOnly = capabilities.readOnly,
      error: () => this.readOnly = true
    }));
    this.subscriptions.add(this.route.paramMap.subscribe(params => {
      const namespace = params.get('namespace');
      if (namespace) {
        this.openNamespace(namespace);
      } else {
        this.redirectToDefaultNamespace();
      }
    }));
  }

  ngOnDestroy(): void {
    this.subscriptions.unsubscribe();
    this.loadSubscription?.unsubscribe();
    clearTimeout(this.refreshTimer);
  }

  get nodeCount(): number {
    return this.topology?.nodes.filter(node => node.kind !== 'container').length ?? 0;
  }

  get unhealthyNodes(): TopologyNode[] {
    return this.topology?.nodes.filter(node => !node.healthy) ?? [];
  }

  get unhealthySummary(): string {
    return this.unhealthyNodes.slice(0, 12)
      .map(node => `${node.kind} ${node.name}: ${node.reason || node.status}`)
      .join('\n');
  }

  get warningsSummary(): string {
    return (this.topology?.warnings ?? []).join('\n');
  }

  // ------------------------------------------------------------------ loading

  refresh(): void {
    if (!this.namespace) {
      return;
    }
    const namespace = this.namespace;
    clearTimeout(this.refreshTimer);
    this.loadSubscription?.unsubscribe();
    this.loading = true;
    this.loadSubscription = this.kube.getTopology(namespace).subscribe({
      next: topology => {
        if (namespace !== this.namespace) {
          return;
        }
        this.topology = topology;
        this.loadError = null;
        this.refreshedAt = new Date();
        this.loading = false;
        this.trackRestarts(topology);
        this.scheduleRefresh();
      },
      error: error => {
        this.loading = false;
        this.loadError = error?.status === 404
          ? `Namespace "${namespace}" is not available.`
          : error?.error?.message || 'Unable to read the namespace from the cluster.';
        this.scheduleRefresh();
      }
    });
  }

  toggleAutoRefresh(): void {
    this.autoRefresh = !this.autoRefresh;
    if (this.autoRefresh) {
      this.refresh();
    } else {
      clearTimeout(this.refreshTimer);
    }
  }

  onFiltersChange(): void {
    this.filters = { ...this.filters };
    try {
      localStorage.setItem(FILTERS_KEY, JSON.stringify(this.filters));
    } catch {
      // Ignore storage errors
    }
  }

  private openNamespace(namespace: string): void {
    if (namespace === this.namespace) {
      return;
    }
    this.namespace = namespace;
    this.topology = null;
    this.loadError = null;
    this.restarting = new Set();
    this.restartStartedAt.clear();
    try {
      localStorage.setItem(LAST_NAMESPACE_KEY, namespace);
    } catch {
      // Ignore storage errors
    }
    this.refresh();
  }

  private redirectToDefaultNamespace(): void {
    this.kube.getNamespaces().subscribe({
      next: namespaces => {
        let remembered: string | null = null;
        try {
          remembered = localStorage.getItem(LAST_NAMESPACE_KEY);
        } catch {
          remembered = null;
        }
        const target = [remembered, 'default'].find(ns => !!ns && namespaces.includes(ns)) ?? namespaces[0];
        if (target) {
          this.router.navigate(['/namespaces', target], { replaceUrl: true });
        } else {
          this.loadError = 'No namespaces are visible with the current cluster permissions.';
        }
      },
      error: error => this.loadError = error?.error?.message || 'Unable to connect to the cluster.'
    });
  }

  private scheduleRefresh(): void {
    clearTimeout(this.refreshTimer);
    if (!this.autoRefresh && !this.restarting.size) {
      return;
    }
    const delay = this.restarting.size ? FAST_REFRESH_MS : REFRESH_MS;
    this.zone.runOutsideAngular(() => {
      this.refreshTimer = setTimeout(() => this.zone.run(() => this.refresh()), delay);
    });
  }

  // ------------------------------------------------------------------ actions from the diagram

  onDiagramAction(action: DiagramAction): void {
    switch (action.type) {
      case 'restart':
        this.confirmRestart(action.node);
        break;
      case 'restartPod':
        this.confirmPodRestart(action.pod);
        break;
      case 'yaml':
        this.yamlDialog = { visible: true, kind: action.kind, name: action.name };
        break;
      case 'logs':
        this.logsDialog = { visible: true, pod: action.pod, container: action.container ?? null };
        break;
      case 'shell':
        this.shellDialog = { visible: true, pod: action.pod, container: action.container ?? null };
        break;
    }
  }

  onYamlDialogVisibleChange(visible: boolean): void {
    this.yamlDialog = { ...this.yamlDialog, visible };
    if (!visible) {
      this.refresh();
    }
  }

  private confirmRestart(node: TopologyNode): void {
    const { kind, name } = parseNodeId(node.id);
    this.confirmation.confirm({
      header: 'Rollout restart',
      icon: 'pi pi-replay',
      message: `Restart all pods of ${kind} <b>${name}</b> in namespace <b>${this.namespace}</b>? Pods are replaced following the rollout strategy.`,
      acceptLabel: 'Restart',
      rejectLabel: 'Cancel',
      accept: () => this.restartWorkload(node)
    });
  }

  private restartWorkload(node: TopologyNode): void {
    if (!this.namespace) {
      return;
    }
    const { kind, name } = parseNodeId(node.id);
    this.markRestarting(node.id);
    this.kube.restartWorkload(kind, this.namespace, name).subscribe({
      next: () => {
        this.notifications.info('Restart requested', `${kind} ${name} is rolling out new pods.`);
        this.refresh();
      },
      error: error => {
        this.clearRestarting(node.id);
        this.notifications.error('Restart failed', error?.error?.message || `Unable to restart ${kind} ${name}.`);
      }
    });
  }

  private confirmPodRestart(pod: string): void {
    this.confirmation.confirm({
      header: 'Restart pod',
      icon: 'pi pi-refresh',
      message: `Delete pod <b>${pod}</b>? Its controller creates a replacement.`,
      acceptLabel: 'Restart pod',
      rejectLabel: 'Cancel',
      accept: () => {
        if (!this.namespace) {
          return;
        }
        const owner = this.topology?.nodes.find(node => node.hasPods && node.kind !== 'pod' && pod.startsWith(node.name + '-'));
        if (owner) {
          this.markRestarting(owner.id);
        }
        this.kube.restartPod(this.namespace, pod).subscribe({
          next: () => {
            this.notifications.info('Pod restarting', `${pod} was deleted and will be recreated.`);
            this.refresh();
          },
          error: error => {
            if (owner) {
              this.clearRestarting(owner.id);
            }
            this.notifications.error('Pod restart failed', error?.error?.message || `Unable to restart ${pod}.`);
          }
        });
      }
    });
  }

  private markRestarting(id: string): void {
    this.restartStartedAt.set(id, Date.now());
    this.restarting = new Set(this.restartStartedAt.keys());
  }

  private clearRestarting(id: string): void {
    this.restartStartedAt.delete(id);
    this.restarting = new Set(this.restartStartedAt.keys());
  }

  /** A restart is over when the workload is healthy again after a short grace period, or after a timeout. */
  private trackRestarts(topology: Topology): void {
    if (!this.restartStartedAt.size) {
      return;
    }
    const now = Date.now();
    Array.from(this.restartStartedAt.entries()).forEach(([id, startedAt]) => {
      const node = topology.nodes.find(candidate => candidate.id === id);
      const elapsed = now - startedAt;
      if (node && node.healthy && elapsed >= RESTART_MIN_MS) {
        this.clearRestarting(id);
        this.notifications.success('Restart completed', `${node.name}: ${node.status}`);
      } else if (!node || elapsed > RESTART_TIMEOUT_MS) {
        this.clearRestarting(id);
        this.notifications.warn('Restart still in progress', `${parseNodeId(id).name} is not ready yet. Check its pods.`);
      }
    });
  }

  private restoreFilters(): DiagramFilters {
    try {
      const raw = localStorage.getItem(FILTERS_KEY);
      return raw ? { containers: true, configuration: true, rbac: true, policies: true, ...JSON.parse(raw) } : this.filters;
    } catch {
      return this.filters;
    }
  }
}
