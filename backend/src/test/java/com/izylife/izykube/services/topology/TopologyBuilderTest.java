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
import io.fabric8.kubernetes.api.model.ConfigMapBuilder;
import io.fabric8.kubernetes.api.model.ContainerStatusBuilder;
import io.fabric8.kubernetes.api.model.OwnerReferenceBuilder;
import io.fabric8.kubernetes.api.model.PersistentVolumeClaimBuilder;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.PodSpec;
import io.fabric8.kubernetes.api.model.PodSpecBuilder;
import io.fabric8.kubernetes.api.model.SecretBuilder;
import io.fabric8.kubernetes.api.model.ServiceAccountBuilder;
import io.fabric8.kubernetes.api.model.ServiceBuilder;
import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.fabric8.kubernetes.api.model.apps.DeploymentBuilder;
import io.fabric8.kubernetes.api.model.apps.ReplicaSetBuilder;
import io.fabric8.kubernetes.api.model.apps.StatefulSetBuilder;
import io.fabric8.kubernetes.api.model.batch.v1.CronJobBuilder;
import io.fabric8.kubernetes.api.model.batch.v1.JobBuilder;
import io.fabric8.kubernetes.api.model.rbac.RoleBindingBuilder;
import io.fabric8.kubernetes.api.model.rbac.RoleBuilder;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TopologyBuilderTest {

    private static final String NS = "shop";

    @Test
    void linksServiceToDeploymentThroughReplicaSetOwnedPods() {
        TopologyDTO topology = build(snapshot()
                .deployments(List.of(deployment("web", 2, 2, webPodSpec())))
                .replicaSets(List.of(replicaSet("web-7d9", "web")))
                .pods(List.of(pod("web-7d9-a", "ReplicaSet", "web-7d9", Map.of("app", "web"), true),
                        pod("web-7d9-b", "ReplicaSet", "web-7d9", Map.of("app", "web"), true)))
                .services(List.of(new ServiceBuilder().withNewMetadata().withName("web").endMetadata()
                        .withNewSpec().withSelector(Map.of("app", "web")).endSpec().build())));

        assertThat(links(topology)).contains("Expose:service/web->deployment/web");
        assertThat(node(topology, "service/web").status()).isEqualTo("2 endpoints");
        assertThat(node(topology, "deployment/web").healthy()).isTrue();
        assertThat(topology.nodes()).noneMatch(node -> node.kind().equals("pod"));
    }

    @Test
    void drawsContainersWithRolesAndConfigurationReferences() {
        TopologyDTO topology = build(snapshot()
                .deployments(List.of(deployment("web", 1, 1, webPodSpec())))
                .configMaps(List.of(new ConfigMapBuilder().withNewMetadata().withName("web-config").endMetadata()
                                .withData(Map.of("a", "1")).build(),
                        new ConfigMapBuilder().withNewMetadata().withName("kube-root-ca.crt").endMetadata().build()))
                .secrets(List.of(new SecretBuilder().withNewMetadata().withName("db-password").endMetadata().build()))
                .serviceAccounts(List.of(new ServiceAccountBuilder().withNewMetadata().withName("web-sa").endMetadata().build())));

        assertThat(links(topology)).contains(
                "Container:deployment/web->container/deployment/web/app",
                "Container:deployment/web->container/deployment/web/migrate",
                "Container:deployment/web->container/deployment/web/istio-proxy",
                "Expose:configmap/web-config->deployment/web",
                "Expose:secret/db-password->deployment/web",
                "serviceAccountBinding:serviceaccount/web-sa->deployment/web");
        assertThat(node(topology, "container/deployment/web/migrate").role()).isEqualTo("INIT");
        assertThat(node(topology, "container/deployment/web/istio-proxy").role()).isEqualTo("SIDECAR");
        assertThat(node(topology, "container/deployment/web/app").role()).isEqualTo("MAIN");
        assertThat(topology.nodes()).noneMatch(node -> node.name().equals("kube-root-ca.crt"));
    }

    @Test
    void flagsActivityWhileAWorkloadRollsOutButNotWhenSteadyOrFailing() {
        TopologyDTO steady = build(snapshot()
                .deployments(List.of(deployment("web", 1, 1, webPodSpec())))
                .replicaSets(List.of(replicaSet("web-7d9", "web")))
                .pods(List.of(pod("web-7d9-a", "ReplicaSet", "web-7d9", Map.of("app", "web"), true))));
        assertThat(node(steady, "deployment/web").active()).isFalse();

        // Rollout: the new pod is starting while the old one is still serving
        TopologyDTO rolling = build(snapshot()
                .deployments(List.of(deployment("web", 1, 1, webPodSpec())))
                .replicaSets(List.of(replicaSet("web-7d9", "web"), replicaSet("web-8e0", "web")))
                .pods(List.of(pod("web-7d9-a", "ReplicaSet", "web-7d9", Map.of("app", "web"), true),
                        pod("web-8e0-a", "ReplicaSet", "web-8e0", Map.of("app", "web"), false))));
        assertThat(node(rolling, "deployment/web").active()).isTrue();
        assertThat(node(rolling, "deployment/web").healthy()).isTrue();

        // Terminating pod
        Pod terminating = pod("web-7d9-a", "ReplicaSet", "web-7d9", Map.of("app", "web"), true);
        terminating.getMetadata().setDeletionTimestamp("2026-11-28T10:00:00Z");
        TopologyDTO stopping = build(snapshot()
                .deployments(List.of(deployment("web", 1, 1, webPodSpec())))
                .replicaSets(List.of(replicaSet("web-7d9", "web")))
                .pods(List.of(terminating)));
        assertThat(node(stopping, "deployment/web").active()).isTrue();

        // A crashing pod is unhealthy, not "in progress"
        Pod crashing = pod("web-7d9-a", "ReplicaSet", "web-7d9", Map.of("app", "web"), false);
        crashing.getStatus().setContainerStatuses(List.of(new ContainerStatusBuilder().withName("app").withReady(false)
                .withRestartCount(3).withNewState().withNewWaiting().withReason("CrashLoopBackOff").endWaiting().endState().build()));
        TopologyDTO failing = build(snapshot()
                .deployments(List.of(deployment("web", 1, 0, webPodSpec())))
                .replicaSets(List.of(replicaSet("web-7d9", "web")))
                .pods(List.of(crashing)));
        assertThat(node(failing, "deployment/web").active()).isFalse();
        assertThat(node(failing, "deployment/web").healthy()).isFalse();
    }

    @Test
    void flagsRunningJobsAsActive() {
        PodSpec jobSpec = new PodSpecBuilder().addNewContainer().withName("task").withImage("task:1").endContainer().build();
        TopologyDTO topology = build(snapshot()
                .jobs(List.of(new JobBuilder().withNewMetadata().withName("migrate").endMetadata()
                                .withNewSpec().withNewTemplate().withSpec(jobSpec).endTemplate().endSpec()
                                .withNewStatus().withActive(1).endStatus().build(),
                        new JobBuilder().withNewMetadata().withName("seed").endMetadata()
                                .withNewSpec().withNewTemplate().withSpec(jobSpec).endTemplate().endSpec()
                                .withNewStatus().withSucceeded(1).addNewCondition().withType("Complete").withStatus("True").endCondition()
                                .endStatus().build())));
        assertThat(node(topology, "job/migrate").active()).isTrue();
        assertThat(node(topology, "job/seed").active()).isFalse();
    }

    @Test
    void marksMissingReferencesAndCrashingPodsAsUnhealthy() {
        Pod crashing = pod("web-7d9-a", "ReplicaSet", "web-7d9", Map.of("app", "web"), false);
        crashing.getStatus().setContainerStatuses(List.of(new ContainerStatusBuilder().withName("app").withReady(false)
                .withRestartCount(7).withNewState().withNewWaiting().withReason("CrashLoopBackOff").endWaiting().endState().build()));

        TopologyDTO topology = build(snapshot()
                .deployments(List.of(deployment("web", 1, 0, webPodSpec())))
                .replicaSets(List.of(replicaSet("web-7d9", "web")))
                .pods(List.of(crashing)));

        assertThat(node(topology, "deployment/web").healthy()).isFalse();
        assertThat(node(topology, "deployment/web").reason()).isEqualTo("CrashLoopBackOff");
        assertThat(node(topology, "container/deployment/web/app").reason()).isEqualTo("CrashLoopBackOff");
        assertThat(node(topology, "configmap/web-config").status()).isEqualTo("missing");
        assertThat(node(topology, "serviceaccount/web-sa").healthy()).isFalse();
    }

    @Test
    void linksCronJobsToTheirJobsAndStatefulSetsToClaims() {
        PodSpec jobSpec = new PodSpecBuilder().addNewContainer().withName("backup").withImage("backup:1").endContainer().build();
        TopologyDTO topology = build(snapshot()
                .cronJobs(List.of(new CronJobBuilder().withNewMetadata().withName("nightly").endMetadata()
                        .withNewSpec().withSchedule("0 3 * * *").withNewJobTemplate().withNewSpec().withNewTemplate()
                        .withSpec(jobSpec).endTemplate().endSpec().endJobTemplate().endSpec().build()))
                .jobs(List.of(new JobBuilder().withNewMetadata().withName("nightly-1").withOwnerReferences(owner("CronJob", "nightly"))
                        .endMetadata().withNewSpec().withNewTemplate().withSpec(jobSpec).endTemplate().endSpec().build()))
                .statefulSets(List.of(new StatefulSetBuilder().withNewMetadata().withName("db").endMetadata()
                        .withNewSpec().withReplicas(1).withNewTemplate().withSpec(new PodSpecBuilder()
                                .addNewContainer().withName("postgres").withImage("postgres:16").endContainer().build())
                        .endTemplate().addNewVolumeClaimTemplate().withNewMetadata().withName("data").endMetadata()
                        .endVolumeClaimTemplate().endSpec().build()))
                .persistentVolumeClaims(List.of(new PersistentVolumeClaimBuilder().withNewMetadata().withName("data-db-0")
                        .endMetadata().withNewStatus().withPhase("Bound").endStatus().build())));

        assertThat(links(topology)).contains(
                "Owns:cronjob/nightly->job/nightly-1",
                "Container:cronjob/nightly->container/cronjob/nightly/backup",
                "Expose:statefulset/db->pvc/data-db-0");
        assertThat(links(topology)).noneMatch(link -> link.startsWith("Container:job/nightly-1"));
    }

    @Test
    void drawsUseWhenAWorkloadCallsAnotherService() {
        PodSpec client = new PodSpecBuilder().addNewContainer().withName("api").withImage("api:1")
                .addNewEnv().withName("DATABASE_URL").withValue("postgres://db:5432/app").endEnv()
                .addNewEnvFrom().withNewConfigMapRef().withName("api-config").endConfigMapRef().endEnvFrom()
                .endContainer().build();
        TopologyDTO topology = build(snapshot()
                .deployments(List.of(deployment("api", 1, 1, client)))
                .configMaps(List.of(new ConfigMapBuilder().withNewMetadata().withName("api-config").endMetadata()
                        .withData(Map.of("CACHE", "redis.shop.svc.cluster.local:6379", "MODE", "database")).build()))
                .services(List.of(
                        new ServiceBuilder().withNewMetadata().withName("db").endMetadata().withNewSpec().withSelector(Map.of("app", "db")).endSpec().build(),
                        new ServiceBuilder().withNewMetadata().withName("redis").endMetadata().withNewSpec().withSelector(Map.of("app", "redis")).endSpec().build(),
                        new ServiceBuilder().withNewMetadata().withName("data").endMetadata().withNewSpec().withSelector(Map.of("app", "data")).endSpec().build())));

        assertThat(links(topology)).contains("Use:deployment/api->service/db", "Use:deployment/api->service/redis");
        assertThat(links(topology)).doesNotContain("Use:deployment/api->service/data");
    }

    @Test
    void drawsUseFromMountedConfigFilesAndSecrets() {
        PodSpec tunnel = new PodSpecBuilder().addNewContainer().withName("ngrok").withImage("ngrok:3").endContainer()
                .addNewVolume().withName("config").withNewConfigMap().withName("tunnel-config").endConfigMap().endVolume()
                .addNewVolume().withName("creds").withNewSecret().withSecretName("tunnel-creds").endSecret().endVolume()
                .build();
        TopologyDTO topology = build(snapshot()
                .deployments(List.of(deployment("tunnel", 1, 1, tunnel)))
                .configMaps(List.of(new ConfigMapBuilder().withNewMetadata().withName("tunnel-config").endMetadata()
                        .withData(Map.of("ngrok.yml", "endpoints:\n- upstream:\n    url: \"http://issuer:8080\"\n")).build()))
                .secrets(List.of(new SecretBuilder().withNewMetadata().withName("tunnel-creds").endMetadata()
                        .withData(Map.of("target", java.util.Base64.getEncoder().encodeToString("http://keycloak:8080".getBytes()))).build()))
                .services(List.of(
                        new ServiceBuilder().withNewMetadata().withName("issuer").endMetadata().withNewSpec().withSelector(Map.of("app", "issuer")).endSpec().build(),
                        new ServiceBuilder().withNewMetadata().withName("keycloak").endMetadata().withNewSpec().withSelector(Map.of("app", "keycloak")).endSpec().build())));

        assertThat(links(topology)).contains("Use:deployment/tunnel->service/issuer", "Use:deployment/tunnel->service/keycloak");
    }

    @Test
    void linksRoleBindingsToRolesAndServiceAccounts() {
        TopologyDTO topology = build(snapshot()
                .serviceAccounts(List.of(new ServiceAccountBuilder().withNewMetadata().withName("reader").endMetadata().build()))
                .roles(List.of(new RoleBuilder().withNewMetadata().withName("pod-reader").endMetadata().build()))
                .roleBindings(List.of(
                        new RoleBindingBuilder().withNewMetadata().withName("read-pods").endMetadata()
                                .withNewRoleRef().withKind("Role").withName("pod-reader").endRoleRef()
                                .addNewSubject().withKind("ServiceAccount").withName("reader").withNamespace(NS).endSubject().build(),
                        new RoleBindingBuilder().withNewMetadata().withName("view").endMetadata()
                                .withNewRoleRef().withKind("ClusterRole").withName("view").endRoleRef()
                                .addNewSubject().withKind("ServiceAccount").withName("reader").endSubject().build())));

        assertThat(links(topology)).contains(
                "appliesTo:rolebinding/read-pods->role/pod-reader",
                "appliesTo:rolebinding/read-pods->serviceaccount/reader",
                "appliesTo:rolebinding/view->clusterrole/view");
        assertThat(node(topology, "clusterrole/view").role()).isEqualTo("ClusterRole");
    }

    @Test
    void drawsIngressAndVirtualServiceWithTheDesignerOrientation() {
        io.fabric8.kubernetes.api.model.GenericKubernetesResource virtualService = new io.fabric8.kubernetes.api.model.GenericKubernetesResource();
        virtualService.setMetadata(new io.fabric8.kubernetes.api.model.ObjectMetaBuilder().withName("web-vs").build());
        virtualService.setAdditionalProperty("spec", Map.of(
                "hosts", List.of("shop.example.com"),
                "http", List.of(Map.of("route", List.of(
                        Map.of("destination", Map.of("host", "web.shop.svc.cluster.local")),
                        Map.of("destination", Map.of("host", "payments.other.svc.cluster.local")))))));
        TopologyDTO topology = build(snapshot()
                .services(List.of(new ServiceBuilder().withNewMetadata().withName("web").endMetadata()
                        .withNewSpec().withSelector(Map.of("app", "web")).endSpec().build()))
                .secrets(List.of(new SecretBuilder().withNewMetadata().withName("web-tls").endMetadata().build()))
                .ingresses(List.of(new io.fabric8.kubernetes.api.model.networking.v1.IngressBuilder()
                        .withNewMetadata().withName("web").endMetadata()
                        .withNewSpec().addNewTl().withSecretName("web-tls").endTl()
                        .addNewRule().withHost("shop.example.com").withNewHttp().addNewPath().withPath("/").withNewBackend()
                        .withNewService().withName("web").endService().endBackend().endPath()
                        .addNewPath().withPath("/api").withNewBackend().withNewService().withName("api").endService().endBackend().endPath()
                        .endHttp().endRule().endSpec().build()))
                .virtualServices(List.of(virtualService)));

        assertThat(links(topology)).contains(
                "Expose:service/web->ingress/web",
                "Expose:service/api->ingress/web",
                "Expose:secret/web-tls->ingress/web",
                "Expose:service/web->virtualservice/web-vs");
        assertThat(node(topology, "service/api").status()).isEqualTo("missing");
        assertThat(topology.nodes()).noneMatch(node -> node.name().equals("payments"));
    }

    @Test
    void appliesPoliciesToTheirWorkloadsEvenWhenScaledToZero() {
        PodSpec spec = new PodSpecBuilder().addNewContainer().withName("app").withImage("web:1").endContainer().build();
        Deployment scaledToZero = new DeploymentBuilder().withNewMetadata().withName("web").endMetadata()
                .withNewSpec().withReplicas(0).withNewTemplate().withNewMetadata().withLabels(Map.of("app", "web", "tier", "front")).endMetadata()
                .withSpec(spec).endTemplate().endSpec().build();
        TopologyDTO topology = build(snapshot()
                .deployments(List.of(scaledToZero))
                .services(List.of(new ServiceBuilder().withNewMetadata().withName("web").endMetadata()
                        .withNewSpec().withSelector(Map.of("app", "web")).endSpec().build()))
                .autoscalers(List.of(new io.fabric8.kubernetes.api.model.autoscaling.v2.HorizontalPodAutoscalerBuilder()
                        .withNewMetadata().withName("web").endMetadata()
                        .withNewSpec().withMinReplicas(1).withMaxReplicas(5)
                        .withNewScaleTargetRef().withKind("Deployment").withName("web").withApiVersion("apps/v1").endScaleTargetRef()
                        .endSpec().build()))
                .budgets(List.of(new io.fabric8.kubernetes.api.model.policy.v1.PodDisruptionBudgetBuilder()
                        .withNewMetadata().withName("web").endMetadata()
                        .withNewSpec().withNewSelector().addNewMatchExpression().withKey("tier").withOperator("In").withValues("front")
                        .endMatchExpression().endSelector().endSpec().build()))
                .networkPolicies(List.of(new io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicyBuilder()
                        .withNewMetadata().withName("web-only").endMetadata()
                        .withNewSpec().withNewPodSelector().withMatchLabels(Map.of("app", "web")).endPodSelector().endSpec().build(),
                        new io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicyBuilder()
                        .withNewMetadata().withName("deny-all").endMetadata()
                        .withNewSpec().withNewPodSelector().endPodSelector().endSpec().build())));

        assertThat(links(topology)).contains(
                "Expose:service/web->deployment/web",
                "appliesTo:hpa/web->deployment/web",
                "appliesTo:pdb/web->deployment/web",
                "appliesTo:networkpolicy/web-only->deployment/web");
        assertThat(links(topology)).noneMatch(link -> link.startsWith("appliesTo:networkpolicy/deny-all"));
        assertThat(node(topology, "service/web").healthy()).isFalse();
    }

    @Test
    void drawsOperatorCustomResourcesAsOwners() {
        TopologyDTO topology = build(snapshot()
                .statefulSets(List.of(new StatefulSetBuilder().withNewMetadata().withName("pg")
                        .withOwnerReferences(new OwnerReferenceBuilder().withApiVersion("postgresql.cnpg.io/v1").withKind("Cluster")
                                .withName("pg").withController(true).build())
                        .endMetadata().withNewSpec().withReplicas(1).withNewTemplate().withSpec(new PodSpecBuilder()
                                .addNewContainer().withName("postgres").withImage("postgres:16").endContainer().build())
                        .endTemplate().endSpec().build()))
                .secrets(List.of(new SecretBuilder().withNewMetadata().withName("pg-app")
                        .withOwnerReferences(new OwnerReferenceBuilder().withKind("Cluster").withName("pg").withController(true).build())
                        .endMetadata().build())));

        assertThat(links(topology)).contains("Owns:cr/Cluster/pg->statefulset/pg", "Owns:cr/Cluster/pg->secret/pg-app");
        assertThat(node(topology, "cr/Cluster/pg").role()).isEqualTo("Cluster");
    }

    // ------------------------------------------------------------------ fixtures

    private static PodSpec webPodSpec() {
        return new PodSpecBuilder()
                .withServiceAccountName("web-sa")
                .addNewInitContainer().withName("migrate").withImage("web:1").endInitContainer()
                .addNewContainer().withName("app").withImage("web:1")
                .addNewEnvFrom().withNewConfigMapRef().withName("web-config").endConfigMapRef().endEnvFrom()
                .addNewEnv().withName("DB_PASSWORD").withNewValueFrom().withNewSecretKeyRef().withName("db-password").withKey("pw")
                .endSecretKeyRef().endValueFrom().endEnv()
                .endContainer()
                .addNewContainer().withName("istio-proxy").withImage("proxyv2").endContainer()
                .addNewVolume().withName("ca").withNewConfigMap().withName("kube-root-ca.crt").endConfigMap().endVolume()
                .build();
    }

    private static Deployment deployment(String name, int replicas, int ready, PodSpec spec) {
        return new DeploymentBuilder().withNewMetadata().withName(name).endMetadata()
                .withNewSpec().withReplicas(replicas).withNewTemplate().withSpec(spec).endTemplate().endSpec()
                .withNewStatus().withReadyReplicas(ready).endStatus()
                .build();
    }

    private static io.fabric8.kubernetes.api.model.apps.ReplicaSet replicaSet(String name, String deployment) {
        return new ReplicaSetBuilder().withNewMetadata().withName(name).withOwnerReferences(owner("Deployment", deployment)).endMetadata().build();
    }

    private static Pod pod(String name, String ownerKind, String ownerName, Map<String, String> labels, boolean ready) {
        return new PodBuilder().withNewMetadata().withName(name).withLabels(labels).withOwnerReferences(owner(ownerKind, ownerName)).endMetadata()
                .withNewStatus().withPhase("Running").addNewCondition().withType("Ready").withStatus(ready ? "True" : "False").endCondition().endStatus()
                .build();
    }

    private static io.fabric8.kubernetes.api.model.OwnerReference owner(String kind, String name) {
        return new OwnerReferenceBuilder().withKind(kind).withName(name).withController(true).build();
    }

    private static TopologyDTO build(SnapshotFixture fixture) {
        return TopologyBuilder.build(fixture.toSnapshot(), Instant.parse("2026-11-15T10:00:00Z"));
    }

    private static List<String> links(TopologyDTO topology) {
        return topology.links().stream().map(TopologyLinkDTO::id).toList();
    }

    private static TopologyNodeDTO node(TopologyDTO topology, String id) {
        return topology.nodes().stream().filter(node -> node.id().equals(id)).findFirst()
                .orElseThrow(() -> new AssertionError("Missing node " + id + " in " + topology.nodes()));
    }

    private static SnapshotFixture snapshot() {
        return new SnapshotFixture();
    }

    private static final class SnapshotFixture {
        private List<Pod> pods = List.of();
        private List<io.fabric8.kubernetes.api.model.apps.ReplicaSet> replicaSets = List.of();
        private List<Deployment> deployments = List.of();
        private List<io.fabric8.kubernetes.api.model.apps.StatefulSet> statefulSets = List.of();
        private List<io.fabric8.kubernetes.api.model.batch.v1.Job> jobs = List.of();
        private List<io.fabric8.kubernetes.api.model.batch.v1.CronJob> cronJobs = List.of();
        private List<io.fabric8.kubernetes.api.model.Service> services = List.of();
        private List<io.fabric8.kubernetes.api.model.ConfigMap> configMaps = List.of();
        private List<io.fabric8.kubernetes.api.model.Secret> secrets = List.of();
        private List<io.fabric8.kubernetes.api.model.PersistentVolumeClaim> claims = List.of();
        private List<io.fabric8.kubernetes.api.model.ServiceAccount> serviceAccounts = List.of();
        private List<io.fabric8.kubernetes.api.model.rbac.Role> roles = List.of();
        private List<io.fabric8.kubernetes.api.model.rbac.RoleBinding> roleBindings = List.of();
        private List<io.fabric8.kubernetes.api.model.networking.v1.Ingress> ingresses = List.of();
        private List<io.fabric8.kubernetes.api.model.GenericKubernetesResource> virtualServices = List.of();
        private List<io.fabric8.kubernetes.api.model.autoscaling.v2.HorizontalPodAutoscaler> autoscalers = List.of();
        private List<io.fabric8.kubernetes.api.model.policy.v1.PodDisruptionBudget> budgets = List.of();
        private List<io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicy> networkPolicies = List.of();

        SnapshotFixture pods(List<Pod> value) { pods = value; return this; }
        SnapshotFixture replicaSets(List<io.fabric8.kubernetes.api.model.apps.ReplicaSet> value) { replicaSets = value; return this; }
        SnapshotFixture deployments(List<Deployment> value) { deployments = value; return this; }
        SnapshotFixture statefulSets(List<io.fabric8.kubernetes.api.model.apps.StatefulSet> value) { statefulSets = value; return this; }
        SnapshotFixture jobs(List<io.fabric8.kubernetes.api.model.batch.v1.Job> value) { jobs = value; return this; }
        SnapshotFixture cronJobs(List<io.fabric8.kubernetes.api.model.batch.v1.CronJob> value) { cronJobs = value; return this; }
        SnapshotFixture services(List<io.fabric8.kubernetes.api.model.Service> value) { services = value; return this; }
        SnapshotFixture configMaps(List<io.fabric8.kubernetes.api.model.ConfigMap> value) { configMaps = value; return this; }
        SnapshotFixture secrets(List<io.fabric8.kubernetes.api.model.Secret> value) { secrets = value; return this; }
        SnapshotFixture persistentVolumeClaims(List<io.fabric8.kubernetes.api.model.PersistentVolumeClaim> value) { claims = value; return this; }
        SnapshotFixture serviceAccounts(List<io.fabric8.kubernetes.api.model.ServiceAccount> value) { serviceAccounts = value; return this; }
        SnapshotFixture roles(List<io.fabric8.kubernetes.api.model.rbac.Role> value) { roles = value; return this; }
        SnapshotFixture roleBindings(List<io.fabric8.kubernetes.api.model.rbac.RoleBinding> value) { roleBindings = value; return this; }

        SnapshotFixture ingresses(List<io.fabric8.kubernetes.api.model.networking.v1.Ingress> value) { ingresses = value; return this; }
        SnapshotFixture virtualServices(List<io.fabric8.kubernetes.api.model.GenericKubernetesResource> value) { virtualServices = value; return this; }
        SnapshotFixture autoscalers(List<io.fabric8.kubernetes.api.model.autoscaling.v2.HorizontalPodAutoscaler> value) { autoscalers = value; return this; }
        SnapshotFixture budgets(List<io.fabric8.kubernetes.api.model.policy.v1.PodDisruptionBudget> value) { budgets = value; return this; }
        SnapshotFixture networkPolicies(List<io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicy> value) { networkPolicies = value; return this; }

        NamespaceSnapshot toSnapshot() {
            return new NamespaceSnapshot(NS, pods, replicaSets, deployments, statefulSets, List.of(), jobs, cronJobs,
                    services, configMaps, secrets, claims, serviceAccounts, roles, roleBindings,
                    ingresses, virtualServices, autoscalers, budgets, networkPolicies, List.of());
        }
    }
}
