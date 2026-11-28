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

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Settings of the live cluster viewer.
 */
@Component
@ConfigurationProperties(prefix = "app.viewer")
public class ViewerProperties {

    /** When true every mutating endpoint (restart, pod delete, shell, YAML apply) is refused. */
    private boolean readOnly = false;

    /** Namespaces that are never listed nor diagrammed. */
    private List<String> hiddenNamespaces = new ArrayList<>();

    public boolean isReadOnly() {
        return readOnly;
    }

    public void setReadOnly(boolean readOnly) {
        this.readOnly = readOnly;
    }

    public List<String> getHiddenNamespaces() {
        return hiddenNamespaces;
    }

    public void setHiddenNamespaces(List<String> hiddenNamespaces) {
        this.hiddenNamespaces = hiddenNamespaces == null ? new ArrayList<>() : new ArrayList<>(hiddenNamespaces);
    }

    public boolean isHidden(String namespace) {
        if (namespace == null) {
            return false;
        }
        String normalized = namespace.trim().toLowerCase(Locale.ROOT);
        return hiddenNamespaces.stream()
                .filter(value -> value != null && !value.isBlank())
                .anyMatch(value -> value.trim().toLowerCase(Locale.ROOT).equals(normalized));
    }

    public void requireWritable() {
        if (readOnly) {
            throw new ReadOnlyModeException();
        }
    }

    public static class ReadOnlyModeException extends RuntimeException {
        public ReadOnlyModeException() {
            super("IzyKube runs in read-only mode: actions on the cluster are disabled.");
        }
    }
}
