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

import { Component, OnInit } from '@angular/core';
import { ViewerScope } from './model/topology';
import { KubeExplorerService } from './services/kube-explorer.service';

@Component({
  selector: 'app-root',
  templateUrl: './app.component.html',
  styleUrls: ['./app.component.scss']
})
export class AppComponent implements OnInit {

  title = 'Izykube';
  namespace: string | null = null;
  scope: ViewerScope | null = null;
  connected: boolean | null = null;

  constructor(private kube: KubeExplorerService) {}

  ngOnInit(): void {
    this.kube.getInfo().subscribe({
      next: info => {
        this.namespace = info.namespace;
        this.scope = info.scope;
        this.connected = true;
      },
      error: () => this.connected = false
    });
  }
}
