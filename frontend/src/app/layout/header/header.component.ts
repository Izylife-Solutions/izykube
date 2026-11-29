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

import { ChangeDetectionStrategy, Component, EventEmitter, Input, Output } from '@angular/core';
import { View } from '../../services/view-state.service';

export type MenuView = Exclude<View, 'diagram'>;

@Component({
  selector: 'app-header',
  templateUrl: './header.component.html',
  styleUrls: ['./header.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HeaderComponent {
  @Input() view: View = 'dashboard';
  @Input() connected: boolean | null = null;
  @Output() navigate = new EventEmitter<MenuView>();

  readonly menu: { view: MenuView; label: string; icon: string }[] = [
    { view: 'dashboard', label: 'Dashboard', icon: 'pi pi-chart-pie' },
    { view: 'namespaces', label: 'Namespaces', icon: 'pi pi-list' },
    { view: 'help', label: 'Help', icon: 'pi pi-question-circle' },
  ];
}
