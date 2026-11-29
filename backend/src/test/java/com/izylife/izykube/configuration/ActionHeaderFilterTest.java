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

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class ActionHeaderFilterTest {

    private MockHttpServletResponse run(String method, String path, boolean header) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        if (header) {
            request.addHeader(ActionHeaderFilter.HEADER, "true");
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        new ActionHeaderFilter().doFilter(request, response, new MockFilterChain());
        return response;
    }

    @Test
    void actionsWithoutTheHeaderAreRefused() throws Exception {
        assertThat(run("POST", "/api/kube/namespaces/shop/workloads/deployment/web/restart", false).getStatus()).isEqualTo(403);
        assertThat(run("DELETE", "/api/kube/namespaces/shop/objects/pod/web-1", false).getStatus()).isEqualTo(403);
    }

    @Test
    void actionsWithTheHeaderAndReadsPassThrough() throws Exception {
        assertThat(run("POST", "/api/kube/namespaces/shop/workloads/deployment/web/restart", true).getStatus()).isEqualTo(200);
        assertThat(run("GET", "/api/kube/namespaces", false).getStatus()).isEqualTo(200);
    }
}
