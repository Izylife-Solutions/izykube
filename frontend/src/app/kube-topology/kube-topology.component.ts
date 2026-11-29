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

import { Component, NgZone, OnDestroy, OnInit } from '@angular/core';
import { Subscription } from 'rxjs';
import { DiagramFilters } from '../diagram/diagram.component';
import { Topology, TopologyNode, ViewerScope } from '../model/topology';
import { KubeExplorerService } from '../services/kube-explorer.service';

const FILTERS_KEY = 'izykube:filters';
const REFRESH_MS = 10000;
/** Faster refresh while something is rolling out, starting or terminating. */
const ACTIVE_REFRESH_MS = 3000;

/**
 * Main page. In cluster scope it starts from the grid of namespaces; selecting one shows its live,
 * read-only diagram, refreshed periodically, with a way back to the grid. In namespace scope it
 * shows the diagram of the namespace IzyKube is deployed in.
 */
@Component({
  selector: 'app-kube-topology',
  templateUrl: './kube-topology.component.html',
  styleUrls: ['./kube-topology.component.scss']
})
export class KubeTopologyComponent implements OnInit, OnDestroy {
  namespace: string | null = null;
  /** Null until /info answers. */
  scope: ViewerScope | null = null;
  topology: Topology | null = null;
  loading = false;
  loadError: string | null = null;
  refreshedAt: Date | null = null;
  autoRefresh = true;
  filterText = '';
  filters: DiagramFilters = { containers: true, configuration: true, rbac: true, policies: true };

  private loadSubscription?: Subscription;
  private refreshTimer?: ReturnType<typeof setTimeout>;

  constructor(private kube: KubeExplorerService, private zone: NgZone) {
    this.filters = this.restoreFilters();
  }

  ngOnInit(): void {
    this.kube.getInfo().subscribe({
      next: info => {
        this.scope = info.scope;
        if (info.scope === 'namespace') {
          this.open(info.namespace);
        }
      },
      error: error => {
        this.loadError = error?.error?.message || 'Unable to reach IzyKube.';
      }
    });
  }

  ngOnDestroy(): void {
    this.stop();
  }

  /** The grid is shown in cluster scope until a namespace is selected. */
  get showGrid(): boolean {
    return this.scope === 'cluster' && !this.namespace;
  }

  open(namespace: string): void {
    this.stop();
    this.namespace = namespace;
    this.topology = null;
    this.loadError = null;
    this.refreshedAt = null;
    this.refresh();
  }

  backToNamespaces(): void {
    this.stop();
    this.namespace = null;
    this.topology = null;
    this.loadError = null;
  }

  get nodeCount(): number {
    return this.topology?.nodes.filter(node => node.kind !== 'container').length ?? 0;
  }

  get unhealthyNodes(): TopologyNode[] {
    return this.topology?.nodes.filter(node => !node.healthy) ?? [];
  }

  get activeNodes(): TopologyNode[] {
    return this.topology?.nodes.filter(node => node.active && node.kind !== 'container') ?? [];
  }

  get unhealthySummary(): string {
    return this.unhealthyNodes.slice(0, 12)
      .map(node => `${node.kind} ${node.name}: ${node.reason || node.status}`)
      .join('\n');
  }

  get activeSummary(): string {
    return this.activeNodes.slice(0, 12).map(node => `${node.kind} ${node.name}: ${node.status}`).join('\n');
  }

  get warningsSummary(): string {
    return (this.topology?.warnings ?? []).join('\n');
  }

  refresh(): void {
    clearTimeout(this.refreshTimer);
    this.loadSubscription?.unsubscribe();
    const namespace = this.namespace;
    if (!namespace) {
      return;
    }
    this.loading = true;
    this.loadSubscription = this.kube.getTopology(namespace).subscribe({
      next: topology => {
        this.topology = topology;
        this.loadError = null;
        this.refreshedAt = new Date();
        this.loading = false;
        this.scheduleRefresh();
      },
      error: error => {
        this.loading = false;
        this.loadError = error?.error?.message || 'Unable to read the namespace from the cluster.';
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

  private scheduleRefresh(): void {
    clearTimeout(this.refreshTimer);
    if (!this.autoRefresh) {
      return;
    }
    const delay = this.activeNodes.length ? ACTIVE_REFRESH_MS : REFRESH_MS;
    this.zone.runOutsideAngular(() => {
      this.refreshTimer = setTimeout(() => this.zone.run(() => this.refresh()), delay);
    });
  }

  private stop(): void {
    this.loadSubscription?.unsubscribe();
    clearTimeout(this.refreshTimer);
    this.loading = false;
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
