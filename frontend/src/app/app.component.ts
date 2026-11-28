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

import { Component, OnDestroy, OnInit } from '@angular/core';
import { NavigationEnd, Router } from '@angular/router';
import { Subscription, filter } from 'rxjs';
import { KubeExplorerService } from './services/kube-explorer.service';

@Component({
  selector: 'app-root',
  templateUrl: './app.component.html',
  styleUrls: ['./app.component.scss']
})
export class AppComponent implements OnInit, OnDestroy {

  title = 'Izykube';
  sidebarCollapsed = false;
  namespaces: string[] = [];
  namespacesLoading = false;
  namespacesError: string | null = null;
  activeNamespace: string | null = null;
  connected: boolean | null = null;
  readOnly = false;
  private routeSub?: Subscription;

  constructor(private router: Router, private kube: KubeExplorerService) {}

  ngOnInit(): void {
    this.routeSub = this.router.events.pipe(
      filter((event): event is NavigationEnd => event instanceof NavigationEnd)
    ).subscribe(event => this.activeNamespace = this.extractNamespace(event.urlAfterRedirects || event.url));
    this.kube.getCapabilities().subscribe({ next: capabilities => this.readOnly = capabilities.readOnly, error: () => undefined });
    this.loadNamespaces();
  }

  ngOnDestroy(): void {
    this.routeSub?.unsubscribe();
  }

  loadNamespaces(): void {
    this.namespacesLoading = true;
    this.kube.getNamespaces().subscribe({
      next: namespaces => {
        this.namespaces = namespaces;
        this.namespacesError = null;
        this.namespacesLoading = false;
        this.connected = true;
      },
      error: error => {
        this.namespacesLoading = false;
        this.connected = false;
        this.namespacesError = error?.error?.message || 'Unable to list namespaces.';
      }
    });
  }

  openNamespace(namespace: string): void {
    this.router.navigate(['/namespaces', namespace]);
  }

  handleSidebarCollapseChange(collapsed: boolean): void {
    this.sidebarCollapsed = collapsed;
  }

  private extractNamespace(url: string): string | null {
    const match = url.split('?')[0].match(/^\/namespaces\/([^/]+)/);
    if (!match?.[1]) {
      return null;
    }
    try {
      return decodeURIComponent(match[1]);
    } catch {
      return match[1];
    }
  }
}
