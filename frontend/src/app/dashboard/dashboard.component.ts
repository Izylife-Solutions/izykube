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
import {
  HealthSegment, NamespaceHealth, age, compareByHealth, namespaceHealth, namespaceSegments, podSegments
} from '../model/namespace-health';
import { NamespaceOverview } from '../model/topology';
import { KubeExplorerService } from '../services/kube-explorer.service';
import { ViewStateService } from '../services/view-state.service';

const REFRESH_MS = 10000;

/**
 * Home page: the health of the cluster's pods and one donut widget per namespace.
 * Selecting a widget opens the diagram of that namespace.
 */
@Component({
  selector: 'app-dashboard',
  templateUrl: './dashboard.component.html',
  styleUrls: ['./dashboard.component.scss']
})
export class DashboardComponent implements OnInit, OnDestroy {
  namespaces: NamespaceOverview[] = [];
  filterText = '';
  sort: 'health' | 'name' = 'health';
  hideEmpty = false;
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

  get widgets(): NamespaceOverview[] {
    const filter = this.filterText.trim().toLowerCase();
    return this.namespaces
      .filter(ns => !filter || ns.name.toLowerCase().includes(filter))
      .filter(ns => !this.hideEmpty || (ns.pods ?? 0) > 0)
      .sort(this.sort === 'health' ? compareByHealth : (a, b) => a.name.localeCompare(b.name));
  }

  get totals(): { pods: number; ready: number; failing: number; workloads: number } {
    return this.namespaces.reduce((t, ns) => ({
      pods: t.pods + (ns.pods ?? 0),
      ready: t.ready + (ns.readyPods ?? 0),
      failing: t.failing + (ns.failingPods ?? 0),
      workloads: t.workloads + (ns.workloads ?? 0),
    }), { pods: 0, ready: 0, failing: 0, workloads: 0 });
  }

  get clusterSegments(): HealthSegment[] {
    const t = this.totals;
    return podSegments(t.pods, t.ready, t.failing);
  }

  countWith(health: NamespaceHealth): number {
    return this.namespaces.filter(ns => namespaceHealth(ns) === health).length;
  }

  segments(ns: NamespaceOverview): HealthSegment[] {
    return namespaceSegments(ns);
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

  healthIcon(ns: NamespaceOverview): string {
    switch (this.health(ns)) {
      case 'failing': return 'pi-exclamation-triangle';
      case 'progress': return 'pi-sync';
      case 'ok': return 'pi-check-circle';
      case 'empty': return 'pi-minus-circle';
      default: return 'pi-question-circle';
    }
  }

  summary(ns: NamespaceOverview): string {
    return `${ns.name}: ${ns.readyPods ?? 0} of ${ns.pods ?? 0} pods ready, ${ns.failingPods ?? 0} failing`;
  }

  open(ns: NamespaceOverview): void {
    this.view.openDiagram(ns.name);
  }

  showTable(): void {
    this.view.show('namespaces');
  }

  trackByName(_: number, ns: NamespaceOverview): string {
    return ns.name;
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
        this.loadError = error?.error?.message || 'Unable to read the cluster.';
        this.schedule();
      }
    });
  }

  private schedule(): void {
    clearTimeout(this.timer);
    this.zone.runOutsideAngular(() => {
      this.timer = setTimeout(() => this.zone.run(() => this.refresh()), REFRESH_MS);
    });
  }
}
