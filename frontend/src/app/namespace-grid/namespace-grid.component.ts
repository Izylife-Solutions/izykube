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

import { Component, EventEmitter, NgZone, OnDestroy, OnInit, Output } from '@angular/core';
import { Subscription } from 'rxjs';
import { NamespaceOverview } from '../model/topology';
import { KubeExplorerService } from '../services/kube-explorer.service';

const REFRESH_MS = 10000;

export type NamespaceHealth = 'failing' | 'progress' | 'ok' | 'empty' | 'unknown';

/**
 * Grid of the namespaces IzyKube can diagram, with live pod and workload counts.
 * Selecting a row opens the diagram of that namespace.
 */
@Component({
  selector: 'app-namespace-grid',
  templateUrl: './namespace-grid.component.html',
  styleUrls: ['./namespace-grid.component.scss']
})
export class NamespaceGridComponent implements OnInit, OnDestroy {
  @Output() open = new EventEmitter<string>();

  namespaces: NamespaceOverview[] = [];
  filterText = '';
  loading = false;
  loadError: string | null = null;
  refreshedAt: Date | null = null;

  private subscription?: Subscription;
  private timer?: ReturnType<typeof setTimeout>;

  constructor(private kube: KubeExplorerService, private zone: NgZone) {}

  ngOnInit(): void {
    this.refresh();
  }

  ngOnDestroy(): void {
    this.subscription?.unsubscribe();
    clearTimeout(this.timer);
  }

  get visibleNamespaces(): NamespaceOverview[] {
    const filter = this.filterText.trim().toLowerCase();
    return filter ? this.namespaces.filter(ns => ns.name.toLowerCase().includes(filter)) : this.namespaces;
  }

  get failingCount(): number {
    return this.namespaces.filter(ns => (ns.failingPods ?? 0) > 0).length;
  }

  refresh(): void {
    clearTimeout(this.timer);
    this.subscription?.unsubscribe();
    this.loading = true;
    this.subscription = this.kube.getNamespaces().subscribe({
      next: namespaces => {
        this.namespaces = namespaces;
        this.loadError = null;
        this.refreshedAt = new Date();
        this.loading = false;
        this.schedule();
      },
      error: error => {
        this.loading = false;
        this.loadError = error?.error?.message || 'Unable to list the namespaces of the cluster.';
        this.schedule();
      }
    });
  }

  select(namespace: NamespaceOverview): void {
    this.open.emit(namespace.name);
  }

  health(ns: NamespaceOverview): NamespaceHealth {
    if (ns.pods === null) {
      return 'unknown';
    }
    if ((ns.failingPods ?? 0) > 0) {
      return 'failing';
    }
    if (ns.pods === 0) {
      return 'empty';
    }
    return (ns.readyPods ?? 0) < ns.pods ? 'progress' : 'ok';
  }

  healthLabel(ns: NamespaceOverview): string {
    switch (this.health(ns)) {
      case 'failing': return `${ns.failingPods} failing`;
      case 'progress': return 'Not all ready';
      case 'ok': return 'Healthy';
      case 'empty': return 'No pods';
      default: return 'Unknown';
    }
  }

  readyPercent(ns: NamespaceOverview): number {
    return ns.pods ? Math.round(100 * (ns.readyPods ?? 0) / ns.pods) : 0;
  }

  age(ns: NamespaceOverview): string {
    if (!ns.created) {
      return '–';
    }
    const seconds = Math.max(0, (Date.now() - new Date(ns.created).getTime()) / 1000);
    if (seconds >= 86400) {
      return `${Math.floor(seconds / 86400)}d`;
    }
    if (seconds >= 3600) {
      return `${Math.floor(seconds / 3600)}h`;
    }
    return `${Math.floor(seconds / 60)}m`;
  }

  trackByName(_: number, ns: NamespaceOverview): string {
    return ns.name;
  }

  private schedule(): void {
    clearTimeout(this.timer);
    this.zone.runOutsideAngular(() => {
      this.timer = setTimeout(() => this.zone.run(() => this.refresh()), REFRESH_MS);
    });
  }
}
