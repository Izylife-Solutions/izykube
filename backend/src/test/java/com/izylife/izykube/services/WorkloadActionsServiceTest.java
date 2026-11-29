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

import io.fabric8.kubernetes.api.model.ConfigMapBuilder;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.fabric8.kubernetes.api.model.apps.DeploymentBuilder;
import io.fabric8.kubernetes.api.model.apps.DeploymentList;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.AppsAPIGroupDSL;
import io.fabric8.kubernetes.client.dsl.MixedOperation;
import io.fabric8.kubernetes.client.dsl.NamespaceableResource;
import io.fabric8.kubernetes.client.dsl.NonNamespaceOperation;
import io.fabric8.kubernetes.client.dsl.RollableScalableResource;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class WorkloadActionsServiceTest {

    private final KubernetesClient client = mock(KubernetesClient.class);
    private final KubernetesExplorerService explorer = mock(KubernetesExplorerService.class);
    private final WorkloadActionsService actions = new WorkloadActionsService(client, explorer);

    private RollableScalableResource<Deployment> deployment(Deployment existing) {
        AppsAPIGroupDSL apps = mock(AppsAPIGroupDSL.class);
        MixedOperation<Deployment, DeploymentList, RollableScalableResource<Deployment>> deployments = mock(MixedOperation.class);
        NonNamespaceOperation<Deployment, DeploymentList, RollableScalableResource<Deployment>> inShop = mock(NonNamespaceOperation.class);
        RollableScalableResource<Deployment> web = mock(RollableScalableResource.class);
        when(client.apps()).thenReturn(apps);
        when(apps.deployments()).thenReturn(deployments);
        when(deployments.inNamespace("shop")).thenReturn(inShop);
        when(inShop.withName("web")).thenReturn(web);
        when(web.get()).thenReturn(existing);
        return web;
    }

    private static Deployment web() {
        return new DeploymentBuilder().withNewMetadata().withName("web").endMetadata()
                .withNewSpec().withNewTemplate().endTemplate().endSpec().build();
    }

    @Test
    void scalesADeployment() {
        RollableScalableResource<Deployment> web = deployment(web());

        actions.scale("shop", "deployment", "web", 3);

        verify(web).scale(3);
    }

    @Test
    void rejectsInvalidReplicasAndKinds() {
        assertThatThrownBy(() -> actions.scale("shop", "deployment", "web", -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> actions.scale("shop", "daemonset", "web", 2)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> actions.restart("shop", "pod", "web")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> actions.delete("shop", "node", "a")).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(client);
    }

    @Test
    void restartStampsThePodTemplateLikeKubectlRolloutRestart() {
        RollableScalableResource<Deployment> web = deployment(web());
        ArgumentCaptor<UnaryOperator<Deployment>> edit = ArgumentCaptor.forClass(UnaryOperator.class);

        actions.restart("shop", "deployment", "web");

        verify(web).edit(edit.capture());
        Deployment edited = edit.getValue().apply(web());
        assertThat(edited.getSpec().getTemplate().getMetadata().getAnnotations())
                .containsKey(WorkloadActionsService.RESTARTED_AT);
    }

    @Test
    void restartOfAMissingWorkloadIsNotFound() {
        deployment(null);

        assertThatThrownBy(() -> actions.restart("shop", "deployment", "web"))
                .isInstanceOf(KubernetesExplorerService.ResourceNotFoundException.class);
    }

    @Test
    void deletesTheObjectItRead() {
        HasMetadata config = new ConfigMapBuilder().withNewMetadata().withName("cfg").withNamespace("shop").endMetadata().build();
        NamespaceableResource<HasMetadata> resource = mock(NamespaceableResource.class);
        when(explorer.fetch("configmap", "shop", "cfg")).thenReturn(config);
        when(client.resource(any(HasMetadata.class))).thenReturn(resource);

        actions.delete("shop", "configmap", "cfg");

        verify(resource).delete();
    }
}
