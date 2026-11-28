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

import { TopologyLink, TopologyNode } from '../model/topology';

export interface Point {
  x: number;
  y: number;
}

export interface LayoutOptions {
  originX: number;
  originY: number;
  columnGap: number;
  rowHeight: number;
}

const DEFAULT_OPTIONS: LayoutOptions = {
  originX: 60,
  originY: 60,
  columnGap: 210,
  rowHeight: 135
};

/**
 * Columns, left to right: RBAC and policies, Ingress / VirtualService, Services and custom resources,
 * workloads, their containers, then configuration and volumes.
 * Arrow direction is never changed by the layout: it always follows the designer semantics.
 */
const COLUMN_BY_KIND: Record<string, number> = {
  rolebinding: 0,
  role: 1,
  serviceaccount: 1,
  hpa: 1,
  pdb: 1,
  networkpolicy: 1,
  ingress: 2,
  virtualservice: 2,
  service: 3,
  cr: 3,
  cronjob: 4,
  deployment: 4,
  statefulset: 4,
  daemonset: 4,
  job: 4,
  pod: 4,
  container: 5,
  configmap: 6,
  secret: 6,
  pvc: 6
};
const WORKLOAD_COLUMN = 4;
const CONTAINER_COLUMN = 5;

const WORKLOAD_ORDER: Record<string, number> = {
  deployment: 0,
  statefulset: 1,
  daemonset: 2,
  cronjob: 3,
  job: 4,
  pod: 5
};

/**
 * Deterministic layered layout of a namespace topology.
 * Workloads drive the vertical order; every other column is placed at the barycenter
 * of the nodes it is linked to, so most arrows stay short and horizontal.
 */
export function layoutTopology(
  nodes: TopologyNode[],
  links: TopologyLink[],
  options: Partial<LayoutOptions> = {}
): Map<string, Point> {
  const opts = { ...DEFAULT_OPTIONS, ...options };
  const rows = new Map<string, number>();
  const neighbours = buildNeighbours(links);
  const byColumn = new Map<number, TopologyNode[]>();
  nodes.forEach(node => {
    const column = COLUMN_BY_KIND[node.kind] ?? 6;
    const list = byColumn.get(column) ?? [];
    list.push(node);
    byColumn.set(column, list);
  });

  placeWorkloads(byColumn.get(WORKLOAD_COLUMN) ?? [], byColumn.get(CONTAINER_COLUMN) ?? [], links, rows);
  placeByBarycenter(byColumn.get(3) ?? [], neighbours, rows);
  placeByBarycenter(byColumn.get(2) ?? [], neighbours, rows);
  placeByBarycenter(byColumn.get(6) ?? [], neighbours, rows);
  const column1 = byColumn.get(1) ?? [];
  placeByBarycenter(column1.filter(node => node.kind !== 'role'), neighbours, rows);
  placeByBarycenter(byColumn.get(0) ?? [], neighbours, rows);
  placeByBarycenter(column1, neighbours, rows);
  // Containers of workloads that were not laid out with their owner (should not happen) end up at the bottom.
  placeByBarycenter((byColumn.get(CONTAINER_COLUMN) ?? []).filter(node => !rows.has(node.id)), neighbours, rows);

  const usedColumns = Array.from(byColumn.keys()).sort((a, b) => a - b);
  const columnX = new Map<number, number>();
  usedColumns.forEach((column, index) => columnX.set(column, opts.originX + index * opts.columnGap));

  const positions = new Map<string, Point>();
  nodes.forEach(node => {
    const column = COLUMN_BY_KIND[node.kind] ?? 6;
    positions.set(node.id, {
      x: columnX.get(column) ?? opts.originX,
      y: Math.round(opts.originY + (rows.get(node.id) ?? 0) * opts.rowHeight)
    });
  });
  return positions;
}

function buildNeighbours(links: TopologyLink[]): Map<string, string[]> {
  const neighbours = new Map<string, string[]>();
  const add = (a: string, b: string) => {
    const list = neighbours.get(a) ?? [];
    list.push(b);
    neighbours.set(a, list);
  };
  links.forEach(link => {
    add(link.from, link.to);
    add(link.to, link.from);
  });
  return neighbours;
}

function placeWorkloads(workloads: TopologyNode[], containers: TopologyNode[], links: TopologyLink[], rows: Map<string, number>): void {
  const exposedBy = new Map<string, string>();
  links.filter(link => link.type === 'Expose' && link.from.startsWith('service/')).forEach(link => {
    const current = exposedBy.get(link.to);
    if (!current || link.from < current) {
      exposedBy.set(link.to, link.from);
    }
  });
  const ownedJobs = new Map<string, TopologyNode[]>();
  const jobOwner = new Set<string>();
  // Only CronJob → Job ownership groups rows: other owners (custom resources) live in another column.
  links.filter(link => link.type === 'Owns' && link.from.startsWith('cronjob/')).forEach(link => {
    const job = workloads.find(node => node.id === link.to);
    if (job) {
      const list = ownedJobs.get(link.from) ?? [];
      list.push(job);
      ownedJobs.set(link.from, list);
      jobOwner.add(job.id);
    }
  });
  const containersOf = new Map<string, TopologyNode[]>();
  containers.forEach(container => {
    if (!container.owner) {
      return;
    }
    const list = containersOf.get(container.owner) ?? [];
    list.push(container);
    containersOf.set(container.owner, list);
  });

  const ordered = workloads
    .filter(node => !jobOwner.has(node.id))
    .sort((a, b) => {
      const serviceA = exposedBy.get(a.id) ?? '￿';
      const serviceB = exposedBy.get(b.id) ?? '￿';
      return serviceA.localeCompare(serviceB)
        || (WORKLOAD_ORDER[a.kind] ?? 9) - (WORKLOAD_ORDER[b.kind] ?? 9)
        || a.name.localeCompare(b.name);
    })
    .flatMap(node => [node, ...(ownedJobs.get(node.id) ?? []).sort((a, b) => a.name.localeCompare(b.name))]);

  let cursor = 0;
  ordered.forEach(workload => {
    const own = containersOf.get(workload.id) ?? [];
    const band = Math.max(1, own.length);
    rows.set(workload.id, cursor + (band - 1) / 2);
    own.forEach((container, index) => rows.set(container.id, cursor + index));
    cursor += band + 0.25;
  });
}

function placeByBarycenter(column: TopologyNode[], neighbours: Map<string, string[]>, rows: Map<string, number>): void {
  if (!column.length) {
    return;
  }
  const desired = column.map(node => {
    const placed = (neighbours.get(node.id) ?? []).filter(id => rows.has(id)).map(id => rows.get(id)!);
    const target = placed.length ? placed.reduce((sum, row) => sum + row, 0) / placed.length : Number.POSITIVE_INFINITY;
    return { node, target };
  });
  desired.sort((a, b) => a.target - b.target || a.node.name.localeCompare(b.node.name));
  let next = 0;
  desired.forEach(({ node, target }) => {
    const row = Number.isFinite(target) ? Math.max(target, next) : next;
    rows.set(node.id, row);
    next = row + 1;
  });
}
