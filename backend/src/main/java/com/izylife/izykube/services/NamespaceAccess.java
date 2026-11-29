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
import com.izylife.izykube.dto.kube.NamespaceSummaryDTO;
import io.fabric8.kubernetes.api.model.Namespace;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The single place that decides which namespaces can be diagrammed. Every API call that takes a
 * namespace goes through {@link #require(String)}, so a namespace that is not listed by
 * {@link #visibleNamespaces()} can never be read, whatever the request asks for.
 * <p>
 * In namespace scope only the home namespace is visible. In cluster scope every namespace is.
 * Per-user filtering (namespaces granted by the signed-in user's credential) plugs in here.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class NamespaceAccess {

    /** RFC 1123 label, the format of a namespace name. */
    private static final Pattern NAMESPACE_NAME = Pattern.compile("[a-z0-9]([-a-z0-9]{0,61}[a-z0-9])?");

    private final KubernetesClient kubernetesClient;
    private final ViewerProperties viewerProperties;

    public List<NamespaceSummaryDTO> visibleNamespaces() {
        String home = viewerProperties.getNamespace();
        if (!viewerProperties.isClusterScope()) {
            return List.of(new NamespaceSummaryDTO(home, "Active", true, null));
        }
        try {
            return kubernetesClient.namespaces().list().getItems().stream()
                    .map(namespace -> summary(namespace, home))
                    .filter(Objects::nonNull)
                    .sorted(Comparator.comparing(NamespaceSummaryDTO::home).reversed()
                            .thenComparing(NamespaceSummaryDTO::name))
                    .toList();
        } catch (KubernetesClientException ex) {
            // Cluster scope without the ClusterRole (e.g. installed with the namespace manifest).
            log.warn("Unable to list namespaces, showing only {}: {}", home, ex.getMessage());
            return List.of(new NamespaceSummaryDTO(home, "Active", true, null));
        }
    }

    /**
     * Returns the namespace if it may be diagrammed, otherwise throws
     * {@link KubernetesExplorerService.ResourceNotFoundException} (the same answer for a namespace
     * that does not exist and for one that is not visible, so names are not disclosed).
     */
    public String require(String namespace) {
        String name = namespace == null ? "" : namespace.trim();
        if (!NAMESPACE_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid namespace name: " + namespace);
        }
        if (name.equals(viewerProperties.getNamespace())) {
            return name;
        }
        if (viewerProperties.isClusterScope() && exists(name)) {
            return name;
        }
        throw new KubernetesExplorerService.ResourceNotFoundException("Namespace " + name + " not found");
    }

    private boolean exists(String name) {
        try {
            return kubernetesClient.namespaces().withName(name).get() != null;
        } catch (KubernetesClientException ex) {
            log.warn("Unable to read namespace {}: {}", name, ex.getMessage());
            return false;
        }
    }

    private static NamespaceSummaryDTO summary(Namespace namespace, String home) {
        if (namespace.getMetadata() == null || namespace.getMetadata().getName() == null) {
            return null;
        }
        String name = namespace.getMetadata().getName();
        String phase = namespace.getStatus() != null && namespace.getStatus().getPhase() != null
                ? namespace.getStatus().getPhase() : "Active";
        return new NamespaceSummaryDTO(name, phase, name.equals(home), namespace.getMetadata().getCreationTimestamp());
    }
}
