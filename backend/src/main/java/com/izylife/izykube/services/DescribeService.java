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
import io.fabric8.kubernetes.api.model.Container;
import io.fabric8.kubernetes.api.model.ContainerPort;
import io.fabric8.kubernetes.api.model.ContainerState;
import io.fabric8.kubernetes.api.model.ContainerStatus;
import io.fabric8.kubernetes.api.model.Event;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.LabelSelector;
import io.fabric8.kubernetes.api.model.ObjectMeta;
import io.fabric8.kubernetes.api.model.PersistentVolumeClaim;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodTemplateSpec;
import io.fabric8.kubernetes.api.model.Quantity;
import io.fabric8.kubernetes.api.model.ResourceRequirements;
import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.api.model.Service;
import io.fabric8.kubernetes.api.model.ServiceAccount;
import io.fabric8.kubernetes.api.model.apps.DaemonSet;
import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.fabric8.kubernetes.api.model.apps.StatefulSet;
import io.fabric8.kubernetes.api.model.autoscaling.v2.HorizontalPodAutoscaler;
import io.fabric8.kubernetes.api.model.batch.v1.CronJob;
import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.api.model.networking.v1.Ingress;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicy;
import io.fabric8.kubernetes.api.model.policy.v1.PodDisruptionBudget;
import io.fabric8.kubernetes.api.model.rbac.Role;
import io.fabric8.kubernetes.api.model.rbac.RoleBinding;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.utils.Serialization;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Human-readable description of an object, in the spirit of {@code kubectl describe}: metadata,
 * the fields that matter for its kind, conditions and recent events. Secret values are never
 * included, only their keys and sizes.
 */
@org.springframework.stereotype.Service
@RequiredArgsConstructor
public class DescribeService {

    private static final String LAST_APPLIED = "kubectl.kubernetes.io/last-applied-configuration";

    private final KubernetesClient kubernetesClient;
    private final KubernetesExplorerService explorerService;

    public String describe(String kind, String namespace, String name) {
        HasMetadata resource = explorerService.fetch(kind, namespace, name);
        Out out = new Out();
        metadata(out, resource);
        switch (resource) {
            case Pod pod -> pod(out, pod);
            case Deployment d -> deployment(out, d);
            case StatefulSet s -> statefulSet(out, s);
            case DaemonSet d -> daemonSet(out, d);
            case Job j -> job(out, j);
            case CronJob c -> cronJob(out, c);
            case Service s -> service(out, s);
            case ConfigMap c -> configMap(out, c);
            case Secret s -> secret(out, s);
            case PersistentVolumeClaim p -> pvc(out, p);
            case ServiceAccount sa -> serviceAccount(out, sa);
            case Role r -> role(out, r);
            case RoleBinding rb -> roleBinding(out, rb);
            case Ingress i -> ingress(out, i);
            case HorizontalPodAutoscaler h -> hpa(out, h);
            case PodDisruptionBudget p -> pdb(out, p);
            case NetworkPolicy n -> networkPolicy(out, n);
            default -> { }
        }
        events(out, resource);
        return out.toString();
    }

    // ---- sections -------------------------------------------------------------------------

    private void metadata(Out out, HasMetadata resource) {
        ObjectMeta meta = resource.getMetadata();
        out.field("Name", meta.getName());
        out.field("Namespace", meta.getNamespace());
        out.field("Kind", resource.getKind());
        out.field("Created", meta.getCreationTimestamp() == null ? null
                : meta.getCreationTimestamp() + " (" + age(meta.getCreationTimestamp()) + " ago)");
        out.map("Labels", meta.getLabels());
        Map<String, String> annotations = meta.getAnnotations() == null ? null : meta.getAnnotations().entrySet().stream()
                .filter(e -> !LAST_APPLIED.equals(e.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, e -> abbreviate(e.getValue(), 120), (a, b) -> a, java.util.TreeMap::new));
        out.map("Annotations", annotations);
        if (meta.getOwnerReferences() != null && !meta.getOwnerReferences().isEmpty()) {
            out.field("Controlled By", meta.getOwnerReferences().stream()
                    .map(ref -> ref.getKind() + "/" + ref.getName()).collect(Collectors.joining(", ")));
        }
        if (meta.getDeletionTimestamp() != null) {
            out.field("Terminating", "since " + meta.getDeletionTimestamp());
        }
    }

