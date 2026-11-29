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
import { Observable } from 'rxjs';
import { LogOptions, NamespaceOverview, PodSummary, Topology, ViewerInfo } from '../model/topology';

/** Read-only API of the namespaces IzyKube may diagram. */
@Injectable({ providedIn: 'root' })
export class KubeExplorerService {

  private readonly baseUrl = '/api/kube';

  constructor(private http: HttpClient) {}

  /** Namespace IzyKube is deployed in and its scope (namespace or cluster). */
  getInfo(): Observable<ViewerInfo> {
    return this.http.get<ViewerInfo>(`${this.baseUrl}/info`);
  }

  /** Namespaces that can be diagrammed, with pod and workload counts (only the home namespace in namespace scope). */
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

  getWorkloadPods(namespace: string, kind: string, name: string): Observable<PodSummary[]> {
    return this.http.get<PodSummary[]>(
      `${this.namespaceUrl(namespace)}/workloads/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/pods`
    );
  }

  private namespaceUrl(namespace: string): string {
    return `${this.baseUrl}/namespaces/${encodeURIComponent(namespace)}`;
  }
}
