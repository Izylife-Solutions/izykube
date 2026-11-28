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

package com.izylife.izykube.services.topology;

import com.izylife.izykube.dto.topology.TopologyDTO;
import com.izylife.izykube.dto.topology.TopologyLinkDTO;
import com.izylife.izykube.dto.topology.TopologyNodeDTO;
import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.Container;
import io.fabric8.kubernetes.api.model.ContainerStatus;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.LabelSelector;
import io.fabric8.kubernetes.api.model.LabelSelectorRequirement;
import io.fabric8.kubernetes.api.model.autoscaling.v2.HorizontalPodAutoscaler;
import io.fabric8.kubernetes.api.model.networking.v1.Ingress;
import io.fabric8.kubernetes.api.model.networking.v1.IngressBackend;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicy;
import io.fabric8.kubernetes.api.model.policy.v1.PodDisruptionBudget;
import io.fabric8.kubernetes.api.model.OwnerReference;
import io.fabric8.kubernetes.api.model.PersistentVolumeClaim;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodSpec;
import io.fabric8.kubernetes.api.model.PodTemplateSpec;
import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.api.model.Service;
import io.fabric8.kubernetes.api.model.ServicePort;
import io.fabric8.kubernetes.api.model.apps.DaemonSet;
import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.fabric8.kubernetes.api.model.apps.StatefulSet;
import io.fabric8.kubernetes.api.model.batch.v1.CronJob;
import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.api.model.batch.v1.JobCondition;
import io.fabric8.kubernetes.api.model.rbac.Role;
import io.fabric8.kubernetes.api.model.rbac.RoleBinding;
import io.fabric8.kubernetes.api.model.rbac.Subject;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Turns the raw objects of a namespace into diagram nodes and observed relationships.
 * Pure function of a {@link NamespaceSnapshot}: no cluster calls happen here.
 */
public final class TopologyBuilder {

    static final Set<String> HIDDEN_SECRET_TYPES = Set.of("kubernetes.io/service-account-token", "helm.sh/release.v1");
    static final Set<String> HIDDEN_CONFIG_MAPS = Set.of("kube-root-ca.crt", "istio-ca-root-cert");

    private final NamespaceSnapshot snapshot;
    private final Map<String, TopologyNodeDTO> nodes = new LinkedHashMap<>();
    private final Map<String, TopologyLinkDTO> links = new LinkedHashMap<>();
    private final Map<String, String> replicaSetToDeployment = new HashMap<>();
    private final Map<String, List<Pod>> podsByOwner = new HashMap<>();
    private final Map<Pod, String> ownerByPod = new java.util.IdentityHashMap<>();
    private final Set<String> cronJobOwnedJobs = new java.util.HashSet<>();
    private final Map<String, Map<String, String>> templateLabels = new LinkedHashMap<>();

    /** Controllers drawn as their own blocks; any other controller kind is drawn as a custom resource owner. */
    private static final Set<String> BUILT_IN_CONTROLLERS = Set.of(
            "Deployment", "ReplicaSet", "StatefulSet", "DaemonSet", "Job", "CronJob", "Node");

    private TopologyBuilder(NamespaceSnapshot snapshot) {
        this.snapshot = snapshot;
    }

    public static TopologyDTO build(NamespaceSnapshot snapshot, Instant generatedAt) {
        return new TopologyBuilder(snapshot).build(generatedAt);
    }

    private TopologyDTO build(Instant generatedAt) {
        indexOwners();
        indexTemplateLabels();

        sorted(snapshot.deployments()).forEach(this::addDeployment);
        sorted(snapshot.statefulSets()).forEach(this::addStatefulSet);
        sorted(snapshot.daemonSets()).forEach(this::addDaemonSet);
        sorted(snapshot.cronJobs()).forEach(this::addCronJob);
        sorted(snapshot.jobs()).forEach(this::addJob);
        standalonePods().forEach(this::addStandalonePod);

        sorted(snapshot.services()).forEach(this::addService);
        sorted(snapshot.configMaps()).stream()
                .filter(cm -> !HIDDEN_CONFIG_MAPS.contains(name(cm)))
                .forEach(this::addConfigMap);
        sorted(snapshot.secrets()).stream()
                .filter(secret -> !HIDDEN_SECRET_TYPES.contains(Optional.ofNullable(secret.getType()).orElse("")))
                .forEach(this::addSecret);
        sorted(snapshot.persistentVolumeClaims()).forEach(this::addPvc);

        // Relationships that need every node in place.
        sorted(snapshot.deployments()).forEach(d -> linkTemplate(id("deployment", name(d)), template(d.getSpec() == null ? null : d.getSpec().getTemplate())));
        sorted(snapshot.statefulSets()).forEach(this::linkStatefulSet);
        sorted(snapshot.daemonSets()).forEach(d -> linkTemplate(id("daemonset", name(d)), template(d.getSpec() == null ? null : d.getSpec().getTemplate())));
        sorted(snapshot.cronJobs()).forEach(this::linkCronJob);
        sorted(snapshot.jobs()).stream()
                .filter(job -> !cronJobOwnedJobs.contains(name(job)))
                .forEach(job -> linkTemplate(id("job", name(job)), template(job.getSpec() == null ? null : job.getSpec().getTemplate())));
        standalonePods().forEach(pod -> linkTemplate(id("pod", name(pod)), pod.getSpec()));
        sorted(snapshot.services()).forEach(this::linkService);
        sorted(snapshot.statefulSets()).forEach(this::linkGoverningService);
        linkServiceClients();
        sorted(list(snapshot.ingresses())).forEach(this::addIngress);
        sorted(list(snapshot.virtualServices())).forEach(this::addVirtualService);
        sorted(list(snapshot.autoscalers())).forEach(this::addAutoscaler);
        sorted(list(snapshot.disruptionBudgets())).forEach(this::addDisruptionBudget);
        sorted(list(snapshot.networkPolicies())).forEach(this::addNetworkPolicy);
        sorted(snapshot.roles()).forEach(this::addRole);
        sorted(snapshot.roleBindings()).forEach(this::addRoleBinding);
        linkServiceAccountSecrets();
        addCustomResourceOwners();

        return new TopologyDTO(
                snapshot.namespace(),
                generatedAt.toString(),
                List.copyOf(nodes.values()),
                links.values().stream().filter(l -> nodes.containsKey(l.from()) && nodes.containsKey(l.to())).toList(),
                snapshot.warnings() == null ? List.of() : snapshot.warnings()
        );
    }

    // ------------------------------------------------------------------ ownership

