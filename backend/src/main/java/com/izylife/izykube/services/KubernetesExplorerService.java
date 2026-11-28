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

import com.izylife.izykube.dto.kube.PodSummaryDTO;
import com.izylife.izykube.services.topology.PodHealth;
import io.fabric8.kubernetes.api.model.ContainerStatus;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.OwnerReference;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodStatus;
import io.fabric8.kubernetes.client.KubernetesClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Read-only lookups behind a diagram block: the pods a workload currently runs.
 */
@Service
@RequiredArgsConstructor
public class KubernetesExplorerService {

    private final KubernetesClient kubernetesClient;

    public List<PodSummaryDTO> getWorkloadPods(String kind, String namespace, String name) {
        if (!StringUtils.hasText(kind) || !StringUtils.hasText(namespace) || !StringUtils.hasText(name)) {
            throw new IllegalArgumentException("Kind, namespace, and name are required.");
        }
        List<Pod> pods = switch (kind.trim().toLowerCase(Locale.ROOT)) {
            case "pod" -> Optional.ofNullable(kubernetesClient.pods().inNamespace(namespace).withName(name).get())
                    .map(List::of)
                    .orElse(List.of());
            case "deployment" -> {
                Set<String> replicaSets = kubernetesClient.apps().replicaSets().inNamespace(namespace).list().getItems().stream()
                        .filter(rs -> isControlledBy(rs, "Deployment", name))
                        .map(rs -> rs.getMetadata().getName())
                        .collect(Collectors.toSet());
                yield podsControlledBy(namespace, "ReplicaSet", replicaSets);
            }
            case "statefulset" -> podsControlledBy(namespace, "StatefulSet", Set.of(name));
            case "daemonset" -> podsControlledBy(namespace, "DaemonSet", Set.of(name));
            case "job" -> podsControlledBy(namespace, "Job", Set.of(name));
            default -> throw new IllegalArgumentException("Pods cannot be listed for kind " + kind);
        };
        return pods.stream()
                .map(this::mapPod)
                .sorted(Comparator.comparing(PodSummaryDTO::name))
                .toList();
    }

    private List<Pod> podsControlledBy(String namespace, String ownerKind, Set<String> ownerNames) {
        if (ownerNames.isEmpty()) {
            return List.of();
        }
        return kubernetesClient.pods().inNamespace(namespace).list().getItems().stream()
                .filter(pod -> controller(pod).filter(ref -> ownerKind.equals(ref.getKind()) && ownerNames.contains(ref.getName())).isPresent())
                .toList();
    }

    private PodSummaryDTO mapPod(Pod pod) {
        String name = Optional.ofNullable(pod.getMetadata()).map(meta -> meta.getName()).orElse("");
        String namespace = Optional.ofNullable(pod.getMetadata()).map(meta -> meta.getNamespace()).orElse("");
        String failure = PodHealth.failureReason(pod);
        String status = failure.isEmpty() ? PodHealth.phase(pod) : failure;
        List<ContainerStatus> containerStatuses = Optional.ofNullable(pod.getStatus())
                .map(PodStatus::getContainerStatuses)
                .orElse(List.of());
        long readyCount = containerStatuses.stream().filter(cs -> Boolean.TRUE.equals(cs.getReady())).count();
        String ready = readyCount + "/" + containerStatuses.size();
        String node = Optional.ofNullable(pod.getSpec()).map(spec -> spec.getNodeName()).orElse("");
        String age = formatAge(Optional.ofNullable(pod.getMetadata()).map(meta -> meta.getCreationTimestamp()).orElse(null));
        return new PodSummaryDTO(name, namespace, status, ready, PodHealth.restarts(pod), node == null ? "" : node, age);
    }

    private static Optional<OwnerReference> controller(HasMetadata resource) {
        return Optional.ofNullable(resource.getMetadata())
                .map(meta -> meta.getOwnerReferences())
                .orElse(List.of())
                .stream()
                .filter(ref -> Boolean.TRUE.equals(ref.getController()))
                .findFirst();
    }

    private static boolean isControlledBy(HasMetadata resource, String kind, String name) {
        return controller(resource).filter(ref -> kind.equals(ref.getKind()) && name.equals(ref.getName())).isPresent();
    }

    private String formatAge(String timestamp) {
        if (!StringUtils.hasText(timestamp)) {
            return "-";
        }
        try {
            Duration duration = Duration.between(OffsetDateTime.parse(timestamp), OffsetDateTime.now());
            if (duration.toDays() > 0) {
                return duration.toDays() + "d";
            }
            if (duration.toHours() > 0) {
                return duration.toHours() + "h";
            }
            if (duration.toMinutes() > 0) {
                return duration.toMinutes() + "m";
            }
            return Math.max(duration.getSeconds(), 0) + "s";
        } catch (DateTimeParseException exception) {
            return "-";
        }
    }
}
