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

package com.izylife.izykube.dto.kube;

/**
 * One row of the namespace grid. Counts are null when they could not be read.
 *
 * @param pods        pods that are not completed (Succeeded)
 * @param readyPods   pods whose Ready condition is True
 * @param failingPods pods in a failure state (CrashLoopBackOff, ImagePullBackOff, Failed, Unschedulable…)
 * @param workloads   Deployments, StatefulSets, DaemonSets and CronJobs
 */
public record NamespaceOverviewDTO(
        String name,
        String phase,
        boolean home,
        String created,
        Integer pods,
        Integer readyPods,
        Integer failingPods,
        Integer workloads
) {
}
