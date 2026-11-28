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

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.ConfigMapList;
import io.fabric8.kubernetes.api.model.ManagedFieldsEntryBuilder;
import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.api.model.SecretBuilder;
import io.fabric8.kubernetes.api.model.SecretList;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.MixedOperation;
import io.fabric8.kubernetes.client.dsl.NonNamespaceOperation;
import io.fabric8.kubernetes.client.dsl.Resource;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class KubernetesExplorerServiceTest {

    private final KubernetesClient client = mock(KubernetesClient.class);
    private final KubernetesExplorerService service = new KubernetesExplorerService(client);

    @Test
    void secretManifestNeverContainsValues() {
        Secret secret = new SecretBuilder()
                .withNewMetadata().withName("db").withNamespace("shop")
                .addToAnnotations("kubectl.kubernetes.io/last-applied-configuration",
                        "{\"data\":{\"password\":\"c3VwZXJzZWNyZXQ=\"}}")
                .addToAnnotations("team", "payments")
                .withManagedFields(new ManagedFieldsEntryBuilder().withManager("kubectl").build())
                .endMetadata()
                .withData(Map.of("password", "c3VwZXJzZWNyZXQ="))
                .withStringData(Map.of("url", "postgres://user:supersecret@db:5432/app"))
                .build();
        MixedOperation<Secret, SecretList, Resource<Secret>> secrets = mock(MixedOperation.class);
        NonNamespaceOperation<Secret, SecretList, Resource<Secret>> inShop = mock(NonNamespaceOperation.class);
        Resource<Secret> resource = mock(Resource.class);
        when(client.secrets()).thenReturn(secrets);
        when(secrets.inNamespace("shop")).thenReturn(inShop);
        when(inShop.withName("db")).thenReturn(resource);
        when(resource.get()).thenReturn(secret);

        String yaml = service.getManifest("secret", "shop", "db");

        assertThat(yaml).contains("password: \"<redacted>\"", "url: \"<redacted>\"", "team: \"payments\"")
                .doesNotContain("c3VwZXJzZWNyZXQ=", "supersecret", "last-applied-configuration", "managedFields");
    }

    @Test
    void unknownObjectsAndKindsAreRejected() {
        MixedOperation<ConfigMap, ConfigMapList, Resource<ConfigMap>> configMaps = mock(MixedOperation.class);
        NonNamespaceOperation<ConfigMap, ConfigMapList, Resource<ConfigMap>> inShop = mock(NonNamespaceOperation.class);
        when(client.configMaps()).thenReturn(configMaps);
        when(configMaps.inNamespace("shop")).thenReturn(inShop);
        when(inShop.withName("gone")).thenReturn(mock(Resource.class));

        assertThatThrownBy(() -> service.getManifest("configmap", "shop", "gone"))
                .isInstanceOf(KubernetesExplorerService.ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.getManifest("container", "shop", "app"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
