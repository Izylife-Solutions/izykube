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

import { HttpClient, HttpHeaders, HttpParams } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { LogOptions, NamespaceOverview, PodSummary, Topology, ViewerInfo } from '../model/topology';

/** Requests that change the cluster carry this header (the server refuses them otherwise: CSRF guard). */
const ACTION_HEADERS = new HttpHeaders({ 'X-IzyKube-Action': 'true' });

/** API of the namespaces IzyKube can show and act on. */
@Injectable({ providedIn: 'root' })
export class KubeExplorerService {

  private readonly baseUrl = '/api/kube';

  constructor(private http: HttpClient) {}

  /** Namespace IzyKube is deployed in. */
  getInfo(): Observable<ViewerInfo> {
    return this.http.get<ViewerInfo>(`${this.baseUrl}/info`);
  }

  /** Namespaces of the cluster (except IzyKube's own) with pod and workload counts. */
  getNamespaces(): Observable<NamespaceOverview[]> {
    return this.http.get<NamespaceOverview[]>(`${this.baseUrl}/namespaces`);
  }

  getTopology(namespace: string): Observable<Topology> {
    return this.http.get<Topology>(`${this.namespaceUrl(namespace)}/topology`);
  }

  /** Read-only YAML of an object (Secret values are redacted by the server). */
  getManifest(namespace: string, kind: string, name: string): Observable<string> {
    return this.http.get(
      `${this.namespaceUrl(namespace)}/manifests/${encodeURIComponent(kind)}/${encodeURIComponent(name)}`,
      { responseType: 'text' }
    );
  }

  /** Text description of an object (like kubectl describe), with its recent events. */
  describe(namespace: string, kind: string, name: string): Observable<string> {
    return this.http.get(
      `${this.namespaceUrl(namespace)}/describe/${encodeURIComponent(kind)}/${encodeURIComponent(name)}`,
      { responseType: 'text' }
    );
  }

  /** Last lines of a container log. */
  getLogs(namespace: string, pod: string, options: LogOptions = {}): Observable<string> {
    let params = new HttpParams();
    if (options.container) {
      params = params.set('container', options.container);
    }
    if (options.previous) {
      params = params.set('previous', 'true');
    }
    if (options.tailLines) {
      params = params.set('tailLines', String(options.tailLines));
    }
    return this.http.get(`${this.namespaceUrl(namespace)}/pods/${encodeURIComponent(pod)}/logs`, { params, responseType: 'text' });
  }

  /** URL of the server-sent events that follow a container log (kubectl logs -f). */
  followLogsUrl(namespace: string, pod: string, options: LogOptions = {}): string {
    const params = new URLSearchParams();
    if (options.container) {
      params.set('container', options.container);
    }
    if (options.tailLines) {
      params.set('tailLines', String(options.tailLines));
    }
    return `${this.namespaceUrl(namespace)}/pods/${encodeURIComponent(pod)}/logs/stream?${params}`;
  }

  scale(namespace: string, kind: string, name: string, replicas: number): Observable<void> {
    return this.http.post<void>(`${this.workloadUrl(namespace, kind, name)}/scale`, { replicas }, { headers: ACTION_HEADERS });
  }

  /** Rolling restart, like kubectl rollout restart. */
  restart(namespace: string, kind: string, name: string): Observable<void> {
    return this.http.post<void>(`${this.workloadUrl(namespace, kind, name)}/restart`, {}, { headers: ACTION_HEADERS });
  }

  /** Deletes an object; a deleted pod is recreated by its controller. */
  deleteObject(namespace: string, kind: string, name: string): Observable<void> {
    return this.http.delete<void>(
      `${this.namespaceUrl(namespace)}/objects/${encodeURIComponent(kind)}/${encodeURIComponent(name)}`,
      { headers: ACTION_HEADERS }
    );
  }

  getWorkloadPods(namespace: string, kind: string, name: string): Observable<PodSummary[]> {
    return this.http.get<PodSummary[]>(
      `${this.namespaceUrl(namespace)}/workloads/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/pods`
    );
  }

  private workloadUrl(namespace: string, kind: string, name: string): string {
    return `${this.namespaceUrl(namespace)}/workloads/${encodeURIComponent(kind)}/${encodeURIComponent(name)}`;
  }

  private namespaceUrl(namespace: string): string {
    return `${this.baseUrl}/namespaces/${encodeURIComponent(namespace)}`;
  }
}
