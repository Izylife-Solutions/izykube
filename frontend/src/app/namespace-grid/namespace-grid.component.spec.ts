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
import { NamespaceGridComponent } from './namespace-grid.component';

describe('NamespaceGridComponent', () => {
  const row = (name: string, pods: number | null, readyPods: number | null, failingPods: number | null): NamespaceOverview =>
    ({ name, phase: 'Active', home: false, created: null, pods, readyPods, failingPods, workloads: 1 });

  let component: NamespaceGridComponent;

  beforeEach(() => {
    const kube = jasmine.createSpyObj('KubeExplorerService', ['getNamespaces']);
    kube.getNamespaces.and.returnValue(of([row('shop', 3, 2, 1), row('web', 2, 2, 0), row('idle', 0, 0, 0), row('secret', null, null, null)]));
    TestBed.configureTestingModule({
      declarations: [NamespaceGridComponent],
      providers: [{ provide: KubeExplorerService, useValue: kube }],
      schemas: [NO_ERRORS_SCHEMA],
    });
    component = TestBed.createComponent(NamespaceGridComponent).componentInstance;
    component.ngOnInit();
  });

  afterEach(() => component.ngOnDestroy());

  it('classifies each namespace by the health of its pods', () => {
    expect(component.namespaces.map(ns => component.health(ns))).toEqual(['failing', 'ok', 'empty', 'unknown']);
    expect(component.failingCount).toBe(1);
  });

  it('filters by name', () => {
    component.filterText = 'we';
    expect(component.visibleNamespaces.map(ns => ns.name)).toEqual(['web']);
  });

  it('emits the selected namespace', () => {
    const opened: string[] = [];
    component.open.subscribe(name => opened.push(name));

    component.select(component.namespaces[1]);

    expect(opened).toEqual(['web']);
  });
});
