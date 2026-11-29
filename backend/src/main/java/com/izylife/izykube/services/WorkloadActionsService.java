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

import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.PodTemplateSpec;
import io.fabric8.kubernetes.client.KubernetesClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Set;

/**
 * The actions IzyKube can take on a block, as in k9s: scale and restart a workload, delete an
 * object (deleting a pod "kills" it: its controller creates a new one).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class WorkloadActionsService {

    /** Same annotation kubectl rollout restart sets on the pod template. */
    static final String RESTARTED_AT = "kubectl.kubernetes.io/restartedAt";
    static final int MAX_REPLICAS = 1000;
    /** Kinds that can be deleted from the dashboard. */
    static final Set<String> DELETABLE = Set.of(
            "pod", "deployment", "statefulset", "daemonset", "job", "cronjob", "service", "configmap", "secret", "pvc",
            "serviceaccount", "role", "rolebinding", "ingress", "networkpolicy", "hpa", "pdb");

    private final KubernetesClient kubernetesClient;
    private final KubernetesExplorerService explorerService;

    public void scale(String namespace, String kind, String name, int replicas) {
        if (replicas < 0 || replicas > MAX_REPLICAS) {
            throw new IllegalArgumentException("Replicas must be between 0 and " + MAX_REPLICAS + ".");
        }
        switch (normalize(kind)) {
            case "deployment" -> existing(kubernetesClient.apps().deployments().inNamespace(namespace).withName(name).get(), kind, name, namespace);
            case "statefulset" -> existing(kubernetesClient.apps().statefulSets().inNamespace(namespace).withName(name).get(), kind, name, namespace);
            default -> throw new IllegalArgumentException("Only Deployments and StatefulSets can be scaled.");
        }
        if ("deployment".equals(normalize(kind))) {
            kubernetesClient.apps().deployments().inNamespace(namespace).withName(name).scale(replicas);
        } else {
            kubernetesClient.apps().statefulSets().inNamespace(namespace).withName(name).scale(replicas);
        }
        log.info("Scaled {} {}/{} to {} replicas", kind, namespace, name, replicas);
    }

    /** Rolling restart, like kubectl rollout restart: a new annotation on the pod template. */
    public void restart(String namespace, String kind, String name) {
        String now = OffsetDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        switch (normalize(kind)) {
            case "deployment" -> {
                existing(kubernetesClient.apps().deployments().inNamespace(namespace).withName(name).get(), kind, name, namespace);
                kubernetesClient.apps().deployments().inNamespace(namespace).withName(name)
                        .edit(d -> { stamp(d.getSpec().getTemplate(), now); return d; });
            }
            case "statefulset" -> {
                existing(kubernetesClient.apps().statefulSets().inNamespace(namespace).withName(name).get(), kind, name, namespace);
                kubernetesClient.apps().statefulSets().inNamespace(namespace).withName(name)
                        .edit(s -> { stamp(s.getSpec().getTemplate(), now); return s; });
            }
            case "daemonset" -> {
                existing(kubernetesClient.apps().daemonSets().inNamespace(namespace).withName(name).get(), kind, name, namespace);
                kubernetesClient.apps().daemonSets().inNamespace(namespace).withName(name)
                        .edit(d -> { stamp(d.getSpec().getTemplate(), now); return d; });
            }
            default -> throw new IllegalArgumentException("Only Deployments, StatefulSets and DaemonSets can be restarted.");
        }
        log.info("Restarted {} {}/{}", kind, namespace, name);
    }

    public void delete(String namespace, String kind, String name) {
        if (!DELETABLE.contains(normalize(kind))) {
            throw new IllegalArgumentException(kind + " objects cannot be deleted from IzyKube.");
        }
        HasMetadata resource = explorerService.fetch(kind, namespace, name);
        kubernetesClient.resource(resource).delete();
        log.info("Deleted {} {}/{}", kind, namespace, name);
    }

    private static void stamp(PodTemplateSpec template, String now) {
        if (template.getMetadata() == null) {
            template.setMetadata(new io.fabric8.kubernetes.api.model.ObjectMeta());
        }
        if (template.getMetadata().getAnnotations() == null) {
            template.getMetadata().setAnnotations(new HashMap<>());
        }
        template.getMetadata().getAnnotations().put(RESTARTED_AT, now);
    }

    private static void existing(Object resource, String kind, String name, String namespace) {
        if (resource == null) {
            throw new KubernetesExplorerService.ResourceNotFoundException(kind + " " + name + " not found in namespace " + namespace);
        }
    }

    private static String normalize(String kind) {
        return kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT);
    }
}
