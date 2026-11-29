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

import { podSegments } from '../../model/namespace-health';
import { DonutComponent } from './donut.component';

describe('DonutComponent', () => {
  it('draws one arc per non-empty segment, leaving a gap between them', () => {
    const donut = new DonutComponent();
    donut.segments = podSegments(4, 2, 1);
    donut.ngOnChanges();

    expect(donut.arcs.map(arc => arc.segment.key)).toEqual(['ready', 'starting', 'failing']);
    const drawn = donut.arcs.map(arc => Number(arc.dash.split(' ')[0]));
    const total = drawn.reduce((sum, length) => sum + length, 0);
    expect(total).toBeCloseTo(donut.circumference - 3 * 2, 5);
  });

  it('draws only the track when there are no pods', () => {
    const donut = new DonutComponent();
    donut.segments = podSegments(0, 0, 0);
    donut.ngOnChanges();

    expect(donut.arcs).toEqual([]);
  });
});