    private void indexOwners() {
        snapshot.replicaSets().forEach(rs -> controller(rs)
                .filter(ref -> "Deployment".equals(ref.getKind()))
                .ifPresent(ref -> replicaSetToDeployment.put(name(rs), ref.getName())));
        snapshot.jobs().forEach(job -> controller(job)
                .filter(ref -> "CronJob".equals(ref.getKind()))
                .ifPresent(ref -> cronJobOwnedJobs.add(name(job))));
        Set<String> deployments = names(snapshot.deployments());
        Set<String> statefulSets = names(snapshot.statefulSets());
        Set<String> daemonSets = names(snapshot.daemonSets());
        Set<String> jobs = names(snapshot.jobs());
        for (Pod pod : snapshot.pods()) {
            String owner = controller(pod).map(ref -> switch (ref.getKind()) {
                case "ReplicaSet" -> {
                    String deployment = replicaSetToDeployment.get(ref.getName());
                    yield deployment != null && deployments.contains(deployment) ? id("deployment", deployment) : null;
                }
                case "StatefulSet" -> statefulSets.contains(ref.getName()) ? id("statefulset", ref.getName()) : null;
                case "DaemonSet" -> daemonSets.contains(ref.getName()) ? id("daemonset", ref.getName()) : null;
                case "Job" -> jobs.contains(ref.getName()) ? id("job", ref.getName()) : null;
                default -> null;
            }).orElse(id("pod", name(pod)));
            podsByOwner.computeIfAbsent(owner, key -> new ArrayList<>()).add(pod);
            ownerByPod.put(pod, owner);
        }
    }

    private void indexTemplateLabels() {
        snapshot.deployments().forEach(d -> templateLabels.put(id("deployment", name(d)), labelsOf(d.getSpec() == null ? null : d.getSpec().getTemplate())));
        snapshot.statefulSets().forEach(d -> templateLabels.put(id("statefulset", name(d)), labelsOf(d.getSpec() == null ? null : d.getSpec().getTemplate())));
        snapshot.daemonSets().forEach(d -> templateLabels.put(id("daemonset", name(d)), labelsOf(d.getSpec() == null ? null : d.getSpec().getTemplate())));
        snapshot.cronJobs().forEach(c -> templateLabels.put(id("cronjob", name(c)), Optional.ofNullable(c.getSpec())
                .map(s -> s.getJobTemplate()).map(t -> t.getSpec()).map(s -> s.getTemplate()).map(TopologyBuilder::labelsOf).orElse(Map.of())));
    }

    private static Map<String, String> labelsOf(PodTemplateSpec template) {
        return Optional.ofNullable(template).map(t -> t.getMetadata()).map(m -> m.getLabels()).orElse(Map.of());
    }

    private List<Pod> standalonePods() {
        return sorted(snapshot.pods()).stream()
                .filter(pod -> podsByOwner.containsKey(id("pod", name(pod))))
                .toList();
    }

    private List<Pod> podsOf(String ownerId) {
        return podsByOwner.getOrDefault(ownerId, List.of());
    }

    // ------------------------------------------------------------------ workloads

    private void addDeployment(Deployment deployment) {
        int desired = Optional.ofNullable(deployment.getSpec()).map(s -> s.getReplicas()).orElse(1);
        int ready = Optional.ofNullable(deployment.getStatus()).map(s -> s.getReadyReplicas()).orElse(0);
        addReplicatedWorkload("deployment", deployment, desired, ready, null);
        addContainers(id("deployment", name(deployment)), template(deployment.getSpec() == null ? null : deployment.getSpec().getTemplate()));
    }

    private void addStatefulSet(StatefulSet statefulSet) {
        int desired = Optional.ofNullable(statefulSet.getSpec()).map(s -> s.getReplicas()).orElse(1);
        int ready = Optional.ofNullable(statefulSet.getStatus()).map(s -> s.getReadyReplicas()).orElse(0);
        addReplicatedWorkload("statefulset", statefulSet, desired, ready, null);
        addContainers(id("statefulset", name(statefulSet)), template(statefulSet.getSpec() == null ? null : statefulSet.getSpec().getTemplate()));
    }

    private void addDaemonSet(DaemonSet daemonSet) {
        int desired = Optional.ofNullable(daemonSet.getStatus()).map(s -> s.getDesiredNumberScheduled()).orElse(0);
        int ready = Optional.ofNullable(daemonSet.getStatus()).map(s -> s.getNumberReady()).orElse(0);
        addReplicatedWorkload("daemonset", daemonSet, desired, ready, null);
        addContainers(id("daemonset", name(daemonSet)), template(daemonSet.getSpec() == null ? null : daemonSet.getSpec().getTemplate()));
    }

    private void addReplicatedWorkload(String kind, HasMetadata workload, int desired, int ready, String detail) {
        String nodeId = id(kind, name(workload));
        List<Pod> pods = podsOf(nodeId);
        String podFailure = pods.stream().map(PodHealth::failureReason).filter(r -> !r.isEmpty()).findFirst().orElse("");
        boolean healthy = podFailure.isEmpty() && (desired == 0 || ready >= desired);
        String reason = !podFailure.isEmpty() ? podFailure : healthy ? null : ready + "/" + desired + " pods ready";
        String status = desired == 0 ? "scaled to 0" : ready + "/" + desired + " ready";
        int restarts = pods.stream().mapToInt(PodHealth::restarts).sum();
        String info = joinNonBlank(detail, restarts > 0 ? restarts + " restarts" : null, pods.size() + " pods");
        // Rolling out / scaling: pods starting or terminating, or a pod count that does not match yet.
        boolean active = podFailure.isEmpty()
                && (pods.stream().anyMatch(PodHealth::isTransitioning) || pods.size() != desired);
        put(new TopologyNodeDTO(nodeId, kind, name(workload), status, healthy, reason, desired, ready, info, null, null, active, true));
    }

    private void addCronJob(CronJob cronJob) {
        String nodeId = id("cronjob", name(cronJob));
        boolean suspended = Optional.ofNullable(cronJob.getSpec()).map(s -> Boolean.TRUE.equals(s.getSuspend())).orElse(false);
        String schedule = Optional.ofNullable(cronJob.getSpec()).map(s -> s.getSchedule()).orElse("");
        String last = Optional.ofNullable(cronJob.getStatus()).map(s -> s.getLastScheduleTime()).orElse(null);
        put(new TopologyNodeDTO(nodeId, "cronjob", name(cronJob), suspended ? "suspended" : schedule, true, null,
                null, null, joinNonBlank("schedule " + schedule, last != null ? "last run " + last : null), null, null, false, false));
        PodSpec spec = Optional.ofNullable(cronJob.getSpec())
                .map(s -> s.getJobTemplate())
                .map(t -> t.getSpec())
                .map(s -> s.getTemplate())
                .map(PodTemplateSpec::getSpec)
                .orElse(null);
        addContainers(nodeId, spec);
    }

