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
import com.izylife.izykube.dto.kube.PodSummaryDTO;
import com.izylife.izykube.dto.topology.TopologyDTO;
import com.izylife.izykube.services.KubernetesExplorerService;
import com.izylife.izykube.services.topology.TopologyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Read-only API of the live diagram of the namespace IzyKube is deployed in.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kube")
public class KubernetesExplorerController {

    private final KubernetesExplorerService explorerService;
    private final TopologyService topologyService;
    private final ViewerProperties viewerProperties;

    @GetMapping("/info")
    public Map<String, String> info() {
        return Map.of("namespace", viewerProperties.getNamespace());
    }

    @GetMapping("/topology")
    public ResponseEntity<TopologyDTO> getTopology() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(topologyService.getTopology(viewerProperties.getNamespace()));
    }

    @GetMapping(value = "/manifests/{kind}/{name}", produces = "text/plain")
    public ResponseEntity<String> getManifest(@PathVariable String kind, @PathVariable String name) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(explorerService.getManifest(kind, viewerProperties.getNamespace(), name));
    }

    @GetMapping("/workloads/{kind}/{name}/pods")
    public ResponseEntity<List<PodSummaryDTO>> getWorkloadPods(@PathVariable String kind, @PathVariable String name) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(explorerService.getWorkloadPods(kind, viewerProperties.getNamespace(), name));
    }
}
