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
import com.izylife.izykube.dto.kube.NamespaceDTO;
import com.izylife.izykube.dto.kube.PodSummaryDTO;
import com.izylife.izykube.dto.topology.TopologyDTO;
import com.izylife.izykube.services.KubernetesExplorerService;
import com.izylife.izykube.services.topology.TopologyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * API of the live cluster diagram.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kube")
public class KubernetesExplorerController {

    private final KubernetesExplorerService explorerService;
    private final TopologyService topologyService;
    private final ViewerProperties viewerProperties;

    @GetMapping("/capabilities")
    public Map<String, Object> capabilities() {
        return Map.of("readOnly", viewerProperties.isReadOnly());
    }

    @GetMapping("/namespaces")
    public ResponseEntity<List<NamespaceDTO>> listNamespaces() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(explorerService.listNamespaces());
    }

    @GetMapping("/namespaces/{namespace}/topology")
    public ResponseEntity<TopologyDTO> getTopology(@PathVariable String namespace) {
        if (viewerProperties.isHidden(namespace)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(topologyService.getTopology(namespace));
    }

    @GetMapping("/workloads/{kind}/{namespace}/{name}/pods")
    public ResponseEntity<List<PodSummaryDTO>> getWorkloadPods(@PathVariable String kind,
                                                               @PathVariable String namespace,
                                                               @PathVariable String name) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(explorerService.getWorkloadPods(kind, namespace, name));
    }

    @PostMapping("/workloads/{kind}/{namespace}/{name}/restart")
    public ResponseEntity<Void> restartWorkload(@PathVariable String kind,
                                                @PathVariable String namespace,
                                                @PathVariable String name) {
        explorerService.restartWorkload(kind, namespace, name);
        return ResponseEntity.accepted().build();
    }

    @DeleteMapping("/pods/{namespace}/{name}")
    public ResponseEntity<Void> restartPod(@PathVariable String namespace, @PathVariable String name) {
        explorerService.restartPod(namespace, name);
        return ResponseEntity.accepted().build();
    }
}