    private void addJob(Job job) {
        String nodeId = id("job", name(job));
        var status = Optional.ofNullable(job.getStatus());
        int active = status.map(s -> s.getActive()).orElse(0);
        int succeeded = status.map(s -> s.getSucceeded()).orElse(0);
        int failed = status.map(s -> s.getFailed()).orElse(0);
        Optional<JobCondition> failedCondition = status.map(s -> s.getConditions()).orElse(List.of()).stream()
                .filter(c -> "Failed".equals(c.getType()) && "True".equalsIgnoreCase(c.getStatus()))
                .findFirst();
        boolean complete = status.map(s -> s.getConditions()).orElse(List.of()).stream()
                .anyMatch(c -> "Complete".equals(c.getType()) && "True".equalsIgnoreCase(c.getStatus()));
        String state = failedCondition.isPresent() ? "failed" : complete ? "complete" : active > 0 ? "running" : "pending";
        boolean healthy = failedCondition.isEmpty();
        String reason = failedCondition.map(c -> Optional.ofNullable(c.getReason()).orElse("Failed")).orElse(null);
        put(new TopologyNodeDTO(nodeId, "job", name(job), state, healthy, reason, null, null,
                succeeded + " succeeded · " + failed + " failed", null, null, failedCondition.isEmpty() && active > 0, true));
        if (!cronJobOwnedJobs.contains(name(job))) {
            addContainers(nodeId, template(job.getSpec() == null ? null : job.getSpec().getTemplate()));
        } else {
            controller(job).ifPresent(ref -> link(id("cronjob", ref.getName()), nodeId, "Owns"));
        }
    }

    private void addStandalonePod(Pod pod) {
        String nodeId = id("pod", name(pod));
        String failure = PodHealth.failureReason(pod);
        String phase = PodHealth.phase(pod);
        boolean ok = failure.isEmpty() && ("Succeeded".equalsIgnoreCase(phase) || PodHealth.isReady(pod));
        String reason = !failure.isEmpty() ? failure : ok ? null : "Not ready";
        String owner = controller(pod).map(ref -> ref.getKind() + "/" + ref.getName()).orElse(null);
        String detail = joinNonBlank(owner != null ? "controlled by " + owner : "standalone pod",
                Optional.ofNullable(pod.getSpec()).map(PodSpec::getNodeName).map(n -> "node " + n).orElse(null),
                PodHealth.restarts(pod) > 0 ? PodHealth.restarts(pod) + " restarts" : null);
        put(new TopologyNodeDTO(nodeId, "pod", name(pod), !failure.isEmpty() ? failure : phase, ok, reason,
                null, null, detail, null, null, PodHealth.isTransitioning(pod), true));
        addContainers(nodeId, pod.getSpec());
    }

    private void addContainers(String ownerId, PodSpec spec) {
        if (spec == null) {
            return;
        }
        List<Pod> pods = podsOf(ownerId);
        Optional.ofNullable(spec.getInitContainers()).orElse(List.of()).forEach(container ->
                addContainer(ownerId, container, "Always".equals(container.getRestartPolicy()) ? "SIDECAR" : "INIT", pods));
        List<Container> containers = Optional.ofNullable(spec.getContainers()).orElse(List.of());
        for (int i = 0; i < containers.size(); i++) {
            Container container = containers.get(i);
            String role = i > 0 && PodHealth.isSidecarName(container.getName()) ? "SIDECAR" : "MAIN";
            addContainer(ownerId, container, role, pods);
        }
    }

    private void addContainer(String ownerId, Container container, String role, List<Pod> pods) {
        String nodeId = "container/" + ownerId + "/" + container.getName();
        List<ContainerStatus> statuses = pods.stream()
                .flatMap(pod -> PodHealth.allContainerStatuses(pod).stream())
                .filter(cs -> Objects.equals(cs.getName(), container.getName()))
                .toList();
        String failure = statuses.stream().map(PodHealth::containerFailure).filter(r -> !r.isEmpty()).findFirst().orElse("");
        int restarts = statuses.stream().mapToInt(cs -> Optional.ofNullable(cs.getRestartCount()).orElse(0)).sum();
        long ready = statuses.stream().filter(cs -> Boolean.TRUE.equals(cs.getReady())).count();
        String status = !failure.isEmpty() ? failure
                : statuses.isEmpty() ? "no pods"
                : "INIT".equals(role) ? "init" : ready + "/" + statuses.size() + " ready";
        String detail = joinNonBlank(container.getImage(), restarts > 0 ? restarts + " restarts" : null);
        put(new TopologyNodeDTO(nodeId, "container", container.getName(), status, failure.isEmpty(),
                failure.isEmpty() ? null : failure, null, null, detail, role, ownerId, false, false));
        link(ownerId, nodeId, "Container");
    }

    // ------------------------------------------------------------------ configuration

    private void addService(Service service) {
        String nodeId = id("service", name(service));
        var spec = Optional.ofNullable(service.getSpec());
        String type = spec.map(s -> s.getType()).orElse("ClusterIP");
        String ports = spec.map(s -> s.getPorts()).orElse(List.of()).stream()
                .map(this::formatPort)
                .collect(Collectors.joining(", "));
        Map<String, String> selector = spec.map(s -> s.getSelector()).orElse(Map.of());
        List<Pod> selected = selectedPods(selector);
        long ready = selected.stream().filter(PodHealth::isReady).count();
        boolean external = "ExternalName".equals(type);
        boolean healthy = external || selector.isEmpty() || ready > 0;
        String reason = healthy ? null : selected.isEmpty() ? "No pods match the selector" : "No ready endpoints";
        String status = external ? spec.map(s -> s.getExternalName()).orElse("external")
                : selector.isEmpty() ? "no selector" : ready + " endpoints";
        put(new TopologyNodeDTO(nodeId, "service", name(service), status, healthy, reason, null, null,
                joinNonBlank(type, ports.isEmpty() ? null : ports, spec.map(s -> s.getClusterIP()).orElse(null)),
                type, null, false, false));
    }

    private void linkService(Service service) {
        Map<String, String> selector = Optional.ofNullable(service.getSpec()).map(s -> s.getSelector()).orElse(Map.of());
        String serviceId = id("service", name(service));
        if (selector.isEmpty()) {
            return;
        }
        LabelSelector labelSelector = new LabelSelector(null, selector);
        selectorTargets(labelSelector).forEach(owner -> link(serviceId, owner, "Expose"));
    }

