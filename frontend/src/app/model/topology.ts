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

export type TopologyKind =
  | 'service'
  | 'deployment'
  | 'statefulset'
  | 'daemonset'
  | 'cronjob'
  | 'job'
  | 'pod'
  | 'container'
  | 'configmap'
  | 'secret'
  | 'pvc'
  | 'serviceaccount'
  | 'role'
  | 'rolebinding'
  | 'ingress'
  | 'virtualservice'
  | 'hpa'
  | 'pdb'
  | 'networkpolicy'
  | 'cr';

/**
 * Relationship types drawn by the live diagram.
 * Expose, Use, Container, serviceAccountBinding and appliesTo keep the designer semantics;
 * Owns marks a controller that creates another object (CronJob → Job).
 */
export type TopologyLinkType = 'Expose' | 'Use' | 'Container' | 'serviceAccountBinding' | 'appliesTo' | 'Owns';

export interface TopologyNode {
  id: string;
  kind: TopologyKind;
  name: string;
  status: string;
  healthy: boolean;
  reason?: string | null;
  replicas?: number | null;
  readyReplicas?: number | null;
  detail?: string | null;
  role?: string | null;
  owner?: string | null;
  /** Activity indicator: rolling out, pods starting or terminating, job running. */
  active: boolean;
  hasPods: boolean;
}

export interface TopologyLink {
  id: string;
  from: string;
  to: string;
  type: TopologyLinkType;
}

export interface Topology {
  namespace: string;
  generatedAt: string;
  nodes: TopologyNode[];
  links: TopologyLink[];
  warnings: string[];
}

export interface PodSummary {
  name: string;
  namespace: string;
  status: string;
  ready: string;
  restarts: number;
  node: string;
  age: string;
}

export interface ViewerInfo {
  namespace: string;
}

/** Kind used by the API for the object behind a node (containers resolve to their owner). */
export function apiKindOf(node: TopologyNode): string {
  return node.kind;
}

/** Splits a node id such as `deployment/web` into kind and name. */
export function parseNodeId(id: string): { kind: string; name: string } {
  const index = id.indexOf('/');
  return index < 0 ? { kind: id, name: id } : { kind: id.substring(0, index), name: id.substring(index + 1) };
}
