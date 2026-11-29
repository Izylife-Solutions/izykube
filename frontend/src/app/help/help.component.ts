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

import { Component } from '@angular/core';

/** How to install, open and use IzyKube. */
@Component({
  selector: 'app-help',
  templateUrl: './help.component.html',
  styleUrls: ['./help.component.scss']
})
export class HelpComponent {
  readonly manifestUrl = 'https://raw.githubusercontent.com/Izylife-Solutions/izykube/main/deploy/izykube.yaml';
  readonly repoUrl = 'https://github.com/Izylife-Solutions/izykube';
  copied: string | null = null;

  readonly shortcuts: { keys: string; action: string }[] = [
    { keys: 'y', action: 'YAML of the selected block' },
    { keys: 'd', action: 'Describe (with events)' },
    { keys: 'l', action: 'Logs (follow, previous instance, pick pod and container)' },
    { keys: 's', action: 'Shell in a container (pods and containers) or Scale (Deployments, StatefulSets)' },
    { keys: 'r', action: 'Rollout restart (Deployments, StatefulSets, DaemonSets)' },
    { keys: 'Ctrl+D', action: 'Delete the object (on a pod: kill it, its controller recreates it)' },
    { keys: 'Esc', action: 'Close the panel or dialog' },
  ];

  copy(text: string, key: string): void {
    navigator.clipboard?.writeText(text).then(() => {
      this.copied = key;
      setTimeout(() => this.copied = null, 1500);
    });
  }
}
