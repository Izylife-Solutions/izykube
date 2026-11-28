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

import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable, map, shareReplay } from 'rxjs';
import { KubePod } from '../model/kube-pod';
import { KubePodEvent } from '../model/kube-pod-event';
import { PodSummary, Topology, ViewerCapabilities } from '../model/topology';

@Injectable({ providedIn: 'root' })
export class KubeExplorerService {

  private readonly baseUrl = '/api/kube';
  private readonly kubeV1BaseUrl = '/api/v1';
  private capabilities$?: Observable<ViewerCapabilities>;

  constructor(private http: HttpClient) {}

  getCapabilities(): Observable<ViewerCapabilities> {
    if (!this.capabilities$) {
      this.capabilities$ = this.http.get<ViewerCapabilities>(`${this.baseUrl}/capabilities`).pipe(shareReplay(1));
    }
    return this.capabilities$;
  }

  getNamespaces(): Observable<string[]> {
    return this.http.get<{ name: string }[]>(`${this.baseUrl}/namespaces`).pipe(
      map(namespaces => namespaces.map(ns => ns.name).sort())
    );
  }

  getTopology(namespace: string): Observable<Topology> {
    return this.http.get<Topology>(`${this.baseUrl}/namespaces/${encodeURIComponent(namespace)}/topology`);
  }

  getWorkloadPods(kind: string, namespace: string, name: string): Observable<PodSummary[]> {
    return this.http.get<PodSummary[]>(
      `${this.baseUrl}/workloads/${encodeURIComponent(kind)}/${encodeURIComponent(namespace)}/${encodeURIComponent(name)}/pods`
    );
  }

  restartWorkload(kind: string, namespace: string, name: string): Observable<void> {
    return this.http.post<void>(
      `${this.baseUrl}/workloads/${encodeURIComponent(kind)}/${encodeURIComponent(namespace)}/${encodeURIComponent(name)}/restart`,
      {}
    );
  }

  restartPod(namespace: string, name: string): Observable<void> {
    return this.http.delete<void>(`${this.baseUrl}/pods/${encodeURIComponent(namespace)}/${encodeURIComponent(name)}`);
  }

  getResourceYaml(kind: string, namespace: string, name: string): Observable<string> {
    return this.http.get(
      `${this.baseUrl}/resources/${encodeURIComponent(kind)}/${encodeURIComponent(namespace)}/${encodeURIComponent(name)}/yaml`,
      { responseType: 'text' }
    );
  }

  updateResourceYaml(kind: string, namespace: string, name: string, yaml: string): Observable<string> {
    return this.http.put(
      `${this.baseUrl}/resources/${encodeURIComponent(kind)}/${encodeURIComponent(namespace)}/${encodeURIComponent(name)}/yaml`,
      yaml,
      { responseType: 'text', headers: { 'Content-Type': 'text/plain' } }
    );
  }

  getPod(namespace: string, podName: string): Observable<KubePod> {
    return this.http.get<KubePod>(`${this.kubeV1BaseUrl}/namespaces/${encodeURIComponent(namespace)}/pods/${encodeURIComponent(podName)}`);
  }

  getPodLogs(namespace: string, podName: string, container?: string | null, tailLines = 500): Observable<string> {
    let params = new HttpParams().set('tailLines', tailLines.toString());
    if (container) {
      params = params.set('container', container);
    }
    return this.http.get(
      `${this.kubeV1BaseUrl}/namespaces/${encodeURIComponent(namespace)}/pods/${encodeURIComponent(podName)}/log`,
      { params, responseType: 'text' }
    );
  }

  getPodEvents(namespace: string, podName: string): Observable<KubePodEvent[]> {
    const params = new HttpParams().set('fieldSelector', `involvedObject.kind=Pod,involvedObject.name=${podName}`);
    return this.http.get<KubePodEvent[]>(
      `${this.kubeV1BaseUrl}/namespaces/${encodeURIComponent(namespace)}/events`,
      { params }
    );
  }
}
