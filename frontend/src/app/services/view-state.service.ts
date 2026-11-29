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

import { Injectable } from '@angular/core';
import { BehaviorSubject } from 'rxjs';

/** Pages of the dashboard. The namespace being diagrammed is state, not part of the URL. */
export type View = 'dashboard' | 'namespaces' | 'help' | 'diagram';

export interface ViewState {
  view: View;
  /** Namespace shown by the diagram view. */
  namespace: string | null;
  /** Page to go back to from the diagram. */
  previous: Exclude<View, 'diagram'>;
}

@Injectable({ providedIn: 'root' })
export class ViewStateService {
  private readonly state = new BehaviorSubject<ViewState>({ view: 'dashboard', namespace: null, previous: 'dashboard' });
  readonly state$ = this.state.asObservable();

  get current(): ViewState {
    return this.state.value;
  }

  show(view: Exclude<View, 'diagram'>): void {
    this.state.next({ view, namespace: null, previous: view });
  }

  openDiagram(namespace: string): void {
    const current = this.state.value;
    const previous = current.view === 'diagram' ? current.previous : current.view;
    this.state.next({ view: 'diagram', namespace, previous });
  }

  back(): void {
    this.show(this.state.value.previous);
  }
}
