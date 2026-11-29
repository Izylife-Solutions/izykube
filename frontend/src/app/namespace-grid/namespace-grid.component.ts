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
import { NamespaceHealth, age, namespaceHealth } from '../model/namespace-health';
import { NamespaceOverview } from '../model/topology';
import { KubeExplorerService } from '../services/kube-explorer.service';
import { ViewStateService } from '../services/view-state.service';

const REFRESH_MS = 10000;

/**
 * Table of the namespaces of the cluster, with live pod and workload counts.
 * Selecting a row opens the diagram of that namespace.
 */
@Component({
  selector: 'app-namespace-grid',
  templateUrl: './namespace-grid.component.html',
  styleUrls: ['./namespace-grid.component.scss']
})
export class NamespaceGridComponent implements OnInit, OnDestroy {
  namespaces: NamespaceOverview[] = [];
  filterText = '';
  loading = false;
  loadError: string | null = null;
  readonly age = age;

  private subscription?: Subscription;
  private timer?: ReturnType<typeof setTimeout>;

  constructor(private kube: KubeExplorerService, private view: ViewStateService, private zone: NgZone) {}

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
    this.view.openDiagram(namespace.name);
  }

  health(ns: NamespaceOverview): NamespaceHealth {
    return namespaceHealth(ns);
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
