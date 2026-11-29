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

import { ChangeDetectionStrategy, Component, Input, OnChanges } from '@angular/core';
import { HealthSegment } from '../../model/namespace-health';

interface Arc {
  segment: HealthSegment;
  dash: string;
  offset: number;
}

/**
 * Ring split into status segments, with a 2px gap between them. The center shows the headline
 * (e.g. 3/4 ready); hovering a segment shows that segment's count and label instead.
 */
@Component({
  selector: 'app-donut',
  templateUrl: './donut.component.html',
  styleUrls: ['./donut.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DonutComponent implements OnChanges {
  @Input() segments: HealthSegment[] = [];
  @Input() size = 120;
  @Input() thickness = 12;
  @Input() centerValue = '';
  @Input() centerLabel = '';
  /** Accessible summary of the whole ring. */
  @Input() ariaLabel = '';

  arcs: Arc[] = [];
  hovered: HealthSegment | null = null;

  get radius(): number {
    return (this.size - this.thickness) / 2;
  }

  get circumference(): number {
    return 2 * Math.PI * this.radius;
  }

  ngOnChanges(): void {
    const total = this.segments.reduce((sum, segment) => sum + Math.max(0, segment.value), 0);
    const visible = this.segments.filter(segment => segment.value > 0);
    const gap = visible.length > 1 ? 2 : 0;
    let start = 0;
    this.arcs = total === 0 ? [] : visible.map(segment => {
      const length = (segment.value / total) * this.circumference;
      const drawn = Math.max(0.5, length - gap);
      const arc = { segment, dash: `${drawn} ${this.circumference - drawn}`, offset: -start };
      start += length;
      return arc;
    });
    if (this.hovered && !visible.includes(this.hovered)) {
      this.hovered = null;
    }
  }

  trackByKey(_: number, arc: Arc): string {
    return arc.segment.key;
  }
}
