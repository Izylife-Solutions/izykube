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

package com.izylife.izykube.dto.topology;

/**
 * One block of the live diagram.
 *
 * @param id            stable identifier inside the namespace, e.g. {@code deployment/web}
 * @param kind          lower-case kind: service, deployment, statefulset, daemonset, cronjob, job,
 *                      pod, container, configmap, secret, pvc, serviceaccount, role, rolebinding
 * @param name          object name (container name for containers)
 * @param status        short human status, e.g. {@code 2/3 ready}, {@code Bound}, {@code CrashLoopBackOff}
 * @param healthy       false when the object needs attention
 * @param reason        why the object is unhealthy, if known
 * @param replicas      desired replicas for workloads
 * @param readyReplicas ready replicas for workloads
 * @param detail        secondary information shown as tooltip (type, image, schedule...)
 * @param role          container role (MAIN, INIT, SIDECAR) or RBAC variant (ClusterRole, ClusterRoleBinding)
 * @param owner         id of the owning node for containers
 * @param active        activity indicator: the object is changing right now (rollout, pods starting or
 *                      terminating, job running)
 * @param hasPods       whether the pods behind this node can be listed
 */
public record TopologyNodeDTO(
        String id,
        String kind,
        String name,
        String status,
        boolean healthy,
        String reason,
        Integer replicas,
        Integer readyReplicas,
        String detail,
        String role,
        String owner,
        boolean active,
        boolean hasPods
) {
}
