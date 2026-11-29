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

import { Component, Input, NgZone, OnChanges, OnDestroy, SimpleChanges } from '@angular/core';
import { Subscription } from 'rxjs';
import { DiagramFilters } from '../diagram/diagram.component';
import { Topology, TopologyNode } from '../model/topology';
import { KubeExplorerService } from '../services/kube-explorer.service';
import { ViewStateService } from '../services/view-state.service';

const FILTERS_KEY = 'izykube:filters';
const REFRESH_MS = 10000;
/** Faster refresh while something is rolling out, starting or terminating. */
const ACTIVE_REFRESH_MS = 3000;

/**
 * Live diagram of one namespace, refreshed periodically, with a way back to the page it was
 * opened from (dashboard or namespace table).
 */
@Component({
  selector: 'app-kube-topology',
  templateUrl: './kube-topology.component.html',
  styleUrls: ['./kube-topology.component.scss']
})
export class KubeTopologyComponent implements OnChanges, OnDestroy {
  @Input() namespace: string | null = null;
  topology: Topology | null = null;
  loading = false;
  loadError: string | null = null;
  autoRefresh = true;
  filterText = '';
  filters: DiagramFilters = { containers: true, configuration: true, rbac: true, policies: true };

  private loadSubscription?: Subscription;
  private refreshTimer?: ReturnType<typeof setTimeout>;

  constructor(private kube: KubeExplorerService, private view: ViewStateService, private zone: NgZone) {
    this.filters = this.restoreFilters();
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['namespace']) {
      this.stop();
      this.topology = null;
      this.loadError = null;
      this.refresh();
    }
  }

  ngOnDestroy(): void {
    this.stop();
  }

  back(): void {
    this.view.back();
  }

  get backLabel(): string {
    return this.view.current.previous === 'namespaces' ? 'Namespaces' : 'Dashboard';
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
