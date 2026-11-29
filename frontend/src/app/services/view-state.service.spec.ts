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

import { ViewStateService } from './view-state.service';

describe('ViewStateService', () => {
  it('starts on the dashboard and returns there from a diagram opened from it', () => {
    const view = new ViewStateService();
    expect(view.current.view).toBe('dashboard');

    view.openDiagram('shop');
    expect(view.current).toEqual({ view: 'diagram', namespace: 'shop', previous: 'dashboard' });

    view.back();
    expect(view.current).toEqual({ view: 'dashboard', namespace: null, previous: 'dashboard' });
  });

  it('keeps the page of origin when another diagram is opened', () => {
    const view = new ViewStateService();
    view.show('namespaces');
    view.openDiagram('shop');
    view.openDiagram('web');

    expect(view.current.previous).toBe('namespaces');
  });
});
