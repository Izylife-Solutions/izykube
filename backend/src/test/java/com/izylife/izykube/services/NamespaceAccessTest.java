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
import io.fabric8.kubernetes.api.model.NamespaceBuilder;
import io.fabric8.kubernetes.api.model.NamespaceList;
import io.fabric8.kubernetes.api.model.NamespaceListBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.dsl.NonNamespaceOperation;
import io.fabric8.kubernetes.client.dsl.Resource;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class NamespaceAccessTest {

    private final KubernetesClient client = mock(KubernetesClient.class);
    private final NonNamespaceOperation<Namespace, NamespaceList, Resource<Namespace>> namespaces = mock(NonNamespaceOperation.class);

    private NamespaceAccess access(String scope) {
        return new NamespaceAccess(client, new ViewerProperties("izykube", scope, client));
    }

    private static Namespace namespace(String name, String phase) {
        return new NamespaceBuilder().withNewMetadata().withName(name).endMetadata()
                .withNewStatus().withPhase(phase).endStatus().build();
    }

    @Test
    void namespaceScopeOnlyShowsAndAllowsTheHomeNamespace() {
        NamespaceAccess access = access("namespace");

        assertThat(access.visibleNamespaces()).containsExactly(new NamespaceSummaryDTO("izykube", "Active", true, null));
        assertThat(access.require("izykube")).isEqualTo("izykube");
        assertThatThrownBy(() -> access.require("kube-system"))
                .isInstanceOf(KubernetesExplorerService.ResourceNotFoundException.class);
        verifyNoInteractions(client);
    }

    @Test
    void clusterScopeListsEveryNamespaceWithTheHomeOneFirst() {
        when(client.namespaces()).thenReturn(namespaces);
        when(namespaces.list()).thenReturn(new NamespaceListBuilder()
                .withItems(namespace("shop", "Active"), namespace("izykube", "Active"), namespace("old", "Terminating"))
                .build());

        assertThat(access("cluster").visibleNamespaces()).containsExactly(
                new NamespaceSummaryDTO("izykube", "Active", true, null),
                new NamespaceSummaryDTO("old", "Terminating", false, null),
                new NamespaceSummaryDTO("shop", "Active", false, null));
    }

    @Test
    void clusterScopeFallsBackToTheHomeNamespaceWithoutPermissionToListNamespaces() {
        when(client.namespaces()).thenReturn(namespaces);
        when(namespaces.list()).thenThrow(new KubernetesClientException("forbidden", 403, null));

        assertThat(access("cluster").visibleNamespaces()).containsExactly(new NamespaceSummaryDTO("izykube", "Active", true, null));
    }

    @Test
    void clusterScopeAllowsExistingNamespacesOnly() {
        Resource<Namespace> shop = mock(Resource.class);
        Resource<Namespace> missing = mock(Resource.class);
        when(client.namespaces()).thenReturn(namespaces);
        when(namespaces.withName("shop")).thenReturn(shop);
        when(namespaces.withName("missing")).thenReturn(missing);
        when(shop.get()).thenReturn(namespace("shop", "Active"));
        NamespaceAccess access = access("cluster");

        assertThat(access.require("shop")).isEqualTo("shop");
        assertThatThrownBy(() -> access.require("missing"))
                .isInstanceOf(KubernetesExplorerService.ResourceNotFoundException.class);
    }

    @Test
    void rejectsNamesThatAreNotNamespaceNames() {
        NamespaceAccess access = access("cluster");

        assertThatThrownBy(() -> access.require("../secrets")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> access.require("Shop")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> access.require(null)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(client);
    }

    @Test
    void rejectsAnUnknownScope() {
        assertThatThrownBy(() -> access("everything")).isInstanceOf(IllegalStateException.class);
    }
}
