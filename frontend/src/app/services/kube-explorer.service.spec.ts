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
    service.getInfo().subscribe(info => expect(info.namespace).toBe('izykube'));

    const req = httpMock.expectOne('/api/kube/info');
    expect(req.request.method).toBe('GET');
    req.flush({ namespace: 'izykube' });
  });

  it('sends actions with the action header', () => {
    service.scale('shop', 'deployment', 'web', 3).subscribe();
    service.restart('shop', 'deployment', 'web').subscribe();
    service.deleteObject('shop', 'pod', 'web-1').subscribe();

    const scale = httpMock.expectOne('/api/kube/namespaces/shop/workloads/deployment/web/scale');
    expect(scale.request.method).toBe('POST');
    expect(scale.request.body).toEqual({ replicas: 3 });
    expect(scale.request.headers.get('X-IzyKube-Action')).toBe('true');
    scale.flush(null);
    const restart = httpMock.expectOne('/api/kube/namespaces/shop/workloads/deployment/web/restart');
    expect(restart.request.headers.get('X-IzyKube-Action')).toBe('true');
    restart.flush(null);
    const del = httpMock.expectOne('/api/kube/namespaces/shop/objects/pod/web-1');
    expect(del.request.method).toBe('DELETE');
    expect(del.request.headers.get('X-IzyKube-Action')).toBe('true');
    del.flush(null);
  });

  it('builds the URL that follows a container log', () => {
    expect(service.followLogsUrl('shop', 'web-1', { container: 'app', tailLines: 100 }))
      .toBe('/api/kube/namespaces/shop/pods/web-1/logs/stream?container=app&tailLines=100');
  });

  it('lists the namespaces that can be diagrammed', () => {
    service.getNamespaces().subscribe(namespaces => expect(namespaces.map(ns => ns.name)).toEqual(['izykube', 'shop']));

    const req = httpMock.expectOne('/api/kube/namespaces');
    expect(req.request.method).toBe('GET');
    req.flush([
      { name: 'izykube', phase: 'Active', created: null, pods: 1, readyPods: 1, failingPods: 0, workloads: 1 },
      { name: 'shop', phase: 'Active', created: null, pods: 3, readyPods: 2, failingPods: 1, workloads: 2 },
    ]);
  });

  it('describes an object as text', () => {
    service.describe('shop', 'deployment', 'web').subscribe(text => expect(text).toContain('Events:'));

    const req = httpMock.expectOne('/api/kube/namespaces/shop/describe/deployment/web');
    expect(req.request.responseType).toBe('text');
    req.flush('Name: web\nEvents: <none>');
  });

  it('reads the logs of a container, optionally of the previous instance', () => {
    service.getLogs('shop', 'web-1', { container: 'app', previous: true, tailLines: 200 }).subscribe();

    const req = httpMock.expectOne(r => r.url === '/api/kube/namespaces/shop/pods/web-1/logs');
    expect(req.request.params.get('container')).toBe('app');
    expect(req.request.params.get('previous')).toBe('true');
    expect(req.request.params.get('tailLines')).toBe('200');
    expect(req.request.responseType).toBe('text');
    req.flush('line');
  });

  it('loads the topology of a namespace', () => {
    service.getTopology('shop').subscribe();

    const req = httpMock.expectOne('/api/kube/namespaces/shop/topology');
    expect(req.request.method).toBe('GET');
    req.flush({ namespace: 'shop', generatedAt: '', nodes: [], links: [], warnings: [] });
  });

  it('reads the manifest of an object as text', () => {
    service.getManifest('shop', 'deployment', 'web').subscribe(yaml => expect(yaml).toContain('kind: Deployment'));

    const req = httpMock.expectOne('/api/kube/namespaces/shop/manifests/deployment/web');
    expect(req.request.method).toBe('GET');
    expect(req.request.responseType).toBe('text');
    req.flush('kind: Deployment');
  });

  it('lists the pods behind a workload', () => {
    service.getWorkloadPods('shop', 'deployment', 'web').subscribe();

    const req = httpMock.expectOne('/api/kube/namespaces/shop/workloads/deployment/web/pods');
    expect(req.request.method).toBe('GET');
    req.flush([]);
  });
});
