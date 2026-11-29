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

import { NO_ERRORS_SCHEMA } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { NamespaceOverview } from '../model/topology';
import { KubeExplorerService } from '../services/kube-explorer.service';
import { ViewStateService } from '../services/view-state.service';
import { DashboardComponent } from './dashboard.component';

describe('DashboardComponent', () => {
  const row = (name: string, pods: number, readyPods: number, failingPods: number): NamespaceOverview =>
    ({ name, phase: 'Active', created: null, pods, readyPods, failingPods, workloads: 2 });
  let component: DashboardComponent;

  beforeEach(() => {
    const kube = jasmine.createSpyObj('KubeExplorerService', ['getNamespaces']);
    kube.getNamespaces.and.returnValue(of([row('alpha', 2, 2, 0), row('shop', 3, 1, 1), row('idle', 0, 0, 0), row('beta', 2, 1, 0)]));
    TestBed.configureTestingModule({
      declarations: [DashboardComponent],
      providers: [{ provide: KubeExplorerService, useValue: kube }],
      schemas: [NO_ERRORS_SCHEMA],
    });
    component = TestBed.createComponent(DashboardComponent).componentInstance;
    component.ngOnInit();
  });

  afterEach(() => component.ngOnDestroy());

  it('shows problems first', () => {
    expect(component.widgets.map(ns => ns.name)).toEqual(['shop', 'beta', 'alpha', 'idle']);
  });

  it('sums the pods of the cluster', () => {
    expect(component.totals).toEqual({ pods: 7, ready: 4, failing: 1, workloads: 8 });
    expect(component.clusterSegments.map(s => s.value)).toEqual([4, 2, 1]);
    expect(component.countWith('failing')).toBe(1);
  });

  it('hides empty namespaces on request and opens a diagram', () => {
    component.hideEmpty = true;
    expect(component.widgets.map(ns => ns.name)).not.toContain('idle');

    component.open(component.widgets[0]);
    expect(TestBed.inject(ViewStateService).current).toEqual({ view: 'diagram', namespace: 'shop', previous: 'dashboard' });
  });
});