    /**
     * "Use" keeps the designer meaning: a workload uses another Service (DB, API...).
     * Observed when the pod template, or a ConfigMap / Secret it loads (env, envFrom or mounted file),
     * names the Service as a host. Secret values are decoded in memory only to look for host names:
     * {@code db}, {@code db:5432}, {@code db.shop}, {@code db.shop.svc.cluster.local}, URLs included.
     */
    private void linkServiceClients() {
        List<Service> services = sorted(snapshot.services());
        if (services.isEmpty()) {
            return;
        }
        Map<String, java.util.regex.Pattern> patterns = new LinkedHashMap<>();
        services.forEach(service -> patterns.put(id("service", name(service)), hostPattern(name(service))));
        Map<String, String> configText = new HashMap<>();
        snapshot.configMaps().forEach(cm -> configText.put(name(cm),
                String.join("\n", Optional.ofNullable(cm.getData()).orElse(Map.of()).values())));
        Map<String, String> secretText = new HashMap<>();
        snapshot.secrets().stream()
                .filter(secret -> !HIDDEN_SECRET_TYPES.contains(Optional.ofNullable(secret.getType()).orElse("")))
                .forEach(secret -> secretText.put(name(secret), decodeSecretValues(secret)));

        clientTemplates().forEach((ownerId, spec) -> {
            String text = clientText(spec, configText, secretText);
            if (text.isEmpty()) {
                return;
            }
            Set<String> exposing = links.values().stream()
                    .filter(l -> "Expose".equals(l.type()) && l.to().equals(ownerId) && l.from().startsWith("service/"))
                    .map(TopologyLinkDTO::from)
                    .collect(Collectors.toSet());
            patterns.forEach((serviceId, pattern) -> {
                if (!exposing.contains(serviceId) && pattern.matcher(text).find()) {
                    link(ownerId, serviceId, "Use");
                }
            });
        });
    }

    private Map<String, PodSpec> clientTemplates() {
        Map<String, PodSpec> templates = new LinkedHashMap<>();
        sorted(snapshot.deployments()).forEach(d -> templates.put(id("deployment", name(d)), template(d.getSpec() == null ? null : d.getSpec().getTemplate())));
        sorted(snapshot.statefulSets()).forEach(d -> templates.put(id("statefulset", name(d)), template(d.getSpec() == null ? null : d.getSpec().getTemplate())));
        sorted(snapshot.daemonSets()).forEach(d -> templates.put(id("daemonset", name(d)), template(d.getSpec() == null ? null : d.getSpec().getTemplate())));
        sorted(snapshot.cronJobs()).forEach(c -> templates.put(id("cronjob", name(c)), Optional.ofNullable(c.getSpec())
                .map(s -> s.getJobTemplate()).map(t -> t.getSpec()).map(s -> s.getTemplate()).map(PodTemplateSpec::getSpec).orElse(null)));
        sorted(snapshot.jobs()).stream().filter(job -> !cronJobOwnedJobs.contains(name(job)))
                .forEach(job -> templates.put(id("job", name(job)), template(job.getSpec() == null ? null : job.getSpec().getTemplate())));
        standalonePods().forEach(pod -> templates.put(id("pod", name(pod)), pod.getSpec()));
        templates.values().removeIf(Objects::isNull);
        return templates;
    }

    private static String decodeSecretValues(Secret secret) {
        StringBuilder text = new StringBuilder();
        Optional.ofNullable(secret.getStringData()).orElse(Map.of()).values().forEach(value -> text.append(value).append('\n'));
        Optional.ofNullable(secret.getData()).orElse(Map.of()).values().forEach(value -> {
            try {
                text.append(new String(java.util.Base64.getDecoder().decode(value), java.nio.charset.StandardCharsets.UTF_8)).append('\n');
            } catch (IllegalArgumentException ignored) {
                // Not base64: nothing to scan.
            }
        });
        return text.toString();
    }

    private static String clientText(PodSpec spec, Map<String, String> configText, Map<String, String> secretText) {
        StringBuilder text = new StringBuilder();
        Optional.ofNullable(spec.getVolumes()).orElse(List.of()).forEach(volume -> {
            if (volume.getConfigMap() != null) {
                text.append(configText.getOrDefault(volume.getConfigMap().getName(), "")).append('\n');
            }
            if (volume.getSecret() != null) {
                text.append(secretText.getOrDefault(volume.getSecret().getSecretName(), "")).append('\n');
            }
            if (volume.getProjected() != null) {
                Optional.ofNullable(volume.getProjected().getSources()).orElse(List.of()).forEach(source -> {
                    if (source.getConfigMap() != null) {
                        text.append(configText.getOrDefault(source.getConfigMap().getName(), "")).append('\n');
                    }
                    if (source.getSecret() != null) {
                        text.append(secretText.getOrDefault(source.getSecret().getName(), "")).append('\n');
                    }
                });
            }
        });
        List<Container> containers = new ArrayList<>();
        Optional.ofNullable(spec.getInitContainers()).ifPresent(containers::addAll);
        Optional.ofNullable(spec.getContainers()).ifPresent(containers::addAll);
        for (Container container : containers) {
            Optional.ofNullable(container.getEnv()).orElse(List.of()).forEach(env -> {
                if (env.getValue() != null) {
                    text.append(env.getValue()).append('\n');
                }
                if (env.getValueFrom() != null && env.getValueFrom().getConfigMapKeyRef() != null) {
                    text.append(configText.getOrDefault(env.getValueFrom().getConfigMapKeyRef().getName(), "")).append('\n');
                }
                if (env.getValueFrom() != null && env.getValueFrom().getSecretKeyRef() != null) {
                    text.append(secretText.getOrDefault(env.getValueFrom().getSecretKeyRef().getName(), "")).append('\n');
                }
            });
            Optional.ofNullable(container.getEnvFrom()).orElse(List.of()).forEach(source -> {
                if (source.getConfigMapRef() != null) {
                    text.append(configText.getOrDefault(source.getConfigMapRef().getName(), "")).append('\n');
                }
                if (source.getSecretRef() != null) {
                    text.append(secretText.getOrDefault(source.getSecretRef().getName(), "")).append('\n');
                }
            });
            Optional.ofNullable(container.getArgs()).ifPresent(args -> text.append(String.join(" ", args)).append('\n'));
            Optional.ofNullable(container.getCommand()).ifPresent(command -> text.append(String.join(" ", command)).append('\n'));
        }
        return text.toString();
    }

    private java.util.regex.Pattern hostPattern(String serviceName) {
        String host = java.util.regex.Pattern.quote(serviceName)
                + "(\\." + java.util.regex.Pattern.quote(snapshot.namespace()) + "(\\.svc(\\.cluster\\.local)?)?)?";
        // The name must stand alone as a host: start of text, after "//", "@", "=", whitespace or quotes,
        // and end before a port, a path, whitespace, quotes or the end of text.
        return java.util.regex.Pattern.compile("(^|[\\s/@=\"',;])" + host + "(?=$|[:/\\s\"',;?])", java.util.regex.Pattern.MULTILINE);
    }

    private void addConfigMap(ConfigMap configMap) {
        int keys = Optional.ofNullable(configMap.getData()).map(Map::size).orElse(0)
                + Optional.ofNullable(configMap.getBinaryData()).map(Map::size).orElse(0);
        put(new TopologyNodeDTO(id("configmap", name(configMap)), "configmap", name(configMap), keys + " keys",
                true, null, null, null, keys + " keys", null, null, false, false));
    }

    private void addSecret(Secret secret) {
        int keys = Optional.ofNullable(secret.getData()).map(Map::size).orElse(0);
        String type = Optional.ofNullable(secret.getType()).orElse("Opaque");
        put(new TopologyNodeDTO(id("secret", name(secret)), "secret", name(secret), keys + " keys",
                true, null, null, null, joinNonBlank(type, keys + " keys"), type, null, false, false));
    }

