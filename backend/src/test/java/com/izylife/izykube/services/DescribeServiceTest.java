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

import io.fabric8.kubernetes.api.model.Event;
import io.fabric8.kubernetes.api.model.EventBuilder;
import io.fabric8.kubernetes.api.model.EventList;
import io.fabric8.kubernetes.api.model.EventListBuilder;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.SecretBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.FilterWatchListDeletable;
import io.fabric8.kubernetes.client.dsl.MixedOperation;
import io.fabric8.kubernetes.client.dsl.NonNamespaceOperation;
import io.fabric8.kubernetes.client.dsl.Resource;
import io.fabric8.kubernetes.client.dsl.V1APIGroupDSL;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class DescribeServiceTest {

    private final KubernetesClient client = mock(KubernetesClient.class);
    private final KubernetesExplorerService explorer = mock(KubernetesExplorerService.class);
    private final DescribeService service = new DescribeService(client, explorer);
    private final FilterWatchListDeletable<Event, EventList, Resource<Event>> events = mock(FilterWatchListDeletable.class);

    @BeforeEach
    void events() {
        V1APIGroupDSL v1 = mock(V1APIGroupDSL.class);
        MixedOperation<Event, EventList, Resource<Event>> all = mock(MixedOperation.class);
        NonNamespaceOperation<Event, EventList, Resource<Event>> inShop = mock(NonNamespaceOperation.class);
        when(client.v1()).thenReturn(v1);
        when(v1.events()).thenReturn(all);
        when(all.inNamespace("shop")).thenReturn(inShop);
        when(inShop.withField(anyString(), anyString())).thenReturn(events);
        when(events.withField(anyString(), anyString())).thenReturn(events);
        when(events.list()).thenReturn(new EventList());
    }

    @Test
    void describesASecretWithKeysAndSizesButNeverValues() {
        String password = Base64.getEncoder().encodeToString("s3cr3t-value".getBytes());
        when(explorer.fetch("secret", "shop", "db")).thenReturn(new SecretBuilder()
                .withNewMetadata().withName("db").withNamespace("shop")
                .addToAnnotations("kubectl.kubernetes.io/last-applied-configuration", "{\"data\":{\"password\":\"" + password + "\"}}")
                .endMetadata()
                .withKind("Secret").withType("Opaque").withData(Map.of("password", password)).build());

        String text = service.describe("secret", "shop", "db");

        assertThat(text).contains("Name:", "db", "Type:", "Opaque", "password: 12 bytes")
                .doesNotContain("s3cr3t-value").doesNotContain(password);
    }

    @Test
    void describesAPodWithContainerStateAndEvents() {
        when(explorer.fetch("pod", "shop", "web-1")).thenReturn(new PodBuilder()
                .withKind("Pod")
                .withNewMetadata().withName("web-1").withNamespace("shop").endMetadata()
                .withNewSpec().withNodeName("node-a")
                .addNewContainer().withName("web").withImage("nginx:1.27").endContainer()
                .endSpec()
                .withNewStatus().withPhase("Running")
                .addNewContainerStatus().withName("web").withReady(false).withRestartCount(4)
                .withNewState().withNewWaiting().withReason("CrashLoopBackOff").endWaiting().endState()
                .endContainerStatus()
                .endStatus().build());
        when(events.list()).thenReturn(new EventListBuilder().addToItems(new EventBuilder()
                .withType("Warning").withReason("BackOff").withMessage("Back-off restarting failed container")
                .withNewSource().withComponent("kubelet").endSource().build()).build());

        String text = service.describe("pod", "shop", "web-1");

        assertThat(text).contains("Node:", "node-a", "web:", "nginx:1.27", "Waiting (CrashLoopBackOff)", "Restart Count: 4",
                "Events:", "BackOff", "kubelet", "Back-off restarting failed container");
    }
}
