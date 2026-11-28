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
import { layoutTopology } from './topology-layout';

function node(id: string, kind: any, owner?: string): TopologyNode {
  return { id, kind, name: id.split('/').pop()!, status: '', healthy: true, restartable: false, hasPods: false, owner };
}

function link(from: string, to: string, type: any): TopologyLink {
  return { id: `${type}:${from}->${to}`, from, to, type };
}

describe('layoutTopology', () => {
  it('orders columns along the arrows and keeps containers next to their workload', () => {
    const nodes = [
      node('service/web', 'service'),
      node('deployment/web', 'deployment'),
      node('container/deployment/web/app', 'container', 'deployment/web'),
      node('container/deployment/web/proxy', 'container', 'deployment/web'),
      node('configmap/web', 'configmap')
    ];
    const links = [
      link('service/web', 'deployment/web', 'Expose'),
      link('deployment/web', 'container/deployment/web/app', 'Container'),
      link('deployment/web', 'container/deployment/web/proxy', 'Container'),
      link('configmap/web', 'deployment/web', 'Expose')
    ];

    const positions = layoutTopology(nodes, links, { originX: 0, originY: 0, columnGap: 100, rowHeight: 100 });

    expect(positions.get('service/web')!.x).toBe(0);
    expect(positions.get('deployment/web')!.x).toBe(100);
    expect(positions.get('container/deployment/web/app')!.x).toBe(200);
    expect(positions.get('configmap/web')!.x).toBe(300);
    expect(positions.get('container/deployment/web/app')!.y).toBe(0);
    expect(positions.get('container/deployment/web/proxy')!.y).toBe(100);
    expect(positions.get('deployment/web')!.y).toBe(50);
    expect(positions.get('service/web')!.y).toBe(50);
  });

  it('never stacks two nodes of the same column on the same row', () => {
    const nodes = [
      node('deployment/a', 'deployment'),
      node('configmap/x', 'configmap'),
      node('configmap/y', 'configmap'),
      node('configmap/z', 'configmap')
    ];
    const links = [link('configmap/x', 'deployment/a', 'Expose'), link('configmap/y', 'deployment/a', 'Expose')];

    const positions = layoutTopology(nodes, links, { originX: 0, originY: 0, columnGap: 100, rowHeight: 100 });
    const ys = ['configmap/x', 'configmap/y', 'configmap/z'].map(id => positions.get(id)!.y);

    expect(new Set(ys).size).toBe(3);
  });

  it('keeps workloads owned by a custom resource on their own row', () => {
    const nodes = [
      node('deployment/api', 'deployment'),
      node('statefulset/db', 'statefulset'),
      node('cr/Cluster/db', 'cr')
    ];
    const links = [link('cr/Cluster/db', 'statefulset/db', 'Owns')];

    const positions = layoutTopology(nodes, links, { originX: 0, originY: 0, columnGap: 100, rowHeight: 100 });

    expect(positions.get('statefulset/db')!.y).not.toBe(positions.get('deployment/api')!.y);
    expect(positions.get('cr/Cluster/db')!.y).toBe(positions.get('statefulset/db')!.y);
  });
});