    private void pod(Out out, Pod pod) {
        var spec = pod.getSpec();
        var status = pod.getStatus();
        out.field("Status", status == null ? null : status.getPhase());
        if (status != null && StringUtils.hasText(status.getReason())) {
            out.field("Reason", status.getReason());
        }
        if (status != null && StringUtils.hasText(status.getMessage())) {
            out.field("Message", status.getMessage());
        }
        out.field("Node", spec == null ? null : spec.getNodeName());
        out.field("IP", status == null ? null : status.getPodIP());
        out.field("Service Account", spec == null ? null : spec.getServiceAccountName());
        out.field("QoS Class", status == null ? null : status.getQosClass());
        if (spec == null) {
            return;
        }
        List<ContainerStatus> statuses = new ArrayList<>();
        if (status != null) {
            Optional.ofNullable(status.getInitContainerStatuses()).ifPresent(statuses::addAll);
            Optional.ofNullable(status.getContainerStatuses()).ifPresent(statuses::addAll);
        }
        if (spec.getInitContainers() != null && !spec.getInitContainers().isEmpty()) {
            out.section("Init Containers");
            spec.getInitContainers().forEach(c -> container(out, c, find(statuses, c.getName())));
        }
        out.section("Containers");
        Optional.ofNullable(spec.getContainers()).orElse(List.of()).forEach(c -> container(out, c, find(statuses, c.getName())));
        if (status != null && status.getConditions() != null && !status.getConditions().isEmpty()) {
            out.table("Conditions", List.of("Type", "Status", "Reason"), status.getConditions().stream()
                    .map(c -> List.of(c.getType(), c.getStatus(), nz(c.getReason()))).toList());
        }
        if (spec.getVolumes() != null && !spec.getVolumes().isEmpty()) {
            out.section("Volumes");
            spec.getVolumes().forEach(v -> out.item(v.getName() + ": " + volumeSource(v)));
        }
    }

    private void deployment(Out out, Deployment d) {
        var spec = d.getSpec();
        var st = d.getStatus();
        out.field("Selector", selector(spec == null ? null : spec.getSelector()));
        if (spec != null && st != null) {
            out.field("Replicas", "%s desired | %s updated | %s total | %s available | %s unavailable".formatted(
                    count(spec.getReplicas()), count(st.getUpdatedReplicas()), count(st.getReplicas()),
                    count(st.getAvailableReplicas()), count(st.getUnavailableReplicas())));
        }
        out.field("Strategy", spec == null || spec.getStrategy() == null ? null : spec.getStrategy().getType());
        template(out, spec == null ? null : spec.getTemplate());
        if (st != null && st.getConditions() != null) {
            out.table("Conditions", List.of("Type", "Status", "Reason"), st.getConditions().stream()
                    .map(c -> List.of(c.getType(), c.getStatus(), nz(c.getReason()))).toList());
        }
    }

    private void statefulSet(Out out, StatefulSet s) {
        var spec = s.getSpec();
        var st = s.getStatus();
        out.field("Selector", selector(spec == null ? null : spec.getSelector()));
        out.field("Service Name", spec == null ? null : spec.getServiceName());
        if (spec != null && st != null) {
            out.field("Replicas", "%s desired | %s ready | %s current | %s updated".formatted(
                    count(spec.getReplicas()), count(st.getReadyReplicas()), count(st.getCurrentReplicas()), count(st.getUpdatedReplicas())));
        }
        template(out, spec == null ? null : spec.getTemplate());
        if (spec != null && spec.getVolumeClaimTemplates() != null && !spec.getVolumeClaimTemplates().isEmpty()) {
            out.section("Volume Claims");
            spec.getVolumeClaimTemplates().forEach(pvc -> out.item(pvc.getMetadata().getName()
                    + " (" + requested(pvc.getSpec() == null ? null : pvc.getSpec().getResources()) + ")"));
        }
    }

