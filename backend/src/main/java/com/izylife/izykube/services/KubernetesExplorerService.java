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
import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.LogWatch;
import io.fabric8.kubernetes.client.utils.Serialization;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Read-only lookups behind a diagram block: the pods a workload currently runs and its manifest.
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

    /**
     * The object's manifest as YAML, without managedFields and the last-applied annotation.
     * Secret values are replaced by {@value #REDACTED}: the browser never receives them.
     */
    public String getManifest(String kind, String namespace, String name) {
        HasMetadata resource = fetch(kind, namespace, name);
        if (resource instanceof Secret secret) {
            redact(secret);
        }
        if (resource.getMetadata() != null) {
            resource.getMetadata().setManagedFields(null);
            if (resource.getMetadata().getAnnotations() != null) {
                // kubectl apply keeps the whole applied object here, Secret values included
                resource.getMetadata().getAnnotations().remove("kubectl.kubernetes.io/last-applied-configuration");
            }
        }
        return Serialization.asYaml(resource);
    }

    /**
     * Reads one object of a supported kind. Secrets are returned as stored: callers that send them
     * to the browser must redact them first.
     */
    public HasMetadata fetch(String kind, String namespace, String name) {
        if (!StringUtils.hasText(kind) || !StringUtils.hasText(name)) {
            throw new IllegalArgumentException("Kind and name are required.");
        }
        HasMetadata resource = switch (kind.trim().toLowerCase(Locale.ROOT)) {
            case "pod" -> kubernetesClient.pods().inNamespace(namespace).withName(name).get();
            case "deployment" -> kubernetesClient.apps().deployments().inNamespace(namespace).withName(name).get();
            case "statefulset" -> kubernetesClient.apps().statefulSets().inNamespace(namespace).withName(name).get();
            case "daemonset" -> kubernetesClient.apps().daemonSets().inNamespace(namespace).withName(name).get();
            case "job" -> kubernetesClient.batch().v1().jobs().inNamespace(namespace).withName(name).get();
            case "cronjob" -> kubernetesClient.batch().v1().cronjobs().inNamespace(namespace).withName(name).get();
            case "service" -> kubernetesClient.services().inNamespace(namespace).withName(name).get();
            case "configmap" -> kubernetesClient.configMaps().inNamespace(namespace).withName(name).get();
            case "secret" -> kubernetesClient.secrets().inNamespace(namespace).withName(name).get();
            case "pvc" -> kubernetesClient.persistentVolumeClaims().inNamespace(namespace).withName(name).get();
            case "serviceaccount" -> kubernetesClient.serviceAccounts().inNamespace(namespace).withName(name).get();
            case "role" -> kubernetesClient.rbac().roles().inNamespace(namespace).withName(name).get();
            case "rolebinding" -> kubernetesClient.rbac().roleBindings().inNamespace(namespace).withName(name).get();
            case "ingress" -> kubernetesClient.network().v1().ingresses().inNamespace(namespace).withName(name).get();
            case "networkpolicy" -> kubernetesClient.network().v1().networkPolicies().inNamespace(namespace).withName(name).get();
            case "hpa" -> kubernetesClient.autoscaling().v2().horizontalPodAutoscalers().inNamespace(namespace).withName(name).get();
            case "pdb" -> kubernetesClient.policy().v1().podDisruptionBudget().inNamespace(namespace).withName(name).get();
            default -> throw new IllegalArgumentException("Unsupported kind " + kind);
        };
        if (resource == null) {
            throw new ResourceNotFoundException(kind + " " + name + " not found in namespace " + namespace);
        }
        return resource;
    }

    static final int DEFAULT_TAIL_LINES = 500;
    static final int MAX_TAIL_LINES = 5000;

    /**
     * Last lines of a container's log ({@code kubectl logs --tail}). {@code previous} reads the
     * log of the previous, terminated instance (after a restart or a crash).
     */
    public String getPodLogs(String namespace, String podName, String container, boolean previous, Integer tailLines) {
        String target = resolveContainer(namespace, podName, container);
        int lines = tailLines(tailLines);
        var resource = kubernetesClient.pods().inNamespace(namespace).withName(podName).inContainer(target);
        String log = previous
                ? resource.terminated().tailingLines(lines).getLog()
                : resource.tailingLines(lines).getLog();
        return log == null ? "" : log;
    }

    /**
     * Streams a container log as it is written ({@code kubectl logs -f}), starting with the last
     * lines. Each line is one {@code line} event; an {@code end} event marks the end of the stream
     * (container stopped), so the browser does not reconnect.
     */
    public SseEmitter followPodLogs(String namespace, String podName, String container, Integer tailLines) {
        String target = resolveContainer(namespace, podName, container);
        LogWatch watch = kubernetesClient.pods().inNamespace(namespace).withName(podName).inContainer(target)
                .tailingLines(tailLines(tailLines)).watchLog();
        SseEmitter emitter = new SseEmitter(0L);
        emitter.onCompletion(watch::close);
        emitter.onTimeout(watch::close);
        emitter.onError(error -> watch.close());
        Thread.ofVirtual().name("izykube-logs-" + podName).start(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(watch.getOutput(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    emitter.send(SseEmitter.event().name("line").data(line, MediaType.TEXT_PLAIN));
                }
                emitter.send(SseEmitter.event().name("end").data("", MediaType.TEXT_PLAIN));
                emitter.complete();
            } catch (IOException | IllegalStateException ex) {
                // browser closed the stream, or the log ended
                emitter.complete();
            } finally {
                watch.close();
            }
        });
        return emitter;
    }

    private String resolveContainer(String namespace, String podName, String container) {
        if (!StringUtils.hasText(podName)) {
            throw new IllegalArgumentException("Pod name is required.");
        }
        Pod pod = kubernetesClient.pods().inNamespace(namespace).withName(podName).get();
        if (pod == null) {
            throw new ResourceNotFoundException("Pod " + podName + " not found in namespace " + namespace);
        }
        List<String> containers = containerNames(pod);
        String target = StringUtils.hasText(container) ? container.trim() : containers.stream().findFirst().orElse(null);
        if (target == null || !containers.contains(target)) {
            throw new ResourceNotFoundException("Container " + container + " not found in pod " + podName);
        }
        return target;
    }

    private static int tailLines(Integer requested) {
        return requested == null ? DEFAULT_TAIL_LINES : Math.max(1, Math.min(requested, MAX_TAIL_LINES));
    }

    static List<String> containerNames(Pod pod) {
        if (pod.getSpec() == null) {
            return List.of();
        }
        List<String> names = new java.util.ArrayList<>();
        Optional.ofNullable(pod.getSpec().getContainers()).orElse(List.of()).forEach(c -> names.add(c.getName()));
        Optional.ofNullable(pod.getSpec().getInitContainers()).orElse(List.of()).forEach(c -> names.add(c.getName()));
        return names;
    }

    static final String REDACTED = "<redacted>";

    static Secret redact(Secret secret) {
        if (secret == null) {
            return null;
        }
        secret.setData(redactValues(secret.getData()));
        secret.setStringData(redactValues(secret.getStringData()));
        return secret;
    }

    private static Map<String, String> redactValues(Map<String, String> values) {
        if (values == null) {
            return null;
        }
        Map<String, String> redacted = new LinkedHashMap<>();
        values.keySet().forEach(key -> redacted.put(key, REDACTED));
        return redacted;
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
        return new PodSummaryDTO(name, namespace, status, ready, PodHealth.restarts(pod), node == null ? "" : node, age,
                containerNames(pod));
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

    public static class ResourceNotFoundException extends RuntimeException {
        public ResourceNotFoundException(String message) {
            super(message);
        }
    }
}
