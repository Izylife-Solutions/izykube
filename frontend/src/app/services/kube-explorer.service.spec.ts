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

import { TestBed } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';

import { KubeExplorerService } from './kube-explorer.service';

describe('KubeExplorerService', () => {
  let service: KubeExplorerService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [HttpClientTestingModule],
      providers: [KubeExplorerService],
    });
    service = TestBed.inject(KubeExplorerService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('reads the namespace it is deployed in', () => {
    service.getInfo().subscribe(info => expect(info.namespace).toBe('shop'));

    const req = httpMock.expectOne('/api/kube/info');
    expect(req.request.method).toBe('GET');
    req.flush({ namespace: 'shop' });
  });

  it('loads the topology', () => {
    service.getTopology().subscribe();

    const req = httpMock.expectOne('/api/kube/topology');
    expect(req.request.method).toBe('GET');
    req.flush({ namespace: 'shop', generatedAt: '', nodes: [], links: [], warnings: [] });
  });

  it('reads the manifest of an object as text', () => {
    service.getManifest('deployment', 'web').subscribe(yaml => expect(yaml).toContain('kind: Deployment'));

    const req = httpMock.expectOne('/api/kube/manifests/deployment/web');
    expect(req.request.method).toBe('GET');
    expect(req.request.responseType).toBe('text');
    req.flush('kind: Deployment');
  });

  it('lists the pods behind a workload', () => {
    service.getWorkloadPods('deployment', 'web').subscribe();

    const req = httpMock.expectOne('/api/kube/workloads/deployment/web/pods');
    expect(req.request.method).toBe('GET');
    req.flush([]);
  });
});