    private void daemonSet(Out out, DaemonSet d) {
        var spec = d.getSpec();
        var st = d.getStatus();
        out.field("Selector", selector(spec == null ? null : spec.getSelector()));
        if (st != null) {
            out.field("Pods", "%s desired | %s current | %s ready | %s up-to-date | %s available".formatted(
                    count(st.getDesiredNumberScheduled()), count(st.getCurrentNumberScheduled()), count(st.getNumberReady()),
                    count(st.getUpdatedNumberScheduled()), count(st.getNumberAvailable())));
        }
        template(out, spec == null ? null : spec.getTemplate());
    }

    private void job(Out out, Job j) {
        var spec = j.getSpec();
        var st = j.getStatus();
        out.field("Completions", spec == null ? null : nz(spec.getCompletions()));
        out.field("Parallelism", spec == null ? null : nz(spec.getParallelism()));
        out.field("Backoff Limit", spec == null ? null : nz(spec.getBackoffLimit()));
        if (st != null) {
            out.field("Start Time", st.getStartTime());
            out.field("Completed At", st.getCompletionTime());
            out.field("Pods Statuses", "%s active | %s succeeded | %s failed".formatted(
                    count(st.getActive()), count(st.getSucceeded()), count(st.getFailed())));
            if (st.getConditions() != null && !st.getConditions().isEmpty()) {
                out.table("Conditions", List.of("Type", "Status", "Reason"), st.getConditions().stream()
                        .map(c -> List.of(c.getType(), c.getStatus(), nz(c.getReason()))).toList());
            }
        }
        template(out, spec == null ? null : spec.getTemplate());
    }

    private void cronJob(Out out, CronJob c) {
        var spec = c.getSpec();
        var st = c.getStatus();
        out.field("Schedule", spec == null ? null : spec.getSchedule());
        out.field("Time Zone", spec == null ? null : spec.getTimeZone());
        out.field("Suspend", spec == null ? null : nz(spec.getSuspend()));
        out.field("Concurrency Policy", spec == null ? null : spec.getConcurrencyPolicy());
        out.field("Last Schedule Time", st == null ? null : st.getLastScheduleTime());
        out.field("Last Successful Time", st == null ? null : st.getLastSuccessfulTime());
        if (st != null && st.getActive() != null && !st.getActive().isEmpty()) {
            out.field("Active Jobs", st.getActive().stream().map(ref -> ref.getName()).collect(Collectors.joining(", ")));
        }
        if (spec != null && spec.getJobTemplate() != null && spec.getJobTemplate().getSpec() != null) {
            template(out, spec.getJobTemplate().getSpec().getTemplate());
        }
    }

    private void service(Out out, Service s) {
        var spec = s.getSpec();
        if (spec == null) {
            return;
        }
        out.field("Type", spec.getType());
        out.map("Selector", spec.getSelector());
        out.field("Cluster IP", spec.getClusterIP());
        if (spec.getExternalIPs() != null && !spec.getExternalIPs().isEmpty()) {
            out.field("External IPs", String.join(", ", spec.getExternalIPs()));
        }
        if (s.getStatus() != null && s.getStatus().getLoadBalancer() != null && s.getStatus().getLoadBalancer().getIngress() != null) {
            out.field("LoadBalancer Ingress", s.getStatus().getLoadBalancer().getIngress().stream()
                    .map(i -> StringUtils.hasText(i.getIp()) ? i.getIp() : i.getHostname()).collect(Collectors.joining(", ")));
        }
        if (spec.getPorts() != null && !spec.getPorts().isEmpty()) {
            out.table("Ports", List.of("Name", "Port", "Target", "NodePort", "Protocol"), spec.getPorts().stream()
                    .map(p -> List.of(nz(p.getName()), nz(p.getPort()),
                            p.getTargetPort() == null ? "" : String.valueOf(p.getTargetPort().getValue()),
                            nz(p.getNodePort()), nz(p.getProtocol()))).toList());
        }
        out.field("Session Affinity", spec.getSessionAffinity());
        try {
            var endpoints = kubernetesClient.endpoints().inNamespace(s.getMetadata().getNamespace()).withName(s.getMetadata().getName()).get();
            if (endpoints != null) {
                String addresses = Optional.ofNullable(endpoints.getSubsets()).orElse(List.of()).stream()
                        .flatMap(subset -> Optional.ofNullable(subset.getAddresses()).orElse(List.of()).stream())
                        .map(a -> a.getIp()).filter(Objects::nonNull).collect(Collectors.joining(", "));
                out.field("Endpoints", addresses.isEmpty() ? "<none>" : addresses);
            }
        } catch (KubernetesClientException ignored) {
            // endpoints are optional detail
        }
    }

