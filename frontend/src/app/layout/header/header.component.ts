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

import { ChangeDetectionStrategy, Component, Input } from '@angular/core';
import { ViewerScope } from '../../model/topology';

@Component({
  selector: 'app-header',
  templateUrl: './header.component.html',
  styleUrls: ['./header.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HeaderComponent {
  /** Namespace IzyKube is deployed in. */
  @Input() namespace: string | null = null;
  @Input() scope: ViewerScope | null = null;
  @Input() connected: boolean | null = null;

  readonly namespaceLabel = $localize`:@@common.namespaceWithColon:Namespace:`;
  readonly clusterLabel = $localize`:@@header.clusterScope:Scope:`;
  readonly allNamespaces = $localize`:@@header.allNamespaces:all namespaces`;

  get contextTitle(): string | null {
    if (!this.namespace) {
      return null;
    }
    return this.scope === 'cluster'
      ? `IzyKube runs in ${this.namespace} and can show every namespace of the cluster`
      : `${this.namespaceLabel} ${this.namespace}`;
  }
}
