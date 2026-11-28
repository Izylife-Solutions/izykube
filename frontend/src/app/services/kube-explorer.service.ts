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

import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { PodSummary, Topology, ViewerInfo } from '../model/topology';

/** Read-only API of the namespace IzyKube is deployed in. */
@Injectable({ providedIn: 'root' })
export class KubeExplorerService {

  private readonly baseUrl = '/api/kube';

  constructor(private http: HttpClient) {}

  getInfo(): Observable<ViewerInfo> {
    return this.http.get<ViewerInfo>(`${this.baseUrl}/info`);
  }

  getTopology(): Observable<Topology> {
    return this.http.get<Topology>(`${this.baseUrl}/topology`);
  }

  /** Read-only YAML of an object (Secret values are redacted by the server). */
  getManifest(kind: string, name: string): Observable<string> {
    return this.http.get(
      `${this.baseUrl}/manifests/${encodeURIComponent(kind)}/${encodeURIComponent(name)}`,
      { responseType: 'text' }
    );
  }

  getWorkloadPods(kind: string, name: string): Observable<PodSummary[]> {
    return this.http.get<PodSummary[]>(
      `${this.baseUrl}/workloads/${encodeURIComponent(kind)}/${encodeURIComponent(name)}/pods`
    );
  }
}
