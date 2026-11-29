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

import {
  ChangeDetectorRef, Component, ElementRef, EventEmitter, Input, NgZone, OnChanges, OnDestroy, Output, SimpleChanges, ViewChild
} from '@angular/core';
import { FitAddon } from '@xterm/addon-fit';
import { Terminal } from '@xterm/xterm';

/** WebSocket URL of a container shell. */
export function shellSocketUrl(location: Pick<Location, 'protocol' | 'host'>, namespace: string, pod: string, container?: string | null): string {
  const protocol = location.protocol === 'https:' ? 'wss' : 'ws';
  const query = new URLSearchParams({ namespace, pod });
  if (container) {
    query.set('container', container);
  }
  return `${protocol}://${location.host}/ws/shell?${query}`;
}

/**
 * Interactive shell in a container (kubectl exec -it … -- sh), in a browser terminal.
 * Keystrokes and terminal size go to the server as JSON; output comes back as raw bytes.
 */
@Component({
  selector: 'app-pod-shell-dialog',
  templateUrl: './pod-shell-dialog.component.html',
  styleUrls: ['./pod-shell-dialog.component.scss']
})
export class PodShellDialogComponent implements OnChanges, OnDestroy {
  @Input() visible = false;
  @Input() namespace: string | null = null;
  @Input() pod: string | null = null;
  @Input() container: string | null = null;
  /** Containers of the pod, to switch shell. */
  @Input() containers: string[] = [];
  @Output() visibleChange = new EventEmitter<boolean>();

  @ViewChild('terminalHost') terminalHost?: ElementRef<HTMLDivElement>;

  status: 'connecting' | 'open' | 'closed' = 'closed';
  message: string | null = null;

  private terminal?: Terminal;
  private fit?: FitAddon;
  private socket?: WebSocket;
  private resizeObserver?: ResizeObserver;

  constructor(private zone: NgZone, private cdr: ChangeDetectorRef) {}

  get title(): string {
    return `Shell · ${this.pod ?? ''}${this.container ? ' / ' + this.container : ''}`;
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (this.visible && (changes['visible'] || changes['pod'] || changes['container'])) {
      setTimeout(() => this.connect());
    }
    if (changes['visible'] && !this.visible) {
      this.disconnect();
    }
  }

  ngOnDestroy(): void {
    this.disconnect();
    this.disposeTerminal();
  }

  onVisibleChange(visible: boolean): void {
    if (!visible) {
      this.disconnect();
    }
    this.visibleChange.emit(visible);
  }

  switchContainer(container: string): void {
    this.container = container;
    this.connect();
  }

  reconnect(): void {
    this.connect();
  }

  private connect(attempt = 0): void {
    if (!this.visible || !this.namespace || !this.pod) {
      return;
    }
    if (!this.terminalHost) {
      // the dialog renders its content after it opens
      if (attempt < 40) {
        setTimeout(() => this.connect(attempt + 1), 50);
      }
      return;
    }
    this.disconnect();
    if (this.terminal && this.terminal.element?.parentElement !== this.terminalHost.nativeElement) {
      // the dialog content was rendered again: attach a new terminal to the new host
      this.disposeTerminal();
    }
    if (!this.terminal) {
      this.terminal = new Terminal({
        cursorBlink: true,
        fontSize: 13,
        fontFamily: 'Menlo, Monaco, Consolas, "Liberation Mono", monospace',
        theme: { background: '#0b1222', foreground: '#e2e8f0' },
        scrollback: 5000,
      });
      this.fit = new FitAddon();
      this.terminal.loadAddon(this.fit);
      this.terminal.open(this.terminalHost.nativeElement);
      this.terminal.onData(data => this.send({ type: 'input', data }));
      this.terminal.onResize(size => this.send({ type: 'resize', cols: size.cols, rows: size.rows }));
      this.resizeObserver = new ResizeObserver(() => this.fitTerminal());
      this.resizeObserver.observe(this.terminalHost.nativeElement);
    }
    this.terminal.reset();
    this.fitTerminal();
    this.status = 'connecting';
    this.message = null;
    const socket = new WebSocket(shellSocketUrl(window.location, this.namespace, this.pod, this.container));
    socket.binaryType = 'arraybuffer';
    this.socket = socket;
    socket.onopen = () => this.zone.run(() => {
      this.status = 'open';
      if (this.terminal) {
        this.send({ type: 'resize', cols: this.terminal.cols, rows: this.terminal.rows });
        this.terminal.focus();
      }
      this.cdr.markForCheck();
    });
    socket.onmessage = event => {
      const data = event.data instanceof ArrayBuffer ? new Uint8Array(event.data) : String(event.data);
      this.terminal?.write(data);
    };
    socket.onclose = event => this.zone.run(() => {
      if (this.socket !== socket) {
        return;
      }
      this.status = 'closed';
      this.message = event.reason || (event.code === 1000 ? 'Shell exited.' : 'Connection closed.');
      this.cdr.markForCheck();
    });
  }

  private send(message: object): void {
    if (this.socket?.readyState === WebSocket.OPEN) {
      this.socket.send(JSON.stringify(message));
    }
  }

  private fitTerminal(): void {
    try {
      this.fit?.fit();
    } catch {
      // host not laid out yet
    }
  }

  private disposeTerminal(): void {
    this.resizeObserver?.disconnect();
    this.resizeObserver = undefined;
    this.terminal?.dispose();
    this.terminal = undefined;
    this.fit = undefined;
  }

  private disconnect(): void {
    const socket = this.socket;
    this.socket = undefined;
    socket?.close();
    this.status = 'closed';
  }
}
