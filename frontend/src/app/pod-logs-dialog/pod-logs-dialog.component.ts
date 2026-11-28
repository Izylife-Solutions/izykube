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

import { ChangeDetectionStrategy, ChangeDetectorRef, Component, EventEmitter, Input, OnChanges, OnDestroy, Output, SimpleChanges } from '@angular/core';
import { Subscription, finalize } from 'rxjs';
import { KubeExplorerService } from '../services/kube-explorer.service';
import { NotificationService } from '../services/notification.service';

@Component({
  selector: 'app-pod-logs-dialog',
  templateUrl: './pod-logs-dialog.component.html',
  styleUrls: ['./pod-logs-dialog.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class PodLogsDialogComponent implements OnChanges, OnDestroy {
  @Input() visible = false;
  @Input() namespace: string | null = null;
  @Input() podName: string | null = null;
  @Input() container: string | null = null;
  @Output() visibleChange = new EventEmitter<boolean>();

  containers: { label: string; value: string }[] = [];
  selectedContainer: string | null = null;
  content = '';
  loading = false;
  error: string | null = null;
  readonly tailLines = 500;

  private subscription?: Subscription;

  constructor(
    private kubeExplorerService: KubeExplorerService,
    private notificationService: NotificationService,
    private cdr: ChangeDetectorRef
  ) {}

  get title(): string {
    return `Logs • ${this.namespace || '-'}/${this.podName || '-'}`;
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (this.visible && (changes['visible'] || changes['podName'] || changes['container'])) {
      this.open();
    }
  }

  ngOnDestroy(): void {
    this.subscription?.unsubscribe();
  }

  close(): void {
    this.visible = false;
    this.visibleChange.emit(false);
  }

  onContainerChange(container: string): void {
    this.selectedContainer = container;
    this.refresh();
  }

  refresh(): void {
    if (!this.namespace || !this.podName) {
      return;
    }
    this.subscription?.unsubscribe();
    this.loading = true;
    this.error = null;
    this.subscription = this.kubeExplorerService.getPodLogs(this.namespace, this.podName, this.selectedContainer, this.tailLines).pipe(
      finalize(() => {
        this.loading = false;
        this.cdr.markForCheck();
      })
    ).subscribe({
      next: logs => this.content = logs || '',
      error: error => this.error = error?.error?.message || 'Unable to load logs.'
    });
  }

  copy(): void {
    navigator.clipboard?.writeText(this.content).then(
      () => this.notificationService.success('Logs copied', 'Log output copied to clipboard.'),
      () => this.notificationService.error('Copy failed', 'Unable to copy logs to clipboard.')
    );
  }

  private open(): void {
    this.content = '';
    this.containers = [];
    this.selectedContainer = this.container;
    if (!this.namespace || !this.podName) {
      return;
    }
    this.kubeExplorerService.getPod(this.namespace, this.podName).subscribe({
      next: pod => {
        const spec: any = (pod as any)?.spec || {};
        const names: string[] = [...(spec.initContainers || []), ...(spec.containers || [])]
          .map((container: any) => container?.name)
          .filter((name: string | undefined): name is string => !!name);
        this.containers = names.map(name => ({ label: name, value: name }));
        if (!this.selectedContainer || !names.includes(this.selectedContainer)) {
          this.selectedContainer = (spec.containers || [])[0]?.name ?? names[0] ?? null;
        }
        this.cdr.markForCheck();
        this.refresh();
      },
      error: () => this.refresh()
    });
  }
}
