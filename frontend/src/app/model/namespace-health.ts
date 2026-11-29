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

import { NamespaceOverview } from './topology';

/** Status colors (fixed, never reused for anything else). They always ship with an icon and a label. */
export const STATUS_COLORS = {
  good: '#0ca30c',
  warning: '#fab219',
  critical: '#d03b3b',
} as const;

export type NamespaceHealth = 'failing' | 'progress' | 'ok' | 'empty' | 'unknown';

export interface HealthSegment {
  key: 'ready' | 'starting' | 'failing';
  label: string;
  icon: string;
  color: string;
  value: number;
}

export function namespaceHealth(ns: Pick<NamespaceOverview, 'pods' | 'readyPods' | 'failingPods'>): NamespaceHealth {
  if (ns.pods === null) {
    return 'unknown';
  }
  if ((ns.failingPods ?? 0) > 0) {
    return 'failing';
  }
  if (ns.pods === 0) {
    return 'empty';
  }
  return (ns.readyPods ?? 0) < ns.pods ? 'progress' : 'ok';
}

/** Pods split into ready, not ready yet, failing (failing pods are never ready). */
export function podSegments(pods: number, readyPods: number, failingPods: number): HealthSegment[] {
  const starting = Math.max(0, pods - readyPods - failingPods);
  return [
    { key: 'ready', label: 'Ready', icon: 'pi-check-circle', color: STATUS_COLORS.good, value: readyPods },
    { key: 'starting', label: 'Not ready', icon: 'pi-sync', color: STATUS_COLORS.warning, value: starting },
    { key: 'failing', label: 'Failing', icon: 'pi-exclamation-triangle', color: STATUS_COLORS.critical, value: failingPods },
  ];
}

export function namespaceSegments(ns: NamespaceOverview): HealthSegment[] {
  return podSegments(ns.pods ?? 0, ns.readyPods ?? 0, ns.failingPods ?? 0);
}

/** Problems first (failing, then not ready), then by name. */
export function compareByHealth(a: NamespaceOverview, b: NamespaceOverview): number {
  const rank: Record<NamespaceHealth, number> = { failing: 0, progress: 1, ok: 2, empty: 3, unknown: 4 };
  return rank[namespaceHealth(a)] - rank[namespaceHealth(b)] || a.name.localeCompare(b.name);
}

export function age(created: string | null): string {
  if (!created) {
    return '–';
  }
  const seconds = Math.max(0, (Date.now() - new Date(created).getTime()) / 1000);
  if (seconds >= 86400) {
    return `${Math.floor(seconds / 86400)}d`;
  }
  if (seconds >= 3600) {
    return `${Math.floor(seconds / 3600)}h`;
  }
  return `${Math.floor(seconds / 60)}m`;
}
