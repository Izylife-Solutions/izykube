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

package com.izylife.izykube.configuration;

import io.fabric8.kubernetes.client.KubernetesClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Where IzyKube runs. IzyKube always works on the whole cluster (ClusterRole); its own namespace
 * ({@code IZYKUBE_NAMESPACE}, otherwise the in-cluster ServiceAccount namespace) is hidden from
 * the dashboard.
 */
@Component
public class ViewerProperties {

    private final String namespace;

    public ViewerProperties(@Value("${app.viewer.namespace:}") String configured, KubernetesClient client) {
        this.namespace = StringUtils.hasText(configured) ? configured.trim()
                : StringUtils.hasText(client.getNamespace()) ? client.getNamespace()
                : "izykube";
    }

    /** Namespace IzyKube is deployed in. */
    public String getNamespace() {
        return namespace;
    }
}