    private void addPvc(PersistentVolumeClaim pvc) {
        String phase = Optional.ofNullable(pvc.getStatus()).map(s -> s.getPhase()).orElse("Pending");
        String storageClass = Optional.ofNullable(pvc.getSpec()).map(s -> s.getStorageClassName()).orElse(null);
        String capacity = Optional.ofNullable(pvc.getStatus()).map(s -> s.getCapacity()).map(c -> c.get("storage"))
                .map(Object::toString).orElse(null);
        boolean bound = "Bound".equals(phase);
        put(new TopologyNodeDTO(id("pvc", name(pvc)), "pvc", name(pvc), phase, bound, bound ? null : "Claim is " + phase,
                null, null, joinNonBlank(capacity, storageClass != null ? "class " + storageClass : null), null, null, false, false));
    }

    // ------------------------------------------------------------------ references

    private void linkStatefulSet(StatefulSet statefulSet) {
        String nodeId = id("statefulset", name(statefulSet));
        linkTemplate(nodeId, template(statefulSet.getSpec() == null ? null : statefulSet.getSpec().getTemplate()));
        Optional.ofNullable(statefulSet.getSpec()).map(s -> s.getVolumeClaimTemplates()).orElse(List.of())
                .forEach(claimTemplate -> {
                    String prefix = name(claimTemplate) + "-" + name(statefulSet) + "-";
                    snapshot.persistentVolumeClaims().stream()
                            .filter(pvc -> name(pvc).startsWith(prefix))
                            .forEach(pvc -> link(nodeId, id("pvc", name(pvc)), "Expose"));
                });
    }

    private void linkCronJob(CronJob cronJob) {
        PodSpec spec = Optional.ofNullable(cronJob.getSpec())
                .map(s -> s.getJobTemplate())
                .map(t -> t.getSpec())
                .map(s -> s.getTemplate())
                .map(PodTemplateSpec::getSpec)
                .orElse(null);
        linkTemplate(id("cronjob", name(cronJob)), spec);
    }

    /**
     * Links a workload to the ConfigMaps, Secrets, PVCs and ServiceAccount its pod template references.
     * A reference to a missing object (that is not optional) is drawn as an unhealthy node.
     */
    private void linkTemplate(String ownerId, PodSpec spec) {
        if (spec == null) {
            return;
        }
        Optional.ofNullable(spec.getVolumes()).orElse(List.of()).forEach(volume -> {
            if (volume.getConfigMap() != null) {
                reference(ownerId, "configmap", volume.getConfigMap().getName(), volume.getConfigMap().getOptional());
            }
            if (volume.getSecret() != null) {
                reference(ownerId, "secret", volume.getSecret().getSecretName(), volume.getSecret().getOptional());
            }
            if (volume.getPersistentVolumeClaim() != null) {
                reference(ownerId, "pvc", volume.getPersistentVolumeClaim().getClaimName(), false);
            }
            if (volume.getProjected() != null) {
                Optional.ofNullable(volume.getProjected().getSources()).orElse(List.of()).forEach(source -> {
                    if (source.getConfigMap() != null) {
                        reference(ownerId, "configmap", source.getConfigMap().getName(), source.getConfigMap().getOptional());
                    }
                    if (source.getSecret() != null) {
                        reference(ownerId, "secret", source.getSecret().getName(), source.getSecret().getOptional());
                    }
                });
            }
        });
        List<Container> containers = new ArrayList<>();
        Optional.ofNullable(spec.getInitContainers()).ifPresent(containers::addAll);
        Optional.ofNullable(spec.getContainers()).ifPresent(containers::addAll);
        containers.forEach(container -> {
            Optional.ofNullable(container.getEnvFrom()).orElse(List.of()).forEach(source -> {
                if (source.getConfigMapRef() != null) {
                    reference(ownerId, "configmap", source.getConfigMapRef().getName(), source.getConfigMapRef().getOptional());
                }
                if (source.getSecretRef() != null) {
                    reference(ownerId, "secret", source.getSecretRef().getName(), source.getSecretRef().getOptional());
                }
            });
            Optional.ofNullable(container.getEnv()).orElse(List.of()).forEach(env -> {
                if (env.getValueFrom() == null) {
                    return;
                }
                if (env.getValueFrom().getConfigMapKeyRef() != null) {
                    reference(ownerId, "configmap", env.getValueFrom().getConfigMapKeyRef().getName(), env.getValueFrom().getConfigMapKeyRef().getOptional());
                }
                if (env.getValueFrom().getSecretKeyRef() != null) {
                    reference(ownerId, "secret", env.getValueFrom().getSecretKeyRef().getName(), env.getValueFrom().getSecretKeyRef().getOptional());
                }
            });
        });
        Optional.ofNullable(spec.getImagePullSecrets()).orElse(List.of())
                .forEach(ref -> reference(ownerId, "secret", ref.getName(), true));

        String serviceAccount = firstNonBlank(spec.getServiceAccountName(), spec.getServiceAccount());
        if (serviceAccount != null) {
            ensureServiceAccount(serviceAccount);
            link(id("serviceaccount", serviceAccount), ownerId, "serviceAccountBinding");
        }
    }

    private void reference(String ownerId, String kind, String targetName, Boolean optional) {
        if (targetName == null || targetName.isBlank()) {
            return;
        }
        if ("configmap".equals(kind) && HIDDEN_CONFIG_MAPS.contains(targetName)) {
            return;
        }
        String targetId = id(kind, targetName);
        if (!nodes.containsKey(targetId)) {
            if (Boolean.TRUE.equals(optional) || "secret".equals(kind) && isHiddenSecret(targetName)) {
                return;
            }
            put(new TopologyNodeDTO(targetId, kind, targetName, "missing", false, "Referenced but not found",
                    null, null, "referenced by " + ownerId, null, null, false, false));
        }
        if ("pvc".equals(kind)) {
            link(ownerId, targetId, "Expose");
        } else {
            // Designer semantics: configuration feeds the workload (ConfigMap/Secret → workload).
            link(targetId, ownerId, "Expose");
        }
    }

    private boolean isHiddenSecret(String secretName) {
        return snapshot.secrets().stream()
                .anyMatch(secret -> secretName.equals(name(secret))
                        && HIDDEN_SECRET_TYPES.contains(Optional.ofNullable(secret.getType()).orElse("")));
    }

    // ------------------------------------------------------------------ selectors

