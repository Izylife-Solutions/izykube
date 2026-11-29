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
import { Topology } from '../model/topology';
import { KubeExplorerService } from '../services/kube-explorer.service';
import { KubeTopologyComponent } from './kube-topology.component';

describe('KubeTopologyComponent', () => {
  let kube: jasmine.SpyObj<KubeExplorerService>;

  const topology = (namespace: string): Topology => ({ namespace, generatedAt: '', nodes: [], links: [], warnings: [] });

  function create(scope: 'namespace' | 'cluster'): KubeTopologyComponent {
    kube = jasmine.createSpyObj('KubeExplorerService', ['getInfo', 'getTopology']);
    kube.getInfo.and.returnValue(of({ namespace: 'izykube', scope }));
    kube.getTopology.and.callFake((namespace: string) => of(topology(namespace)));
    TestBed.configureTestingModule({
      declarations: [KubeTopologyComponent],
      providers: [{ provide: KubeExplorerService, useValue: kube }],
      schemas: [NO_ERRORS_SCHEMA],
    });
    const component = TestBed.createComponent(KubeTopologyComponent).componentInstance;
    component.autoRefresh = false;
    component.ngOnInit();
    return component;
  }

  it('in namespace scope diagrams the namespace IzyKube is deployed in', () => {
    const component = create('namespace');

    expect(component.showGrid).toBeFalse();
    expect(component.namespace).toBe('izykube');
    expect(kube.getTopology).toHaveBeenCalledOnceWith('izykube');
  });

  it('in cluster scope starts from the namespace grid', () => {
    const component = create('cluster');

    expect(component.showGrid).toBeTrue();
    expect(kube.getTopology).not.toHaveBeenCalled();
  });

  it('opens the diagram of the namespace selected in the grid and goes back to the grid', () => {
    const component = create('cluster');

    component.open('shop');
    expect(component.showGrid).toBeFalse();
    expect(component.topology?.namespace).toBe('shop');

    component.backToNamespaces();
    expect(component.showGrid).toBeTrue();
    expect(component.topology).toBeNull();
  });
});
