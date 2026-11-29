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


package com.izylife.izykube.web;

import com.izylife.izykube.configuration.ViewerProperties;
import com.izylife.izykube.dto.kube.NamespaceOverviewDTO;
import com.izylife.izykube.dto.kube.PodSummaryDTO;
import com.izylife.izykube.dto.topology.TopologyDTO;
import com.izylife.izykube.services.DescribeService;
import com.izylife.izykube.services.KubernetesExplorerService;
import com.izylife.izykube.services.NamespaceAccess;
import com.izylife.izykube.services.NamespaceOverviewService;
import com.izylife.izykube.services.topology.TopologyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Read-only API of the live diagram. Every namespace in a path is checked by {@link NamespaceAccess}:
 * in namespace scope only the namespace IzyKube is deployed in, in cluster scope any namespace.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kube")
public class KubernetesExplorerController {

    /** Logs and manifests can hold any character: without an explicit charset text/plain is sent as ISO-8859-1. */
    private static final String TEXT_UTF8 = "text/plain;charset=UTF-8";

    private final KubernetesExplorerService explorerService;
    private final TopologyService topologyService;
    private final NamespaceAccess namespaceAccess;
    private final NamespaceOverviewService namespaceOverviewService;
    private final DescribeService describeService;
    private final ViewerProperties viewerProperties;

    /** Home namespace and scope; also the readiness probe, so it does not call the Kubernetes API. */
    @GetMapping("/info")
    public Map<String, String> info() {
        return Map.of(
                "namespace", viewerProperties.getNamespace(),
                "scope", viewerProperties.getScope().name().toLowerCase(Locale.ROOT));
    }

    /** Rows of the namespace grid: visible namespaces with pod and workload counts. */
    @GetMapping("/namespaces")
    public ResponseEntity<List<NamespaceOverviewDTO>> namespaces() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(namespaceOverviewService.overview());
    }

    @GetMapping("/namespaces/{namespace}/topology")
    public ResponseEntity<TopologyDTO> getTopology(@PathVariable String namespace) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(topologyService.getTopology(namespaceAccess.require(namespace)));
    }

    @GetMapping(value = "/namespaces/{namespace}/manifests/{kind}/{name}", produces = TEXT_UTF8)
    public ResponseEntity<String> getManifest(@PathVariable String namespace, @PathVariable String kind, @PathVariable String name) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(explorerService.getManifest(kind, namespaceAccess.require(namespace), name));
    }

    @GetMapping("/namespaces/{namespace}/workloads/{kind}/{name}/pods")
    public ResponseEntity<List<PodSummaryDTO>> getWorkloadPods(@PathVariable String namespace, @PathVariable String kind, @PathVariable String name) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(explorerService.getWorkloadPods(kind, namespaceAccess.require(namespace), name));
    }

    /** Text description of an object in the spirit of kubectl describe, with its recent events. */
    @GetMapping(value = "/namespaces/{namespace}/describe/{kind}/{name}", produces = TEXT_UTF8)
    public ResponseEntity<String> describe(@PathVariable String namespace, @PathVariable String kind, @PathVariable String name) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(describeService.describe(kind, namespaceAccess.require(namespace), name));
    }

    /** Last lines of a container log; previous=true reads the instance before the last restart. */
    @GetMapping(value = "/namespaces/{namespace}/pods/{pod}/logs", produces = TEXT_UTF8)
    public ResponseEntity<String> logs(@PathVariable String namespace, @PathVariable String pod,
                                       @RequestParam(required = false) String container,
                                       @RequestParam(defaultValue = "false") boolean previous,
                                       @RequestParam(required = false) Integer tailLines) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(explorerService.getPodLogs(namespaceAccess.require(namespace), pod, container, previous, tailLines));
    }
}
