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

import { shellSocketUrl } from './pod-shell-dialog.component';

describe('shellSocketUrl', () => {
  it('uses the page host and the secure scheme when the page is https', () => {
    expect(shellSocketUrl({ protocol: 'http:', host: 'localhost:8090' }, 'shop', 'web-1', 'app'))
      .toBe('ws://localhost:8090/ws/shell?namespace=shop&pod=web-1&container=app');
    expect(shellSocketUrl({ protocol: 'https:', host: 'kube.example' }, 'shop', 'web-1'))
      .toBe('wss://kube.example/ws/shell?namespace=shop&pod=web-1');
  });
});
