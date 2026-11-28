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

import { Injectable } from '@angular/core';

@Injectable({
  providedIn: 'root'
})
export class IconService {
  private icons: { [key: string]: string } = {};

  // Define a configuration object with icon names and file paths
  // Same icons the namespace designer used; live-only kinds reuse the closest designer icon.
  private iconConfig = {
    'service': 'pi pi-share-alt',
    'configmap': 'pi pi-clone',
    'secret': 'pi pi-lock',
    'container': 'pi pi-box',
    'pod': 'pi pi-box',
    'deployment': 'pi pi-sitemap',
    'statefulset': 'pi pi-sitemap',
    'daemonset': 'pi pi-sitemap',
    'job': 'pi pi-refresh',
    'cronjob': 'pi pi-refresh',
    'accesspolicy': 'pi pi-shield',
    'role': 'pi pi-shield',
    'rolebinding': 'pi pi-link',
    'serviceaccount': 'pi pi-id-card',
    'volume': 'pi pi-database',
    'pvc': 'pi pi-database',
    'ingress': 'pi pi-globe',
    'virtualservice': 'assets/images/diagram/istio.svg',
    'cr': 'pi pi-sliders-h',
    'hpa': 'pi pi-chart-line',
    'pdb': 'pi pi-heart',
    'networkpolicy': 'pi pi-filter'
  };

  constructor() {
    // Initialize the icons map with the configuration object
    this.icons = { ...this.iconConfig };
  }

  // Retrieve the file path for a given image name
  getIconPath(name: string): string {
    return this.icons[name] || '';
  }
}
