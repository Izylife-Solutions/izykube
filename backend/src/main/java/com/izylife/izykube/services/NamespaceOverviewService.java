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

package com.izylife.izykube.services;

import com.izylife.izykube.configuration.ViewerProperties;
import com.izylife.izykube.dto.kube.NamespaceOverviewDTO;
import com.izylife.izykube.dto.kube.NamespaceSummaryDTO;
import com.izylife.izykube.services.topology.PodHealth;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.KubernetesResourceList;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.dsl.MixedOperation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Rows of the namespace grid: the visible namespaces with pod and workload counts.
 * In cluster scope each kind is listed once across all namespaces, not once per namespace.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class NamespaceOverviewService {

    private final KubernetesClient kubernetesClient;
    private final NamespaceAccess namespaceAccess;
    private final ViewerProperties viewerProperties;

    public List<NamespaceOverviewDTO> overview() {
        List<NamespaceSummaryDTO> namespaces = namespaceAccess.visibleNamespaces();
        List<Pod> pods = list("pods", c -> c.pods());
        Map<String, int[]> podCounts = new HashMap<>();
        if (pods != null) {
            for (Pod pod : pods) {
                if ("Succeeded".equalsIgnoreCase(PodHealth.phase(pod))) {
                    continue;
                }
                int[] counts = podCounts.computeIfAbsent(pod.getMetadata().getNamespace(), ns -> new int[3]);
                counts[0]++;
                if (PodHealth.isReady(pod)) {
                    counts[1]++;
                }
                if (!PodHealth.failureReason(pod).isEmpty()) {
                    counts[2]++;
                }
            }
        }
        Map<String, Integer> workloads = new HashMap<>();
        boolean workloadsKnown = count(workloads, list("deployments", c -> c.apps().deployments()))
                & count(workloads, list("statefulsets", c -> c.apps().statefulSets()))
                & count(workloads, list("daemonsets", c -> c.apps().daemonSets()))
                & count(workloads, list("cronjobs", c -> c.batch().v1().cronjobs()));
        return namespaces.stream().map(ns -> {
            int[] counts = podCounts.getOrDefault(ns.name(), new int[3]);
            return new NamespaceOverviewDTO(ns.name(), ns.phase(), ns.home(), ns.created(),
                    pods == null ? null : counts[0],
                    pods == null ? null : counts[1],
                    pods == null ? null : counts[2],
                    workloadsKnown ? workloads.getOrDefault(ns.name(), 0) : null);
        }).toList();
    }

    private static boolean count(Map<String, Integer> counts, List<? extends HasMetadata> items) {
        if (items == null) {
            return false;
        }
        items.forEach(item -> counts.merge(item.getMetadata().getNamespace(), 1, Integer::sum));
        return true;
    }

    /** All objects of a kind in the visible scope, or null when they cannot be listed. */
    private <T extends HasMetadata> List<T> list(String resource,
                                                 Function<KubernetesClient, MixedOperation<T, ? extends KubernetesResourceList<T>, ?>> operation) {
        try {
            MixedOperation<T, ? extends KubernetesResourceList<T>, ?> op = operation.apply(kubernetesClient);
            KubernetesResourceList<T> list = viewerProperties.isClusterScope()
                    ? op.inAnyNamespace().list()
                    : op.inNamespace(viewerProperties.getNamespace()).list();
            return list.getItems();
        } catch (KubernetesClientException ex) {
            log.warn("Unable to list {} for the namespace overview: {}", resource, ex.getMessage());
            return null;
        }
    }
}
