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

import java.util.Locale;

/**
 * Where IzyKube runs and what it may diagram.
 * <p>
 * {@code namespace} is the home namespace: the one IzyKube is deployed in ({@code IZYKUBE_NAMESPACE}
 * overrides it, useful when running outside the cluster; otherwise the in-cluster ServiceAccount
 * namespace is used). {@code scope} ({@code IZYKUBE_SCOPE}) is {@code namespace} (default: only the
 * home namespace, with a namespace-scoped Role) or {@code cluster} (every namespace of the cluster,
 * with a ClusterRole).
 */
@Component
public class ViewerProperties {

    public enum Scope { NAMESPACE, CLUSTER }

    private final String namespace;
    private final Scope scope;

    public ViewerProperties(@Value("${app.viewer.namespace:}") String configured,
                            @Value("${app.viewer.scope:namespace}") String scope,
                            KubernetesClient client) {
        this.namespace = StringUtils.hasText(configured) ? configured.trim()
                : StringUtils.hasText(client.getNamespace()) ? client.getNamespace()
                : "default";
        this.scope = parseScope(scope);
    }

    static Scope parseScope(String value) {
        if (!StringUtils.hasText(value)) {
            return Scope.NAMESPACE;
        }
        try {
            return Scope.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("app.viewer.scope must be 'namespace' or 'cluster', not '" + value + "'");
        }
    }

    public String getNamespace() {
        return namespace;
    }

    public Scope getScope() {
        return scope;
    }

    public boolean isClusterScope() {
        return scope == Scope.CLUSTER;
    }
}
