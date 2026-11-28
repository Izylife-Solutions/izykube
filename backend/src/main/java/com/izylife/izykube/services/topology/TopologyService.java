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

package com.izylife.izykube.services.topology;

import com.izylife.izykube.dto.topology.TopologyDTO;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Reads one namespace from the cluster and builds its live diagram.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class TopologyService {

    private final KubernetesClient kubernetesClient;

    public TopologyDTO getTopology(String namespace) {
        return TopologyBuilder.build(readSnapshot(namespace), Instant.now());
    }

    NamespaceSnapshot readSnapshot(String namespace) {
        List<String> warnings = new ArrayList<>();
        var client = kubernetesClient;
        return new NamespaceSnapshot(
                namespace,
                read("pods", warnings, () -> client.pods().inNamespace(namespace).list().getItems()),
                read("replicasets", warnings, () -> client.apps().replicaSets().inNamespace(namespace).list().getItems()),
                read("deployments", warnings, () -> client.apps().deployments().inNamespace(namespace).list().getItems()),
                read("statefulsets", warnings, () -> client.apps().statefulSets().inNamespace(namespace).list().getItems()),
                read("daemonsets", warnings, () -> client.apps().daemonSets().inNamespace(namespace).list().getItems()),
                read("jobs", warnings, () -> client.batch().v1().jobs().inNamespace(namespace).list().getItems()),
                read("cronjobs", warnings, () -> client.batch().v1().cronjobs().inNamespace(namespace).list().getItems()),
                read("services", warnings, () -> client.services().inNamespace(namespace).list().getItems()),
                read("configmaps", warnings, () -> client.configMaps().inNamespace(namespace).list().getItems()),
                read("secrets", warnings, () -> client.secrets().inNamespace(namespace).list().getItems()),
                read("persistentvolumeclaims", warnings, () -> client.persistentVolumeClaims().inNamespace(namespace).list().getItems()),
                read("serviceaccounts", warnings, () -> client.serviceAccounts().inNamespace(namespace).list().getItems()),
                read("roles", warnings, () -> client.rbac().roles().inNamespace(namespace).list().getItems()),
                read("rolebindings", warnings, () -> client.rbac().roleBindings().inNamespace(namespace).list().getItems()),
                read("ingresses", warnings, () -> client.network().v1().ingresses().inNamespace(namespace).list().getItems()),
                readVirtualServices(namespace, warnings),
                read("horizontalpodautoscalers", warnings, () -> client.autoscaling().v2().horizontalPodAutoscalers().inNamespace(namespace).list().getItems()),
                read("poddisruptionbudgets", warnings, () -> client.policy().v1().podDisruptionBudget().inNamespace(namespace).list().getItems()),
                read("networkpolicies", warnings, () -> client.network().v1().networkPolicies().inNamespace(namespace).list().getItems()),
                warnings
        );
    }

    /**
     * Istio is optional: when its CRDs are not installed there is simply nothing to draw.
     */
    private List<GenericKubernetesResource> readVirtualServices(String namespace, List<String> warnings) {
        for (String version : List.of("v1", "v1beta1", "v1alpha3")) {
            ResourceDefinitionContext context = new ResourceDefinitionContext.Builder()
                    .withGroup("networking.istio.io")
                    .withVersion(version)
                    .withKind("VirtualService")
                    .withPlural("virtualservices")
                    .withNamespaced(true)
                    .build();
            try {
                return kubernetesClient.genericKubernetesResources(context).inNamespace(namespace).list().getItems();
            } catch (KubernetesClientException ex) {
                if (ex.getCode() == 403) {
                    warnings.add("No permission to list virtualservices");
                    return List.of();
                }
                // 404: this API version (or Istio) is not installed, try the next one.
            }
        }
        return List.of();
    }

    /**
     * A missing permission on one resource type must not hide the rest of the namespace:
     * the diagram is drawn with what can be read and the gap is reported as a warning.
     */
    private <T> List<T> read(String resource, List<String> warnings, Supplier<List<T>> reader) {
        try {
            List<T> items = reader.get();
            return items == null ? List.of() : items;
        } catch (KubernetesClientException ex) {
            log.warn("Unable to list {}: {}", resource, ex.getMessage());
            warnings.add(ex.getCode() == 403
                    ? "No permission to list " + resource
                    : "Unable to list " + resource + ": " + ex.getMessage());
            return List.of();
        }
    }
}
