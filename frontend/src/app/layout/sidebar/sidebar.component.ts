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

const COLLAPSED_KEY = 'izykube.sidebar.collapsed';

/** Side menu: Dashboard (donuts), Namespaces (table), Help, and the diagram being shown. */
@Component({
  selector: 'app-sidebar',
  templateUrl: './sidebar.component.html',
  styleUrls: ['./sidebar.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SidebarComponent {
  @Input() view: View = 'dashboard';
  /** Namespace shown by the diagram view, if any. */
  @Input() namespace: string | null = null;
  @Output() navigate = new EventEmitter<MenuView>();

  collapsed = readCollapsed();

  readonly menu: { view: MenuView; label: string; hint: string; icon: string }[] = [
    { view: 'dashboard', label: 'Dashboard', hint: 'Donuts per namespace', icon: 'pi pi-chart-pie' },
    { view: 'namespaces', label: 'Namespaces', hint: 'Table of namespaces', icon: 'pi pi-list' },
    { view: 'help', label: 'Help', hint: 'Shortcuts and install', icon: 'pi pi-question-circle' },
  ];

  toggle(): void {
    this.collapsed = !this.collapsed;
    try {
      localStorage.setItem(COLLAPSED_KEY, String(this.collapsed));
    } catch {
      // storage unavailable: keep the state for this page only
    }
  }
}

function readCollapsed(): boolean {
  try {
    return localStorage.getItem(COLLAPSED_KEY) === 'true';
  } catch {
    return false;
  }
}
