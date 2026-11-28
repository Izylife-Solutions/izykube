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

/**
 * Lists the namespaces of the connected cluster: each one opens its own live diagram.
 */
@Component({
  selector: 'app-sidebar',
  templateUrl: './sidebar.component.html',
  styleUrls: ['./sidebar.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SidebarComponent {
  @Input() collapsed = false;
  @Input() namespaces: string[] = [];
  @Input() activeNamespace: string | null = null;
  @Input() loading = false;
  @Input() error: string | null = null;

  @Output() selectNamespace = new EventEmitter<string>();
  @Output() reload = new EventEmitter<void>();
  @Output() collapseChange = new EventEmitter<boolean>();

  filter = '';

  readonly expandSidebarLabel = $localize`:@@sidebar.expandSidebar:Expand sidebar`;
  readonly collapseSidebarLabel = $localize`:@@sidebar.collapseSidebar:Collapse sidebar`;
  readonly expandLabel = $localize`:@@common.expand:Expand`;
  readonly collapseLabel = $localize`:@@common.collapse:Collapse`;

  get filteredNamespaces(): string[] {
    const text = this.filter.trim().toLowerCase();
    return text ? this.namespaces.filter(ns => ns.toLowerCase().includes(text)) : this.namespaces;
  }

  isSystemNamespace(namespace: string): boolean {
    return namespace.startsWith('kube-') || namespace.endsWith('-system');
  }

  toggleCollapse(): void {
    this.collapseChange.emit(!this.collapsed);
  }

  trackByName(_: number, name: string): string {
    return name;
  }
}
