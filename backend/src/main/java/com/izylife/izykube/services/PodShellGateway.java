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

import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.ExecListener;
import io.fabric8.kubernetes.client.dsl.ExecWatch;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.OutputStream;
import java.util.List;

/** Opens an interactive shell (TTY) in a container, like kubectl exec -it … -- sh. */
@Service
@RequiredArgsConstructor
public class PodShellGateway {

    /** bash when the image has it, otherwise sh. */
    static final String[] SHELL = {"sh", "-c", "command -v bash >/dev/null 2>&1 && exec bash || exec sh"};

    private final KubernetesClient kubernetesClient;
    private final NamespaceAccess namespaceAccess;

    public ExecWatch openShell(String namespace, String podName, String container, OutputStream output, ExecListener listener) {
        String ns = namespaceAccess.require(namespace);
        if (!StringUtils.hasText(podName)) {
            throw new IllegalArgumentException("Pod name is required.");
        }
        Pod pod = kubernetesClient.pods().inNamespace(ns).withName(podName).get();
        if (pod == null) {
            throw new KubernetesExplorerService.ResourceNotFoundException("Pod " + podName + " not found in namespace " + ns);
        }
        List<String> containers = pod.getSpec() == null || pod.getSpec().getContainers() == null ? List.of()
                : pod.getSpec().getContainers().stream().map(c -> c.getName()).toList();
        String target = StringUtils.hasText(container) ? container.trim() : containers.stream().findFirst().orElse(null);
        if (target == null || !containers.contains(target)) {
            throw new KubernetesExplorerService.ResourceNotFoundException("Container " + container + " not found in pod " + podName);
        }
        return kubernetesClient.pods().inNamespace(ns).withName(podName).inContainer(target)
                .redirectingInput()
                .writingOutput(output)
                .writingError(output)
                .withTTY()
                .usingListener(listener)
                .exec(SHELL);
    }
}
