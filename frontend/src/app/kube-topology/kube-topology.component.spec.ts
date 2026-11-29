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

import { NO_ERRORS_SCHEMA, SimpleChange } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { Topology } from '../model/topology';
import { KubeExplorerService } from '../services/kube-explorer.service';
import { ViewStateService } from '../services/view-state.service';
import { KubeTopologyComponent } from './kube-topology.component';

describe('KubeTopologyComponent', () => {
  let kube: jasmine.SpyObj<KubeExplorerService>;
  let component: KubeTopologyComponent;

  const topology = (namespace: string): Topology => ({ namespace, generatedAt: '', nodes: [], links: [], warnings: [] });

  beforeEach(() => {
    kube = jasmine.createSpyObj('KubeExplorerService', ['getTopology']);
    kube.getTopology.and.callFake((namespace: string) => of(topology(namespace)));
    TestBed.configureTestingModule({
      declarations: [KubeTopologyComponent],
      providers: [{ provide: KubeExplorerService, useValue: kube }],
      schemas: [NO_ERRORS_SCHEMA],
    });
    component = TestBed.createComponent(KubeTopologyComponent).componentInstance;
    component.autoRefresh = false;
  });

  function show(namespace: string): void {
    const previous = component.namespace;
    component.namespace = namespace;
    component.ngOnChanges({ namespace: new SimpleChange(previous, namespace, previous === null) });
  }

  it('diagrams the namespace it is given', () => {
    show('shop');

    expect(kube.getTopology).toHaveBeenCalledOnceWith('shop');
    expect(component.topology?.namespace).toBe('shop');
  });

  it('goes back to the page the diagram was opened from', () => {
    const view = TestBed.inject(ViewStateService);
    view.show('namespaces');
    view.openDiagram('shop');
    show('shop');

    expect(component.backLabel).toBe('Namespaces');
    component.back();

    expect(view.current.view).toBe('namespaces');
  });
});
