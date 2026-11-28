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
import com.izylife.izykube.dto.kube.NamespaceDTO;
import com.izylife.izykube.dto.kube.PodEventDTO;
import com.izylife.izykube.dto.kube.PodLogDetailsDTO;
import com.izylife.izykube.dto.kube.PodSummaryDTO;
import com.izylife.izykube.services.topology.PodHealth;
import io.fabric8.kubernetes.api.model.ContainerStatus;
import io.fabric8.kubernetes.api.model.Event;
import io.fabric8.kubernetes.api.model.EventList;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.ListOptionsBuilder;
import io.fabric8.kubernetes.api.model.Namespace;
import io.fabric8.kubernetes.api.model.OwnerReference;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodStatus;
import io.fabric8.kubernetes.api.model.apps.DaemonSetBuilder;
import io.fabric8.kubernetes.api.model.apps.DeploymentBuilder;
import io.fabric8.kubernetes.api.model.apps.StatefulSetBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.PodResource;
import io.fabric8.kubernetes.client.utils.Serialization;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Read access to the cluster plus the few actions the live diagram offers
 * (rollout restart, pod restart, YAML edit). Every action honours read-only mode.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class KubernetesExplorerService {

    private static final int DEFAULT_TAIL_LINES = 500;
    private static final int MAX_TAIL_LINES = 2000;
    private static final String RESTARTED_AT = "kubectl.kubernetes.io/restartedAt";

    private final KubernetesClient kubernetesClient;
    private final ViewerProperties viewerProperties;

    public List<NamespaceDTO> listNamespaces() {
        return kubernetesClient.namespaces()
                .list()
                .getItems()
                .stream()
                .map(Namespace::getMetadata)
                .filter(metadata -> metadata != null && StringUtils.hasText(metadata.getName()))
                .map(metadata -> metadata.getName())
                .filter(name -> !viewerProperties.isHidden(name))
                .sorted()
                .map(NamespaceDTO::new)
                .toList();
    }

    // ------------------------------------------------------------------ pods of a diagram node

    public List<PodSummaryDTO> getWorkloadPods(String kind, String namespace, String name) {
        requireTarget(kind, namespace, name);
        String normalized = normalizeKind(kind);
        List<Pod> pods = switch (normalized) {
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

    // ------------------------------------------------------------------ actions

    /**
     * Same effect as {@code kubectl rollout restart}: bumps the restartedAt annotation of the pod template.
     */
    public void restartWorkload(String kind, String namespace, String name) {
        viewerProperties.requireWritable();
        requireTarget(kind, namespace, name);
        String timestamp = Instant.now().toString();
        HasMetadata updated = switch (normalizeKind(kind)) {
            case "deployment" -> kubernetesClient.apps().deployments().inNamespace(namespace).withName(name)
                    .edit(d -> new DeploymentBuilder(d).editSpec().editTemplate().editOrNewMetadata()
                            .addToAnnotations(RESTARTED_AT, timestamp).endMetadata().endTemplate().endSpec().build());
            case "statefulset" -> kubernetesClient.apps().statefulSets().inNamespace(namespace).withName(name)
                    .edit(s -> new StatefulSetBuilder(s).editSpec().editTemplate().editOrNewMetadata()
                            .addToAnnotations(RESTARTED_AT, timestamp).endMetadata().endTemplate().endSpec().build());
            case "daemonset" -> kubernetesClient.apps().daemonSets().inNamespace(namespace).withName(name)
                    .edit(d -> new DaemonSetBuilder(d).editSpec().editTemplate().editOrNewMetadata()
                            .addToAnnotations(RESTARTED_AT, timestamp).endMetadata().endTemplate().endSpec().build());
            default -> throw new IllegalArgumentException("Rollout restart is not supported for kind " + kind);
        };
        if (updated == null) {
            throw new ResourceNotFoundException(kind + " " + namespace + "/" + name + " not found");
        }
        log.info("Rollout restart requested for {} {}/{}", kind, namespace, name);
    }

    /**
     * Deletes a pod so that its controller recreates it. Pods without a controller are refused,
     * because deleting them would remove them for good.
     */
    public void restartPod(String namespace, String podName) {
        viewerProperties.requireWritable();
        requireTarget("pod", namespace, podName);
        PodResource resource = kubernetesClient.pods().inNamespace(namespace).withName(podName);
        Pod pod = resource.get();
        if (pod == null) {
            throw new ResourceNotFoundException("Pod " + namespace + "/" + podName + " not found");
        }
        if (controller(pod).isEmpty()) {
            throw new IllegalArgumentException("Pod " + podName + " has no controller: deleting it would not recreate it.");
        }
        resource.delete();
        log.info("Pod {}/{} deleted for restart", namespace, podName);
    }

    // ------------------------------------------------------------------ YAML

    public String getResourceYaml(String kind, String namespace, String name) {
        if (!StringUtils.hasText(kind) || !StringUtils.hasText(namespace) || !StringUtils.hasText(name)) {
            return null;
        }
        return fetchResource(normalizeKind(kind), namespace, name).map(Serialization::asYaml).orElse(null);
    }

    public String applyResourceYaml(String kind, String namespace, String name, String yaml) {
        viewerProperties.requireWritable();
        requireTarget(kind, namespace, name);
        if (!StringUtils.hasText(yaml)) {
            throw new IllegalArgumentException("YAML body is required.");
        }
        HasMetadata resource = Serialization.unmarshal(yaml);
        if (resource == null) {
            throw new IllegalArgumentException("Unable to parse YAML.");
        }
        if (!normalizeKind(kind).equals(normalizeKind(resource.getKind()))) {
            throw new IllegalArgumentException("YAML kind does not match requested resource.");
        }
        if (resource.getMetadata() == null || !name.equals(resource.getMetadata().getName())) {
            throw new IllegalArgumentException("YAML metadata.name does not match requested resource.");
        }
        if (!StringUtils.hasText(resource.getMetadata().getNamespace())) {
            resource.getMetadata().setNamespace(namespace);
        } else if (!namespace.equals(resource.getMetadata().getNamespace())) {
            throw new IllegalArgumentException("YAML metadata.namespace does not match requested resource.");
        }
        HasMetadata updated = kubernetesClient.resource(resource).inNamespace(namespace).patch();
        if (updated == null) {
            throw new IllegalStateException("Resource update failed.");
        }
        return Serialization.asYaml(updated);
    }

    private Optional<? extends HasMetadata> fetchResource(String kind, String namespace, String name) {
        return switch (kind) {
            case "pod" -> Optional.ofNullable(kubernetesClient.pods().inNamespace(namespace).withName(name).get());
            case "deployment" -> Optional.ofNullable(kubernetesClient.apps().deployments().inNamespace(namespace).withName(name).get());
            case "statefulset" -> Optional.ofNullable(kubernetesClient.apps().statefulSets().inNamespace(namespace).withName(name).get());
            case "daemonset" -> Optional.ofNullable(kubernetesClient.apps().daemonSets().inNamespace(namespace).withName(name).get());
            case "service" -> Optional.ofNullable(kubernetesClient.services().inNamespace(namespace).withName(name).get());
            case "configmap" -> Optional.ofNullable(kubernetesClient.configMaps().inNamespace(namespace).withName(name).get());
            case "secret" -> Optional.ofNullable(kubernetesClient.secrets().inNamespace(namespace).withName(name).get());
            case "job" -> Optional.ofNullable(kubernetesClient.batch().v1().jobs().inNamespace(namespace).withName(name).get());
            case "cronjob" -> Optional.ofNullable(kubernetesClient.batch().v1().cronjobs().inNamespace(namespace).withName(name).get());
            case "pvc" -> Optional.ofNullable(kubernetesClient.persistentVolumeClaims().inNamespace(namespace).withName(name).get());
            case "serviceaccount" -> Optional.ofNullable(kubernetesClient.serviceAccounts().inNamespace(namespace).withName(name).get());
            case "role" -> Optional.ofNullable(kubernetesClient.rbac().roles().inNamespace(namespace).withName(name).get());
            case "rolebinding" -> Optional.ofNullable(kubernetesClient.rbac().roleBindings().inNamespace(namespace).withName(name).get());
            case "ingress" -> Optional.ofNullable(kubernetesClient.network().v1().ingresses().inNamespace(namespace).withName(name).get());
            case "networkpolicy" -> Optional.ofNullable(kubernetesClient.network().v1().networkPolicies().inNamespace(namespace).withName(name).get());
            case "hpa" -> Optional.ofNullable(kubernetesClient.autoscaling().v2().horizontalPodAutoscalers().inNamespace(namespace).withName(name).get());
            case "pdb" -> Optional.ofNullable(kubernetesClient.policy().v1().podDisruptionBudget().inNamespace(namespace).withName(name).get());
            default -> Optional.empty();
        };
    }

    // ------------------------------------------------------------------ pod details

    public Pod getPod(String namespace, String podName) {
        if (!StringUtils.hasText(namespace) || !StringUtils.hasText(podName)) {
            return null;
        }
        return kubernetesClient.pods().inNamespace(namespace).withName(podName).get();
    }

    public PodLogDetailsDTO getPodLogsV1(String namespace, String podName, String container, int tailLines) {
        if (!StringUtils.hasText(namespace) || !StringUtils.hasText(podName)) {
            return null;
        }
        PodResource podResource = kubernetesClient.pods().inNamespace(namespace).withName(podName);
        Pod pod = podResource.get();
        if (pod == null) {
            return null;
        }
        String selectedContainer = StringUtils.hasText(container) ? container : selectDefaultContainer(pod);
        String logs = readPodLog(podResource, selectedContainer, sanitizeTail(tailLines));
        return new PodLogDetailsDTO(podName, namespace, selectedContainer, logs);
    }

    public List<PodEventDTO> getPodEvents(String namespace, String podName) {
        if (!StringUtils.hasText(namespace) || !StringUtils.hasText(podName)) {
            return List.of();
        }
        var options = new ListOptionsBuilder()
                .withFieldSelector("involvedObject.kind=Pod,involvedObject.name=" + podName)
                .build();
        EventList events = kubernetesClient.v1().events().inNamespace(namespace).list(options);
        if (events == null || events.getItems() == null) {
            return List.of();
        }
        return events.getItems().stream().map(this::mapEvent).toList();
    }

    // ------------------------------------------------------------------ helpers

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

    private void requireTarget(String kind, String namespace, String name) {
        if (!StringUtils.hasText(kind) || !StringUtils.hasText(namespace) || !StringUtils.hasText(name)) {
            throw new IllegalArgumentException("Kind, namespace, and name are required.");
        }
        if (viewerProperties.isHidden(namespace)) {
            throw new ResourceNotFoundException("Namespace " + namespace + " is not visible");
        }
    }

    static String normalizeKind(String kind) {
        if (!StringUtils.hasText(kind)) {
            return "";
        }
        String normalized = kind.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "pods" -> "pod";
            case "deployments" -> "deployment";
            case "statefulsets" -> "statefulset";
            case "daemonsets" -> "daemonset";
            case "services" -> "service";
            case "configmaps" -> "configmap";
            case "secrets" -> "secret";
            case "jobs" -> "job";
            case "cronjobs" -> "cronjob";
            case "persistentvolumeclaim", "persistentvolumeclaims", "pvcs" -> "pvc";
            case "serviceaccounts" -> "serviceaccount";
            case "roles" -> "role";
            case "rolebindings" -> "rolebinding";
            case "ingresses" -> "ingress";
            case "networkpolicies" -> "networkpolicy";
            case "horizontalpodautoscaler", "horizontalpodautoscalers" -> "hpa";
            case "poddisruptionbudget", "poddisruptionbudgets" -> "pdb";
            default -> normalized;
        };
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

    private String readPodLog(PodResource podResource, String container, int tailLines) {
        try {
            var loggable = StringUtils.hasText(container) ? podResource.inContainer(container) : podResource;
            return Optional.ofNullable(loggable.tailingLines(tailLines).getLog()).orElse("");
        } catch (Exception ex) {
            log.warn("Failed to read pod logs: {}", ex.getMessage());
            return "Unable to retrieve logs: " + ex.getMessage();
        }
    }

    private String selectDefaultContainer(Pod pod) {
        List<String> containerNames = Optional.ofNullable(pod.getSpec())
                .map(spec -> spec.getContainers())
                .orElse(List.of())
                .stream()
                .map(container -> container.getName())
                .filter(StringUtils::hasText)
                .toList();
        return containerNames.stream()
                .filter(containerName -> !PodHealth.isSidecarName(containerName))
                .findFirst()
                .orElse(containerNames.isEmpty() ? null : containerNames.get(0));
    }

    private PodEventDTO mapEvent(Event event) {
        String timestamp = Optional.ofNullable(event.getLastTimestamp())
                .filter(StringUtils::hasText)
                .orElseGet(() -> Optional.ofNullable(event.getEventTime()).map(Object::toString).orElse(null));
        return new PodEventDTO(event.getType(), event.getReason(), event.getMessage(), timestamp, event.getCount());
    }

    private int sanitizeTail(int tailLines) {
        if (tailLines <= 0) {
            return DEFAULT_TAIL_LINES;
        }
        return Math.min(tailLines, MAX_TAIL_LINES);
    }

    public static class ResourceNotFoundException extends RuntimeException {
        public ResourceNotFoundException(String message) {
            super(message);
        }
    }
}