    /**
     * Owners (workloads or standalone pods) selected by a label selector: owners of the running pods
     * that match, plus workloads whose pod template matches (so a workload scaled to 0 keeps its links).
     */
    private List<String> selectorTargets(LabelSelector selector) {
        if (selector == null || isEmpty(selector)) {
            return List.of();
        }
        List<String> targets = new ArrayList<>();
        snapshot.pods().stream()
                .filter(pod -> matches(selector, Optional.ofNullable(pod.getMetadata()).map(m -> m.getLabels()).orElse(Map.of())))
                .map(this::ownerOf)
                .forEach(targets::add);
        templateLabels.forEach((ownerId, labels) -> {
            if (!labels.isEmpty() && matches(selector, labels)) {
                targets.add(ownerId);
            }
        });
        return targets.stream().distinct().toList();
    }

    private static boolean isEmpty(LabelSelector selector) {
        return (selector.getMatchLabels() == null || selector.getMatchLabels().isEmpty())
                && (selector.getMatchExpressions() == null || selector.getMatchExpressions().isEmpty());
    }

    static boolean matches(LabelSelector selector, Map<String, String> labels) {
        Map<String, String> safeLabels = labels == null ? Map.of() : labels;
        boolean labelsMatch = Optional.ofNullable(selector.getMatchLabels()).orElse(Map.of()).entrySet().stream()
                .allMatch(e -> Objects.equals(safeLabels.get(e.getKey()), e.getValue()));
        if (!labelsMatch) {
            return false;
        }
        for (LabelSelectorRequirement requirement : Optional.ofNullable(selector.getMatchExpressions()).orElse(List.of())) {
            String value = safeLabels.get(requirement.getKey());
            List<String> values = Optional.ofNullable(requirement.getValues()).orElse(List.of());
            boolean ok = switch (Optional.ofNullable(requirement.getOperator()).orElse("")) {
                case "In" -> value != null && values.contains(value);
                case "NotIn" -> value == null || !values.contains(value);
                case "Exists" -> safeLabels.containsKey(requirement.getKey());
                case "DoesNotExist" -> !safeLabels.containsKey(requirement.getKey());
                default -> false;
            };
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ traffic: Ingress, VirtualService

    private void linkGoverningService(StatefulSet statefulSet) {
        String serviceName = Optional.ofNullable(statefulSet.getSpec()).map(s -> s.getServiceName()).orElse(null);
        if (serviceName != null && nodes.containsKey(id("service", serviceName))) {
            link(id("service", serviceName), id("statefulset", name(statefulSet)), "Expose");
        }
    }

    /**
     * Ingress blocks keep the designer orientation: Service → Ingress ("Expose"),
     * TLS Secret → Ingress (configuration feeds the object that uses it).
     */
    private void addIngress(Ingress ingress) {
        String nodeId = id("ingress", name(ingress));
        var spec = Optional.ofNullable(ingress.getSpec());
        List<String> hosts = spec.map(s -> s.getRules()).orElse(List.of()).stream()
                .map(rule -> rule.getHost() == null ? "*" : rule.getHost())
                .distinct().toList();
        String address = Optional.ofNullable(ingress.getStatus()).map(s -> s.getLoadBalancer()).map(lb -> lb.getIngress())
                .orElse(List.of()).stream()
                .map(lb -> lb.getIp() != null ? lb.getIp() : lb.getHostname())
                .filter(Objects::nonNull).findFirst().orElse(null);
        String className = spec.map(s -> s.getIngressClassName()).orElse(null);
        put(new TopologyNodeDTO(nodeId, "ingress", name(ingress), address != null ? address : "no address", true, null,
                null, null, joinNonBlank(String.join(", ", hosts), className != null ? "class " + className : null),
                null, null, false, false));

        List<IngressBackend> backends = new ArrayList<>();
        spec.map(s -> s.getDefaultBackend()).ifPresent(backends::add);
        spec.map(s -> s.getRules()).orElse(List.of()).forEach(rule -> Optional.ofNullable(rule.getHttp())
                .map(http -> http.getPaths()).orElse(List.of())
                .forEach(path -> Optional.ofNullable(path.getBackend()).ifPresent(backends::add)));
        backends.stream()
                .map(backend -> backend.getService() == null ? null : backend.getService().getName())
                .filter(Objects::nonNull)
                .distinct()
                .forEach(serviceName -> {
                    ensureReferencedService(serviceName, nodeId);
                    link(id("service", serviceName), nodeId, "Expose");
                });
        spec.map(s -> s.getTls()).orElse(List.of()).stream()
                .map(tls -> tls.getSecretName())
                .filter(Objects::nonNull)
                .distinct()
                .forEach(secretName -> reference(nodeId, "secret", secretName, false));
    }

    /** Istio VirtualService, drawn like the designer "istio" block: Service → VirtualService. */
    @SuppressWarnings("unchecked")
    private void addVirtualService(GenericKubernetesResource virtualService) {
        String nodeId = id("virtualservice", name(virtualService));
        Map<String, Object> spec = Optional.ofNullable(virtualService.getAdditionalProperties())
                .map(p -> p.get("spec")).filter(Map.class::isInstance).map(v -> (Map<String, Object>) v).orElse(Map.of());
        List<String> hosts = stringList(spec.get("hosts"));
        List<String> gateways = stringList(spec.get("gateways"));
        put(new TopologyNodeDTO(nodeId, "virtualservice", name(virtualService), hosts.isEmpty() ? "no hosts" : hosts.get(0),
                true, null, null, null,
                joinNonBlank(String.join(", ", hosts), gateways.isEmpty() ? null : "gateways " + String.join(", ", gateways)),
                null, null, false, false));
        java.util.Set<String> destinations = new java.util.LinkedHashSet<>();
        for (String section : List.of("http", "tcp", "tls")) {
            Object routes = spec.get(section);
            if (!(routes instanceof List<?> routeList)) {
                continue;
            }
            for (Object route : routeList) {
                if (!(route instanceof Map<?, ?> routeMap) || !(routeMap.get("route") instanceof List<?> targets)) {
                    continue;
                }
                for (Object target : targets) {
                    if (target instanceof Map<?, ?> targetMap && targetMap.get("destination") instanceof Map<?, ?> destination
                            && destination.get("host") instanceof String host) {
                        String serviceName = localServiceName(host);
                        if (serviceName != null) {
                            destinations.add(serviceName);
                        }
                    }
                }
            }
        }
        destinations.forEach(serviceName -> {
            ensureReferencedService(serviceName, nodeId);
            link(id("service", serviceName), nodeId, "Expose");
        });
    }

    /** {@code reviews}, {@code reviews.shop}, {@code reviews.shop.svc.cluster.local} → reviews; other hosts are external. */
    private String localServiceName(String host) {
        String[] parts = host.split("\\.");
        if (parts.length == 1) {
            return parts[0];
        }
        return parts[1].equals(snapshot.namespace()) ? parts[0] : null;
    }

    private void ensureReferencedService(String serviceName, String referencedBy) {
        String serviceId = id("service", serviceName);
        if (!nodes.containsKey(serviceId)) {
            put(new TopologyNodeDTO(serviceId, "service", serviceName, "missing", false, "Referenced but not found",
                    null, null, "referenced by " + referencedBy, null, null, false, false));
        }
    }

    private static List<String> stringList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().filter(String.class::isInstance).map(String.class::cast).toList();
    }

    // ------------------------------------------------------------------ policies: HPA, PDB, NetworkPolicy

    /** Policies use "appliesTo", like the designer access policies: policy → workload. */
    private void addAutoscaler(HorizontalPodAutoscaler autoscaler) {
        String nodeId = id("hpa", name(autoscaler));
        var spec = Optional.ofNullable(autoscaler.getSpec());
        var status = Optional.ofNullable(autoscaler.getStatus());
        int min = spec.map(s -> s.getMinReplicas()).orElse(1);
        int max = spec.map(s -> s.getMaxReplicas()).orElse(0);
        int current = status.map(s -> s.getCurrentReplicas()).orElse(0);
        int desired = status.map(s -> s.getDesiredReplicas()).orElse(0);
        var failing = status.map(s -> s.getConditions()).orElse(List.of()).stream()
                .filter(c -> ("ScalingActive".equals(c.getType()) || "AbleToScale".equals(c.getType())) && "False".equalsIgnoreCase(c.getStatus()))
                .findFirst();
        var target = spec.map(s -> s.getScaleTargetRef()).orElse(null);
        String targetId = target == null ? null : switch (Optional.ofNullable(target.getKind()).orElse("")) {
            case "Deployment" -> id("deployment", target.getName());
            case "StatefulSet" -> id("statefulset", target.getName());
            default -> null;
        };
        boolean targetFound = targetId != null && nodes.containsKey(targetId);
        boolean healthy = failing.isEmpty() && (targetId == null || targetFound);
        String reason = failing.map(c -> Optional.ofNullable(c.getReason()).orElse(c.getType()) + ": " + Optional.ofNullable(c.getMessage()).orElse(""))
                .orElse(targetId != null && !targetFound ? "Scale target " + target.getName() + " not found" : null);
        String metrics = spec.map(s -> s.getMetrics()).orElse(List.of()).stream()
                .map(metric -> metric.getResource() != null ? metric.getResource().getName() : metric.getType())
                .filter(Objects::nonNull).collect(Collectors.joining(", "));
        put(new TopologyNodeDTO(nodeId, "hpa", name(autoscaler), current + "→" + desired + " (" + min + "-" + max + ")", healthy, reason,
                null, null, joinNonBlank(target != null ? "scales " + target.getKind() + " " + target.getName() : null,
                metrics.isEmpty() ? null : "on " + metrics), null, null, false, false));
        if (targetFound) {
            link(nodeId, targetId, "appliesTo");
        }
    }

    private void addDisruptionBudget(PodDisruptionBudget budget) {
        String nodeId = id("pdb", name(budget));
        var spec = Optional.ofNullable(budget.getSpec());
        var status = Optional.ofNullable(budget.getStatus());
        int healthyPods = status.map(s -> s.getCurrentHealthy()).orElse(0);
        int wanted = status.map(s -> s.getDesiredHealthy()).orElse(0);
        int allowed = status.map(s -> s.getDisruptionsAllowed()).orElse(0);
        String rule = spec.map(s -> s.getMinAvailable() != null ? "minAvailable " + intOrString(s.getMinAvailable())
                : s.getMaxUnavailable() != null ? "maxUnavailable " + intOrString(s.getMaxUnavailable()) : null).orElse(null);
        boolean healthy = healthyPods >= wanted;
        put(new TopologyNodeDTO(nodeId, "pdb", name(budget), allowed + " disruptions allowed", healthy,
                healthy ? null : healthyPods + "/" + wanted + " healthy pods", null, null,
                joinNonBlank(rule, healthyPods + "/" + wanted + " healthy"), null, null, false, false));
        selectorTargets(spec.map(s -> s.getSelector()).orElse(null)).forEach(target -> link(nodeId, target, "appliesTo"));
    }

    private void addNetworkPolicy(NetworkPolicy policy) {
        String nodeId = id("networkpolicy", name(policy));
        var spec = Optional.ofNullable(policy.getSpec());
        List<String> types = spec.map(s -> s.getPolicyTypes()).orElse(List.of());
        LabelSelector selector = spec.map(s -> s.getPodSelector()).orElse(null);
        boolean allPods = selector == null || isEmpty(selector);
        int ingressRules = spec.map(s -> s.getIngress()).map(List::size).orElse(0);
        int egressRules = spec.map(s -> s.getEgress()).map(List::size).orElse(0);
        put(new TopologyNodeDTO(nodeId, "networkpolicy", name(policy), types.isEmpty() ? "Ingress" : String.join("+", types), true, null,
                null, null, joinNonBlank(allPods ? "applies to every pod of the namespace" : null,
                ingressRules + " ingress rules", egressRules + " egress rules"), null, null, false, false));
        if (!allPods) {
            selectorTargets(selector).forEach(target -> link(nodeId, target, "appliesTo"));
        }
    }

    private static String intOrString(io.fabric8.kubernetes.api.model.IntOrString value) {
        return value.getStrVal() != null ? value.getStrVal() : String.valueOf(value.getIntVal());
    }

    // ------------------------------------------------------------------ owners and account secrets

    /** ServiceAccount image pull secrets and token secrets feed the account (Secret → ServiceAccount). */
    private void linkServiceAccountSecrets() {
        snapshot.serviceAccounts().forEach(account -> {
            String accountId = id("serviceaccount", name(account));
            if (!nodes.containsKey(accountId)) {
                return;
            }
            Optional.ofNullable(account.getImagePullSecrets()).orElse(List.of())
                    .forEach(ref -> reference(accountId, "secret", ref.getName(), true));
        });
    }

    /**
     * Objects controlled by something that is not a built-in workload (an operator's custom resource,
     * e.g. a database cluster or a certificate) get a "cr" block owning them.
     */
    private void addCustomResourceOwners() {
        List<HasMetadata> owned = new ArrayList<>();
        owned.addAll(snapshot.deployments());
        owned.addAll(snapshot.statefulSets());
        owned.addAll(snapshot.daemonSets());
        owned.addAll(snapshot.cronJobs());
        owned.addAll(snapshot.jobs());
        owned.addAll(standalonePods());
        owned.addAll(snapshot.services());
        owned.addAll(snapshot.configMaps());
        owned.addAll(snapshot.secrets());
        owned.addAll(snapshot.persistentVolumeClaims());
        owned.addAll(list(snapshot.ingresses()));
        for (HasMetadata object : owned) {
            String objectId = nodeIdOf(object);
            if (objectId == null || !nodes.containsKey(objectId)) {
                continue;
            }
            controller(object)
                    .filter(ref -> ref.getKind() != null && !BUILT_IN_CONTROLLERS.contains(ref.getKind()))
                    .ifPresent(ref -> {
                        String ownerId = "cr/" + ref.getKind() + "/" + ref.getName();
                        if (!nodes.containsKey(ownerId)) {
                            put(new TopologyNodeDTO(ownerId, "cr", ref.getName(), ref.getKind(), true, null, null, null,
                                    ref.getApiVersion(), ref.getKind(), null, false, false));
                        }
                        link(ownerId, objectId, "Owns");
                    });
        }
    }

    private String nodeIdOf(HasMetadata object) {
        String kind = switch (Optional.ofNullable(object.getKind()).orElse(object.getClass().getSimpleName())) {
            case "Deployment" -> "deployment";
            case "StatefulSet" -> "statefulset";
            case "DaemonSet" -> "daemonset";
            case "CronJob" -> "cronjob";
            case "Job" -> "job";
            case "Pod" -> "pod";
            case "Service" -> "service";
            case "ConfigMap" -> "configmap";
            case "Secret" -> "secret";
            case "PersistentVolumeClaim" -> "pvc";
            case "Ingress" -> "ingress";
            default -> null;
        };
        return kind == null ? null : id(kind, name(object));
    }

    private static <T> List<T> list(List<T> values) {
        return values == null ? List.of() : values;
    }

    // ------------------------------------------------------------------ RBAC

    private void ensureServiceAccount(String accountName) {
        String nodeId = id("serviceaccount", accountName);
        if (nodes.containsKey(nodeId)) {
            return;
        }
        boolean exists = snapshot.serviceAccounts().stream().anyMatch(sa -> accountName.equals(name(sa)));
        put(new TopologyNodeDTO(nodeId, "serviceaccount", accountName, exists ? "active" : "missing", exists,
                exists ? null : "ServiceAccount not found", null, null, null, null, null, false, false));
    }

    private void addRole(Role role) {
        int rules = Optional.ofNullable(role.getRules()).map(List::size).orElse(0);
        put(new TopologyNodeDTO(id("role", name(role)), "role", name(role), rules + " rules", true, null,
                null, null, rules + " rules", "Role", null, false, false));
    }

    private void addRoleBinding(RoleBinding binding) {
        String bindingId = id("rolebinding", name(binding));
        List<Subject> subjects = Optional.ofNullable(binding.getSubjects()).orElse(List.of());
        String others = subjects.stream()
                .filter(subject -> !isLocalServiceAccount(subject))
                .map(subject -> subject.getKind() + " " + (subject.getNamespace() != null ? subject.getNamespace() + "/" : "") + subject.getName())
                .collect(Collectors.joining(", "));
        put(new TopologyNodeDTO(bindingId, "rolebinding", name(binding), subjects.size() + " subjects", true, null,
                null, null, others.isEmpty() ? null : "also binds " + others, "RoleBinding", null, false, false));

        var roleRef = binding.getRoleRef();
        if (roleRef != null && roleRef.getName() != null) {
            if ("ClusterRole".equals(roleRef.getKind())) {
                String clusterRoleId = id("clusterrole", roleRef.getName());
                if (!nodes.containsKey(clusterRoleId)) {
                    put(new TopologyNodeDTO(clusterRoleId, "role", roleRef.getName(), "cluster role", true, null,
                            null, null, "ClusterRole", "ClusterRole", null, false, false));
                }
                link(bindingId, clusterRoleId, "appliesTo");
            } else {
                String roleId = id("role", roleRef.getName());
                if (!nodes.containsKey(roleId)) {
                    put(new TopologyNodeDTO(roleId, "role", roleRef.getName(), "missing", false, "Role not found",
                            null, null, null, "Role", null, false, false));
                }
                link(bindingId, roleId, "appliesTo");
            }
        }
        subjects.stream().filter(this::isLocalServiceAccount).forEach(subject -> {
            ensureServiceAccount(subject.getName());
            link(bindingId, id("serviceaccount", subject.getName()), "appliesTo");
        });
    }

    private boolean isLocalServiceAccount(Subject subject) {
        return "ServiceAccount".equals(subject.getKind())
                && subject.getName() != null
                && (subject.getNamespace() == null || subject.getNamespace().equals(snapshot.namespace()));
    }

    // ------------------------------------------------------------------ helpers

    private List<Pod> selectedPods(Map<String, String> selector) {
        if (selector == null || selector.isEmpty()) {
            return List.of();
        }
        return snapshot.pods().stream()
                .filter(pod -> {
                    Map<String, String> labels = Optional.ofNullable(pod.getMetadata()).map(m -> m.getLabels()).orElse(Map.of());
                    return selector.entrySet().stream().allMatch(e -> Objects.equals(labels.get(e.getKey()), e.getValue()));
                })
                .toList();
    }

    private String ownerOf(Pod pod) {
        return ownerByPod.getOrDefault(pod, id("pod", name(pod)));
    }

    private String formatPort(ServicePort port) {
        String target = port.getTargetPort() == null ? null
                : port.getTargetPort().getStrVal() != null ? port.getTargetPort().getStrVal()
                : String.valueOf(port.getTargetPort().getIntVal());
        StringBuilder text = new StringBuilder(String.valueOf(port.getPort()));
        if (target != null && !target.equals(String.valueOf(port.getPort()))) {
            text.append("→").append(target);
        }
        if (port.getNodePort() != null) {
            text.append(" (node ").append(port.getNodePort()).append(')');
        }
        if (port.getProtocol() != null && !"TCP".equals(port.getProtocol())) {
            text.append('/').append(port.getProtocol());
        }
        return text.toString();
    }

    private void put(TopologyNodeDTO node) {
        nodes.put(node.id(), node);
    }

    private void link(String from, String to, String type) {
        if (from == null || to == null || from.equals(to)) {
            return;
        }
        TopologyLinkDTO link = TopologyLinkDTO.of(from, to, type);
        links.putIfAbsent(link.id(), link);
    }

    private static PodSpec template(PodTemplateSpec template) {
        return template == null ? null : template.getSpec();
    }

    private static Optional<OwnerReference> controller(HasMetadata resource) {
        return Optional.ofNullable(resource.getMetadata())
                .map(m -> m.getOwnerReferences())
                .orElse(List.of())
                .stream()
                .filter(ref -> Boolean.TRUE.equals(ref.getController()))
                .findFirst();
    }

    static String id(String kind, String name) {
        return kind + "/" + name;
    }

    private static String name(HasMetadata resource) {
        return Optional.ofNullable(resource.getMetadata()).map(m -> m.getName()).orElse("");
    }

    private static Set<String> names(List<? extends HasMetadata> resources) {
        return resources.stream().map(TopologyBuilder::name).collect(Collectors.toSet());
    }

    private static <T extends HasMetadata> List<T> sorted(List<T> resources) {
        return resources == null ? List.of() : resources.stream()
                .sorted(Comparator.comparing((Function<T, String>) TopologyBuilder::name))
                .toList();
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static String joinNonBlank(String... values) {
        return java.util.Arrays.stream(values)
                .filter(value -> value != null && !value.isBlank())
                .collect(Collectors.joining(" · "));
    }
}
