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

package com.izylife.izykube.dto.topology;

/**
 * Directed relationship between two nodes, with the same meaning the namespace designer gives it.
 *
 * <ul>
 *     <li>{@code Expose} (solid): Service → workload it selects; ConfigMap/Secret → workload it feeds;
 *         workload → volume (PVC) it mounts</li>
 *     <li>{@code Use} (dashed): workload → another Service it calls (DB, API), found in env or loaded ConfigMaps</li>
 *     <li>{@code Container}: workload → container it runs</li>
 *     <li>{@code serviceAccountBinding}: ServiceAccount → workload running as it</li>
 *     <li>{@code appliesTo}: RoleBinding → Role / ServiceAccount</li>
 *     <li>{@code Owns} (dotted, live only): controller → object it creates (CronJob → Job)</li>
 * </ul>
 */
public record TopologyLinkDTO(String id, String from, String to, String type) {

    public static TopologyLinkDTO of(String from, String to, String type) {
        return new TopologyLinkDTO(type + ":" + from + "->" + to, from, to, type);
    }
}