    private void configMap(Out out, ConfigMap c) {
        out.section("Data");
        if ((c.getData() == null || c.getData().isEmpty()) && (c.getBinaryData() == null || c.getBinaryData().isEmpty())) {
            out.item("<none>");
            return;
        }
        Optional.ofNullable(c.getData()).orElse(Map.of()).entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> {
            out.item(e.getKey() + ":");
            out.block(abbreviate(e.getValue(), 4000));
        });
        Optional.ofNullable(c.getBinaryData()).orElse(Map.of()).keySet().stream().sorted()
                .forEach(key -> out.item(key + ": " + decodedSize(c.getBinaryData().get(key)) + " bytes (binary)"));
    }

    private void secret(Out out, Secret s) {
        out.field("Type", s.getType());
        out.section("Data");
        Map<String, String> data = Optional.ofNullable(s.getData()).orElse(Map.of());
        if (data.isEmpty()) {
            out.item("<none>");
        }
        data.keySet().stream().sorted().forEach(key -> out.item(key + ": " + decodedSize(data.get(key)) + " bytes"));
    }

    private void pvc(Out out, PersistentVolumeClaim p) {
        var spec = p.getSpec();
        var st = p.getStatus();
        out.field("Status", st == null ? null : st.getPhase());
        out.field("Volume", spec == null ? null : spec.getVolumeName());
        out.field("StorageClass", spec == null ? null : spec.getStorageClassName());
        out.field("Requested", spec == null ? null : requested(spec.getResources()));
        out.field("Capacity", st == null || st.getCapacity() == null ? null : quantities(st.getCapacity()));
        out.field("Access Modes", spec == null || spec.getAccessModes() == null ? null : String.join(", ", spec.getAccessModes()));
        out.field("VolumeMode", spec == null ? null : spec.getVolumeMode());
    }

    private void serviceAccount(Out out, ServiceAccount sa) {
        out.field("Automount Token", sa.getAutomountServiceAccountToken() == null ? null : String.valueOf(sa.getAutomountServiceAccountToken()));
        if (sa.getImagePullSecrets() != null && !sa.getImagePullSecrets().isEmpty()) {
            out.field("Image Pull Secrets", sa.getImagePullSecrets().stream().map(r -> r.getName()).collect(Collectors.joining(", ")));
        }
        if (sa.getSecrets() != null && !sa.getSecrets().isEmpty()) {
            out.field("Mountable Secrets", sa.getSecrets().stream().map(r -> r.getName()).collect(Collectors.joining(", ")));
        }
    }

    private void role(Out out, Role r) {
        out.table("PolicyRule", List.of("Resources", "Resource Names", "Verbs"), Optional.ofNullable(r.getRules()).orElse(List.of()).stream()
                .map(rule -> List.of(
                        resources(rule.getApiGroups(), rule.getResources()),
                        rule.getResourceNames() == null ? "[]" : rule.getResourceNames().toString(),
                        rule.getVerbs() == null ? "[]" : rule.getVerbs().toString()))
                .toList());
    }

    private void roleBinding(Out out, RoleBinding rb) {
        if (rb.getRoleRef() != null) {
            out.field("Role", rb.getRoleRef().getKind() + "/" + rb.getRoleRef().getName());
        }
        out.table("Subjects", List.of("Kind", "Name", "Namespace"), Optional.ofNullable(rb.getSubjects()).orElse(List.of()).stream()
                .map(s -> List.of(nz(s.getKind()), nz(s.getName()), nz(s.getNamespace()))).toList());
    }

    private void ingress(Out out, Ingress i) {
        var spec = i.getSpec();
        if (spec == null) {
            return;
        }
        out.field("Ingress Class", spec.getIngressClassName());
        if (i.getStatus() != null && i.getStatus().getLoadBalancer() != null && i.getStatus().getLoadBalancer().getIngress() != null) {
            out.field("Address", i.getStatus().getLoadBalancer().getIngress().stream()
                    .map(a -> StringUtils.hasText(a.getIp()) ? a.getIp() : a.getHostname()).collect(Collectors.joining(", ")));
        }
        if (spec.getTls() != null && !spec.getTls().isEmpty()) {
            out.section("TLS");
            spec.getTls().forEach(t -> out.item(nz(t.getSecretName()) + " terminates " + (t.getHosts() == null ? "" : String.join(", ", t.getHosts()))));
        }
        List<List<String>> rows = new ArrayList<>();
        Optional.ofNullable(spec.getRules()).orElse(List.of()).forEach(rule -> {
            if (rule.getHttp() == null) {
                return;
            }
            rule.getHttp().getPaths().forEach(path -> {
                var backend = path.getBackend() == null ? null : path.getBackend().getService();
                String target = backend == null ? "" : backend.getName() + ":"
                        + (backend.getPort() == null ? "" : backend.getPort().getNumber() != null ? backend.getPort().getNumber() : backend.getPort().getName());
                rows.add(List.of(StringUtils.hasText(rule.getHost()) ? rule.getHost() : "*", nz(path.getPath()), target));
            });
        });
        out.table("Rules", List.of("Host", "Path", "Backend"), rows);
    }

    private void hpa(Out out, HorizontalPodAutoscaler h) {
        var spec = h.getSpec();
        var st = h.getStatus();
        if (spec != null && spec.getScaleTargetRef() != null) {
            out.field("Target", spec.getScaleTargetRef().getKind() + "/" + spec.getScaleTargetRef().getName());
            out.field("Min/Max Replicas", nz(spec.getMinReplicas()) + " / " + nz(spec.getMaxReplicas()));
        }
        if (st != null) {
            out.field("Replicas", count(st.getCurrentReplicas()) + " current / " + nz(st.getDesiredReplicas()) + " desired");
            if (st.getConditions() != null && !st.getConditions().isEmpty()) {
                out.table("Conditions", List.of("Type", "Status", "Reason"), st.getConditions().stream()
                        .map(c -> List.of(c.getType(), c.getStatus(), nz(c.getReason()))).toList());
            }
        }
    }

    private void pdb(Out out, PodDisruptionBudget p) {
        var spec = p.getSpec();
        var st = p.getStatus();
        if (spec != null) {
            out.field("Min Available", spec.getMinAvailable() == null ? null : String.valueOf(spec.getMinAvailable().getValue()));
            out.field("Max Unavailable", spec.getMaxUnavailable() == null ? null : String.valueOf(spec.getMaxUnavailable().getValue()));
            out.field("Selector", selector(spec.getSelector()));
        }
        if (st != null) {
            out.field("Allowed Disruptions", nz(st.getDisruptionsAllowed()));
            out.field("Current/Desired Healthy", nz(st.getCurrentHealthy()) + " / " + nz(st.getDesiredHealthy()));
        }
    }

    private void networkPolicy(Out out, NetworkPolicy n) {
        var spec = n.getSpec();
        if (spec == null) {
            return;
        }
        out.field("Pod Selector", selector(spec.getPodSelector()));
        out.field("Policy Types", spec.getPolicyTypes() == null ? null : String.join(", ", spec.getPolicyTypes()));
        out.section("Spec");
        out.block(Serialization.asYaml(spec).replaceFirst("^---\\s*\\n", ""));
    }

    private void events(Out out, HasMetadata resource) {
        List<Event> events;
        try {
            events = kubernetesClient.v1().events().inNamespace(resource.getMetadata().getNamespace())
                    .withField("involvedObject.name", resource.getMetadata().getName())
                    .withField("involvedObject.kind", resource.getKind())
                    .list().getItems();
        } catch (KubernetesClientException ex) {
            out.field("Events", ex.getCode() == 403 ? "<no permission to list events>" : "<unable to read events>");
            return;
        }
        if (events == null || events.isEmpty()) {
            out.field("Events", "<none>");
            return;
        }
        List<List<String>> rows = events.stream()
                .sorted(Comparator.comparing(DescribeService::eventTime, Comparator.nullsFirst(Comparator.naturalOrder())))
                .map(e -> List.of(
                        nz(e.getType()),
                        nz(e.getReason()),
                        eventAge(e),
                        e.getSource() == null ? nz(e.getReportingComponent()) : nz(e.getSource().getComponent()),
                        nz(e.getMessage()).trim()))
                .toList();
        out.table("Events", List.of("Type", "Reason", "Age", "From", "Message"), rows);
    }

    // ---- helpers --------------------------------------------------------------------------

    private void template(Out out, PodTemplateSpec template) {
        if (template == null || template.getSpec() == null) {
            return;
        }
        out.section("Pod Template");
        if (template.getMetadata() != null) {
            out.map("  Labels", template.getMetadata().getLabels());
        }
        out.field("  Service Account", template.getSpec().getServiceAccountName());
        Optional.ofNullable(template.getSpec().getInitContainers()).orElse(List.of()).forEach(c -> container(out, c, null, "  Init container "));
        Optional.ofNullable(template.getSpec().getContainers()).orElse(List.of()).forEach(c -> container(out, c, null, "  Container "));
        if (template.getSpec().getVolumes() != null && !template.getSpec().getVolumes().isEmpty()) {
            out.item("  Volumes:");
            template.getSpec().getVolumes().forEach(v -> out.item("    " + v.getName() + ": " + volumeSource(v)));
        }
    }

    private void container(Out out, Container c, ContainerStatus status) {
        container(out, c, status, "");
    }

    private void container(Out out, Container c, ContainerStatus status, String prefix) {
        out.item(prefix + c.getName() + ":");
        String indent = prefix.startsWith("  ") ? "      " : "    ";
        out.item(indent + "Image:         " + c.getImage());
        if (c.getPorts() != null && !c.getPorts().isEmpty()) {
            out.item(indent + "Ports:         " + c.getPorts().stream().map(DescribeService::port).collect(Collectors.joining(", ")));
        }
        if (c.getCommand() != null && !c.getCommand().isEmpty()) {
            out.item(indent + "Command:       " + String.join(" ", c.getCommand()));
        }
        if (c.getArgs() != null && !c.getArgs().isEmpty()) {
            out.item(indent + "Args:          " + abbreviate(String.join(" ", c.getArgs()), 200));
        }
        if (status != null) {
            out.item(indent + "State:         " + state(status.getState()));
            if (status.getLastState() != null && (status.getLastState().getTerminated() != null || status.getLastState().getWaiting() != null)) {
                out.item(indent + "Last State:    " + state(status.getLastState()));
            }
            out.item(indent + "Ready:         " + Boolean.TRUE.equals(status.getReady()));
            out.item(indent + "Restart Count: " + nz(status.getRestartCount()));
        }
        ResourceRequirements resources = c.getResources();
        if (resources != null && resources.getRequests() != null && !resources.getRequests().isEmpty()) {
            out.item(indent + "Requests:      " + quantities(resources.getRequests()));
        }
        if (resources != null && resources.getLimits() != null && !resources.getLimits().isEmpty()) {
            out.item(indent + "Limits:        " + quantities(resources.getLimits()));
        }
        if (c.getEnv() != null && !c.getEnv().isEmpty()) {
            out.item(indent + "Environment:");
            c.getEnv().forEach(env -> out.item(indent + "  " + env.getName() + ": " + envValue(env)));
        }
        if (c.getEnvFrom() != null && !c.getEnvFrom().isEmpty()) {
            out.item(indent + "Environment From: " + c.getEnvFrom().stream()
                    .map(e -> e.getConfigMapRef() != null ? "ConfigMap " + e.getConfigMapRef().getName()
                            : e.getSecretRef() != null ? "Secret " + e.getSecretRef().getName() : "?")
                    .collect(Collectors.joining(", ")));
        }
        if (c.getVolumeMounts() != null && !c.getVolumeMounts().isEmpty()) {
            out.item(indent + "Mounts:");
            c.getVolumeMounts().forEach(m -> out.item(indent + "  " + m.getMountPath() + " from " + m.getName()
                    + (Boolean.TRUE.equals(m.getReadOnly()) ? " (ro)" : " (rw)")));
        }
    }

    /** Literal values are shown as in kubectl describe; references are named, never resolved. */
    private static String envValue(io.fabric8.kubernetes.api.model.EnvVar env) {
        if (env.getValueFrom() == null) {
            return abbreviate(nz(env.getValue()), 160);
        }
        var from = env.getValueFrom();
        if (from.getSecretKeyRef() != null) {
            return "<set to the key '" + from.getSecretKeyRef().getKey() + "' in secret '" + from.getSecretKeyRef().getName() + "'>";
        }
        if (from.getConfigMapKeyRef() != null) {
            return "<set to the key '" + from.getConfigMapKeyRef().getKey() + "' of config map '" + from.getConfigMapKeyRef().getName() + "'>";
        }
        if (from.getFieldRef() != null) {
            return "(" + from.getFieldRef().getFieldPath() + ")";
        }
        if (from.getResourceFieldRef() != null) {
            return "(" + from.getResourceFieldRef().getResource() + ")";
        }
        return "<computed>";
    }

    private static String state(ContainerState state) {
        if (state == null) {
            return "Unknown";
        }
        if (state.getRunning() != null) {
            return "Running (started " + nz(state.getRunning().getStartedAt()) + ")";
        }
        if (state.getWaiting() != null) {
            return "Waiting" + (StringUtils.hasText(state.getWaiting().getReason()) ? " (" + state.getWaiting().getReason() + ")" : "")
                    + (StringUtils.hasText(state.getWaiting().getMessage()) ? ": " + abbreviate(state.getWaiting().getMessage(), 200) : "");
        }
        if (state.getTerminated() != null) {
            var t = state.getTerminated();
            return "Terminated (" + nz(t.getReason()) + ", exit code " + nz(t.getExitCode()) + ", finished " + nz(t.getFinishedAt()) + ")";
        }
        return "Unknown";
    }

    private static String volumeSource(io.fabric8.kubernetes.api.model.Volume v) {
        if (v.getConfigMap() != null) return "ConfigMap " + v.getConfigMap().getName();
        if (v.getSecret() != null) return "Secret " + v.getSecret().getSecretName();
        if (v.getPersistentVolumeClaim() != null) return "PersistentVolumeClaim " + v.getPersistentVolumeClaim().getClaimName();
        if (v.getEmptyDir() != null) return "EmptyDir";
        if (v.getHostPath() != null) return "HostPath " + v.getHostPath().getPath();
        if (v.getProjected() != null) return "Projected";
        if (v.getDownwardAPI() != null) return "DownwardAPI";
        if (v.getCsi() != null) return "CSI " + v.getCsi().getDriver();
        return "other";
    }

    private static String port(ContainerPort p) {
        return p.getContainerPort() + "/" + (p.getProtocol() == null ? "TCP" : p.getProtocol())
                + (StringUtils.hasText(p.getName()) ? " (" + p.getName() + ")" : "");
    }

    private static String selector(LabelSelector selector) {
        if (selector == null) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        Optional.ofNullable(selector.getMatchLabels()).orElse(Map.of()).forEach((k, v) -> parts.add(k + "=" + v));
        Optional.ofNullable(selector.getMatchExpressions()).orElse(List.of()).forEach(e -> parts.add(
                e.getKey() + " " + e.getOperator() + (e.getValues() == null ? "" : " " + e.getValues())));
        return parts.isEmpty() ? "<all>" : String.join(", ", parts);
    }

    private static String resources(List<String> groups, List<String> resources) {
        String group = groups == null || groups.isEmpty() || groups.equals(List.of("")) ? "" : "." + String.join(",", groups);
        return (resources == null ? "*" : String.join(",", resources)) + group;
    }

    private static String requested(ResourceRequirements r) {
        return r == null || r.getRequests() == null ? null : quantities(r.getRequests());
    }

    private static String quantities(Map<String, Quantity> values) {
        return values.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(", "));
    }

    private static ContainerStatus find(Collection<ContainerStatus> statuses, String name) {
        return statuses.stream().filter(s -> name.equals(s.getName())).findFirst().orElse(null);
    }

    private static int decodedSize(String base64) {
        if (base64 == null) {
            return 0;
        }
        try {
            return Base64.getDecoder().decode(base64).length;
        } catch (IllegalArgumentException ex) {
            return base64.getBytes(StandardCharsets.UTF_8).length;
        }
    }

    private static String eventTime(Event e) {
        if (e.getLastTimestamp() != null) return e.getLastTimestamp();
        if (e.getEventTime() != null && e.getEventTime().getTime() != null) return e.getEventTime().getTime();
        return e.getFirstTimestamp();
    }

    private static String eventAge(Event e) {
        String time = eventTime(e);
        String age = time == null ? "-" : age(time);
        int count = e.getCount() == null ? 1 : e.getCount();
        return count > 1 ? age + " (x" + count + ")" : age;
    }

    static String age(String timestamp) {
        try {
            Duration d = Duration.between(OffsetDateTime.parse(timestamp), OffsetDateTime.now());
            if (d.toDays() > 0) return d.toDays() + "d" + (d.toDays() < 3 ? (d.toHours() % 24) + "h" : "");
            if (d.toHours() > 0) return d.toHours() + "h" + (d.toMinutes() % 60) + "m";
            if (d.toMinutes() > 0) return d.toMinutes() + "m";
            return Math.max(d.getSeconds(), 0) + "s";
        } catch (RuntimeException ex) {
            return "-";
        }
    }

    private static String abbreviate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max) + "… (" + value.length() + " chars)";
    }

    private static String count(Integer value) {
        return value == null ? "0" : String.valueOf(value);
    }

    private static String nz(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /** Aligned "Label:  value" lines, sections, and fixed-width tables. */
    static final class Out {
        private static final int LABEL_WIDTH = 20;
        private final StringBuilder sb = new StringBuilder();

        void field(String label, String value) {
            if (value == null || value.isEmpty()) {
                return;
            }
            sb.append(pad(label + ":", LABEL_WIDTH)).append(value).append('\n');
        }

        void map(String label, Map<String, String> values) {
            if (values == null || values.isEmpty()) {
                sb.append(pad(label + ":", LABEL_WIDTH)).append("<none>\n");
                return;
            }
            boolean first = true;
            for (var e : new java.util.TreeMap<>(values).entrySet()) {
                sb.append(first ? pad(label + ":", LABEL_WIDTH) : " ".repeat(LABEL_WIDTH))
                        .append(e.getKey()).append('=').append(e.getValue()).append('\n');
                first = false;
            }
        }

        void section(String title) {
            sb.append(title).append(":\n");
        }

        void item(String line) {
            sb.append("  ").append(line).append('\n');
        }

        void block(String text) {
            for (String line : text.split("\n", -1)) {
                sb.append("    ").append(line).append('\n');
            }
        }

        void table(String title, List<String> header, List<List<String>> rows) {
            if (rows.isEmpty()) {
                sb.append(pad(title + ":", LABEL_WIDTH)).append("<none>\n");
                return;
            }
            sb.append(title).append(":\n");
            int[] widths = new int[header.size()];
            for (int i = 0; i < header.size(); i++) {
                widths[i] = header.get(i).length();
                for (List<String> row : rows) {
                    if (i < header.size() - 1) {
                        widths[i] = Math.max(widths[i], row.get(i).length());
                    }
                }
            }
            appendRow(header, widths);
            appendRow(header.stream().map(h -> "-".repeat(h.length())).toList(), widths);
            rows.forEach(row -> appendRow(row, widths));
        }

        private void appendRow(List<String> cells, int[] widths) {
            sb.append("  ");
            for (int i = 0; i < cells.size(); i++) {
                sb.append(i == cells.size() - 1 ? cells.get(i) : pad(cells.get(i), widths[i] + 2));
            }
            sb.append('\n');
        }

        private static String pad(String s, int width) {
            return s.length() >= width ? s + " " : s + " ".repeat(width - s.length());
        }

        @Override
        public String toString() {
            return sb.toString();
        }
    }
}
