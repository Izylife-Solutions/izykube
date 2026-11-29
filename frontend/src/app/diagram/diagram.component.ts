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
  AfterViewInit,
  ChangeDetectorRef,
  Component,
  ElementRef,
  EventEmitter,
  HostListener,
  Input,
  NgZone,
  OnChanges,
  OnDestroy,
  Output,
  SimpleChanges,
  ViewChild
} from '@angular/core';
import { ConfirmationService } from 'primeng/api';
import { OverlayPanel } from 'primeng/overlaypanel';
import { Subscription, finalize } from 'rxjs';
import interact from 'interactjs';
import { IconService } from '../services/icon.service';
import { KubeExplorerService } from '../services/kube-explorer.service';
import { NotificationService } from '../services/notification.service';
import { PodSummary, Topology, TopologyLink, TopologyLinkType, TopologyNode, parseNodeId } from '../model/topology';
import { Point, layoutTopology } from './topology-layout';

export interface DiagramNode extends TopologyNode {
  x: number;
  y: number;
  icon: string;
}

interface ConnectionPoint {
  side: 'top' | 'right' | 'bottom' | 'left';
  x: number;
  y: number;
}

export interface DiagramLinkView extends TopologyLink {
  x1: number;
  y1: number;
  x2: number;
  y2: number;
}

export interface DiagramFilters {
  containers: boolean;
  configuration: boolean;
  rbac: boolean;
  policies: boolean;
}

/** Verb shown in an arrow's tooltip. Only two arrow styles: solid = dependency, dashed = use. */
const LINK_VERBS: Record<TopologyLinkType, string> = {
  Expose: 'depends on',
  Use: 'uses',
  Container: 'runs',
  serviceAccountBinding: 'runs as',
  appliesTo: 'applies to',
  Owns: 'creates'
};

type TextMode = 'yaml' | 'describe';

export interface LogViewer {
  visible: boolean;
  title: string;
  pods: PodSummary[];
  pod: string | null;
  container: string | null;
  previous: boolean;
  tailLines: number;
  /** Follow the log as it is written (kubectl logs -f). */
  follow: boolean;
  text: string;
  loading: boolean;
  error: string | null;
  copied: boolean;
}

function actionError(error: any): string {
  return error?.error?.message || error?.message || 'The cluster refused the request.';
}

/** Message of a failed text request (the error body is text, possibly JSON). */
function textError(error: any, fallback: string): string {
  try {
    return JSON.parse(error?.error)?.message || fallback;
  } catch {
    return typeof error?.error === 'string' && error.error.length < 300 ? error.error : fallback;
  }
}

/** Kinds the server can return a manifest for. */
const MANIFEST_KINDS = new Set([
  'pod', 'deployment', 'statefulset', 'daemonset', 'job', 'cronjob', 'service', 'configmap', 'secret', 'pvc',
  'serviceaccount', 'role', 'rolebinding', 'ingress', 'networkpolicy', 'hpa', 'pdb'
]);

export interface LegendKind {
  kind: string;
  label: string;
  icon: string;
}

const KIND_LABELS: Record<string, string> = {
  service: 'Service',
  deployment: 'Deployment',
  statefulset: 'StatefulSet',
  daemonset: 'DaemonSet',
  cronjob: 'CronJob',
  job: 'Job',
  pod: 'Pod',
  container: 'Container',
  configmap: 'ConfigMap',
  secret: 'Secret',
  pvc: 'PersistentVolumeClaim',
  serviceaccount: 'ServiceAccount',
  role: 'Role',
  rolebinding: 'RoleBinding',
  ingress: 'Ingress',
  virtualservice: 'VirtualService',
  hpa: 'HorizontalPodAutoscaler',
  pdb: 'PodDisruptionBudget',
  networkpolicy: 'NetworkPolicy',
  cr: 'Custom resource'
};

/**
 * Live, read-only diagram of one namespace. Nodes, icons, badges and arrows are the ones of the
 * namespace designer; positions come from an automatic layered layout and can be rearranged by
 * dragging (remembered per namespace in this browser).
 */
@Component({
  selector: 'app-diagram',
  templateUrl: './diagram.component.html',
  styleUrls: ['./diagram.component.scss']
})
export class DiagramComponent implements OnChanges, AfterViewInit, OnDestroy {

  @Input() topology: Topology | null = null;
  @Input() filterText = '';
  @Input() filters: DiagramFilters = { containers: true, configuration: true, rbac: true, policies: true };
  /** An action changed the cluster: the page reloads the diagram. */
  @Output() changed = new EventEmitter<void>();

  @ViewChild('diagramCanvas', { static: true }) diagramCanvas!: ElementRef<HTMLDivElement>;
  @ViewChild('diagramGrid', { static: true }) diagramGrid!: ElementRef<HTMLDivElement>;
  @ViewChild('diagramSurface', { static: true }) diagramSurface!: ElementRef<HTMLDivElement>;
  @ViewChild('nodeOverlay') nodeOverlay?: OverlayPanel;
  @ViewChild('minimapSvg') minimapSvg?: ElementRef<SVGElement>;
  @ViewChild('logsText') logsText?: ElementRef<HTMLPreElement>;

  nodes: DiagramNode[] = [];
  links: DiagramLinkView[] = [];
  selectedNode: DiagramNode | null = null;
  readonly nodeContentSize = 88;
  readonly nodeBorderWidth = 3;
  private readonly surfacePadding = 200;
  surfaceWidth = 1600;
  surfaceHeight = 1200;
  viewportRect = { x: 0, y: 0, width: 0, height: 0 };
  viewportState = { offsetX: 0, offsetY: 0, scale: 1 };
  viewportTransform = 'translate(0px, 0px) scale(1)';
  isPanning = false;
  minimapVisible = true;
  legendVisible = true;
  readonly minimapSize = { width: 240, height: 170 };
  /** Kinds drawn right now, for the legend. */
  legendKinds: LegendKind[] = [];
  /** Badges drawn right now, for the legend. */
  legendBadges: { label: string; title: string }[] = [];

  /** Read-only text of a block: its YAML manifest or its describe output. */
  manifest: { visible: boolean; mode: TextMode; title: string; yaml: string; loading: boolean; error: string | null; copied: boolean } =
    { visible: false, mode: 'yaml', title: '', yaml: '', loading: false, error: null, copied: false };

  /** Log viewer: one container of one of the pods behind the selected block. */
  logs: LogViewer = {
    visible: false, title: '', pods: [], pod: null, container: null, previous: false, tailLines: 500, follow: false,
    text: '', loading: false, error: null, copied: false
  };
  readonly logLineOptions = [100, 500, 1000, 5000];
  /** Lines kept while following a log. */
  static readonly FOLLOW_MAX_LINES = 10000;

  shell: { visible: boolean; pod: string | null; container: string | null; containers: string[] } =
    { visible: false, pod: null, container: null, containers: [] };

  scaleDialog: { visible: boolean; kind: string; name: string; replicas: number; busy: boolean } =
    { visible: false, kind: '', name: '', replicas: 1, busy: false };

  overlayPods: PodSummary[] = [];
  overlayPodsLoading = false;
  overlayPodsError: string | null = null;

  namespace: string | null = null;
  private positions = new Map<string, Point>();
  private draggedIds = new Set<string>();
  private matchIds: Set<string> | null = null;
  private panStart = { x: 0, y: 0, offsetX: 0, offsetY: 0 };
  /** Figma-style: while Space is held, dragging anywhere (nodes included) pans the view. */
  private spaceHeld = false;
  private isDraggingMinimap = false;
  private readonly minimapPreferenceKey = 'diagram:minimap:visible';
  private suppressClick = false;
  private podsSubscription?: Subscription;
  private manifestSubscription?: Subscription;
  private logsSubscription?: Subscription;
  private logStream?: EventSource;
  private readonly listeners: Array<() => void> = [];
  private fitPending = false;
  /** True until the user pans, zooms or drags: the view keeps fitting the diagram when the canvas resizes. */
  private autoFit = true;
  private resizeObserver?: ResizeObserver;

  constructor(
    private iconService: IconService,
    private kubeExplorerService: KubeExplorerService,
    private zone: NgZone,
    private cdr: ChangeDetectorRef,
    private confirmation: ConfirmationService,
    private notifications: NotificationService
  ) {
    this.minimapVisible = this.restoreFlag(this.minimapPreferenceKey, true);
  }

  get minimapToggleLabel(): string {
    return this.minimapVisible
      ? $localize`:@@diagram.hideMap:Hide map`
      : $localize`:@@diagram.showMap:Show map`;
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['topology'] || changes['filters'] || changes['filterText']) {
      this.rebuild();
    }
  }

  ngAfterViewInit(): void {
    this.zone.runOutsideAngular(() => {
      this.initializeDrag();
      this.initializePanAndZoom();
    });
    // The canvas size is known only after the first render: measure it on the next tick.
    setTimeout(() => {
      this.updateSurfaceSize();
      this.applyViewportTransform();
    });
    if (typeof ResizeObserver !== 'undefined') {
      this.resizeObserver = new ResizeObserver(() => this.zone.run(() => {
        this.updateSurfaceSize();
        if (this.autoFit) {
          this.fitToView();
        }
      }));
      this.resizeObserver.observe(this.diagramCanvas.nativeElement);
    }
  }

  ngOnDestroy(): void {
    interact('.diagram-node').unset();
    this.resizeObserver?.disconnect();
    this.listeners.forEach(remove => remove());
    this.podsSubscription?.unsubscribe();
    this.manifestSubscription?.unsubscribe();
    this.logsSubscription?.unsubscribe();
    this.stopFollowing();
  }

  // ------------------------------------------------------------------ model

  private rebuild(): void {
    const topology = this.topology;
    if (!topology) {
      this.nodes = [];
      this.links = [];
      return;
    }
    if (topology.namespace !== this.namespace) {
      this.namespace = topology.namespace;
      this.positions = this.restorePositions(topology.namespace);
      this.draggedIds = new Set(this.positions.keys());
      this.selectedNode = null;
      this.fitPending = true;
      this.autoFit = true;
    }

    const visible = topology.nodes.filter(node => this.isKindVisible(node));
    const visibleIds = new Set(visible.map(node => node.id));
    const visibleLinks = topology.links.filter(link => visibleIds.has(link.from) && visibleIds.has(link.to));
    const layout = layoutTopology(visible, visibleLinks);

    this.nodes = visible.map(node => {
      const position = this.draggedIds.has(node.id) ? this.positions.get(node.id) : undefined;
      const point = position ?? layout.get(node.id) ?? { x: 60, y: 60 };
      return { ...node, x: point.x, y: point.y, icon: this.iconService.getIconPath(node.kind) || 'pi pi-box' };
    });
    if (this.selectedNode) {
      this.selectedNode = this.nodes.find(node => node.id === this.selectedNode!.id) ?? null;
    }
    this.legendKinds = this.computeLegendKinds();
    this.legendBadges = this.computeLegendBadges();
    this.matchIds = this.computeMatches();
    this.links = visibleLinks.map(link => ({ ...link, x1: 0, y1: 0, x2: 0, y2: 0 }));
    this.updateLinkGeometry();
    this.updateSurfaceSize();
    if (this.fitPending) {
      this.fitPending = false;
      setTimeout(() => this.fitToView(), 0);
    }
  }

  private computeLegendKinds(): LegendKind[] {
    const present = new Set(this.nodes.map(node => node.kind as string));
    return Object.keys(KIND_LABELS)
      .filter(kind => present.has(kind))
      .map(kind => ({ kind, label: KIND_LABELS[kind], icon: this.iconService.getIconPath(kind) || 'pi pi-box' }));
  }

  private computeLegendBadges(): { label: string; title: string }[] {
    const badges = new Map<string, string>();
    this.nodes.forEach(node => {
      [this.getContainerBadge(node), this.getWorkloadBadge(node), this.getServiceBadge(node), this.getAccessPolicyBadge(node)]
        .forEach(badge => {
          if (badge && !badges.has(badge.label)) {
            badges.set(badge.label, badge.title);
          }
        });
      if (this.showReplicaBadge(node) && !badges.has('n')) {
        badges.set('n', 'Number of replicas (shown when more than 1)');
      }
    });
    return Array.from(badges, ([label, title]) => ({ label, title }));
  }

  private isKindVisible(node: TopologyNode): boolean {
    if (!this.filters.containers && node.kind === 'container') {
      return false;
    }
    if (!this.filters.configuration && (node.kind === 'configmap' || node.kind === 'secret' || node.kind === 'pvc')) {
      return false;
    }
    if (!this.filters.rbac && (node.kind === 'serviceaccount' || node.kind === 'role' || node.kind === 'rolebinding')) {
      return false;
    }
    if (this.filters.policies === false && (node.kind === 'hpa' || node.kind === 'pdb' || node.kind === 'networkpolicy')) {
      return false;
    }
    return true;
  }

  private computeMatches(): Set<string> | null {
    const text = (this.filterText || '').trim().toLowerCase();
    if (!text) {
      return null;
    }
    return new Set(this.nodes
      .filter(node => node.name.toLowerCase().includes(text) || node.kind.includes(text) || (node.status || '').toLowerCase().includes(text))
      .map(node => node.id));
  }

  resetLayout(): void {
    if (!this.namespace) {
      return;
    }
    this.positions.clear();
    this.draggedIds.clear();
    this.persistPositions();
    this.fitPending = true;
    this.autoFit = true;
    this.rebuild();
  }

  // ------------------------------------------------------------------ node presentation

  isDimmed(node: DiagramNode): boolean {
    if (this.matchIds) {
      return !this.matchIds.has(node.id);
    }
    if (this.selectedNode) {
      return node.id !== this.selectedNode.id && !this.links.some(link =>
        (link.from === this.selectedNode!.id && link.to === node.id) || (link.to === this.selectedNode!.id && link.from === node.id));
    }
    return false;
  }

  isLinkHighlighted(link: DiagramLinkView): boolean {
    return !!this.selectedNode && (link.from === this.selectedNode.id || link.to === this.selectedNode.id);
  }

  isLinkDimmed(link: DiagramLinkView): boolean {
    if (this.matchIds) {
      return !this.matchIds.has(link.from) && !this.matchIds.has(link.to);
    }
    return !!this.selectedNode && !this.isLinkHighlighted(link);
  }

  linkTitle(link: TopologyLink): string {
    const from = parseNodeId(link.from);
    const to = parseNodeId(link.to);
    const describe = (kind: string, name: string) => `${KIND_LABELS[kind] ?? kind} ${name.split('/').pop()}`;
    return `${describe(from.kind, from.name)} ${LINK_VERBS[link.type] ?? '→'} ${describe(to.kind, to.name)}`;
  }

  /** Solid = dependency, dashed = use (a workload calling another Service). */
  linkDash(link: TopologyLink): string | null {
    return link.type === 'Use' ? '6 3' : null;
  }

  nodeBorder(node: DiagramNode): string {
    if (this.selectedNode?.id === node.id) {
      return '3px solid #007bff';
    }
    if (!node.healthy) {
      return node.status === 'missing' ? '3px dashed #d92d20' : '3px solid #d92d20';
    }
    return '3px solid #ccc';
  }

  nodeTooltip(node: DiagramNode): string {
    return [
      `${this.kindLabel(node)} ${node.name}`,
      node.status,
      node.reason && !node.healthy ? `⚠ ${node.reason}` : null,
      node.detail
    ].filter(Boolean).join('\n');
  }

  kindLabel(node: TopologyNode): string {
    if (node.kind === 'role' && node.role === 'ClusterRole') {
      return 'ClusterRole';
    }
    if (node.kind === 'cr' && node.role) {
      return `${node.role} (custom resource)`;
    }
    return KIND_LABELS[node.kind] ?? node.kind;
  }

  getContainerBadge(node: DiagramNode): { label: string; cssClass: string; title: string } | null {
    if (node.kind !== 'container') {
      return null;
    }
    switch (node.role) {
      case 'INIT':
        return { label: 'I', cssClass: 'diagram-node__badge--init', title: 'Init container' };
      case 'SIDECAR':
        return { label: 'S', cssClass: 'diagram-node__badge--sidecar', title: 'Sidecar container' };
      default:
        return null;
    }
  }

  getWorkloadBadge(node: DiagramNode): { label: string; title: string } | null {
    switch (node.kind) {
      case 'statefulset':
        return { label: 'SS', title: $localize`:@@diagram.statefulSetWorkloadBadge:StatefulSet workload` };
      case 'daemonset':
        return { label: 'DS', title: $localize`:@@diagram.daemonSetWorkloadBadge:DaemonSet workload` };
      case 'cronjob':
        return { label: 'CJ', title: 'CronJob' };
      case 'pod':
        return { label: 'POD', title: 'Pod without a workload' };
      case 'pvc':
        return { label: 'PVC', title: 'PersistentVolumeClaim' };
      case 'hpa':
        return { label: 'HPA', title: 'HorizontalPodAutoscaler' };
      case 'pdb':
        return { label: 'PDB', title: 'PodDisruptionBudget' };
      case 'networkpolicy':
        return { label: 'NETPOL', title: 'NetworkPolicy' };
      case 'virtualservice':
        return { label: 'VS', title: 'Istio VirtualService' };
      case 'cr':
        return { label: 'CR', title: 'Custom resource managed by an operator' };
      default:
        return null;
    }
  }

  getServiceBadge(node: DiagramNode): { label: string; title: string } | null {
    if (node.kind !== 'service') {
      return null;
    }
    switch (node.role) {
      case 'NodePort':
        return { label: 'NP', title: 'NodePort service' };
      case 'LoadBalancer':
        return { label: 'LB', title: 'LoadBalancer service' };
      case 'ExternalName':
        return { label: 'EXT', title: 'ExternalName service' };
      default:
        return null;
    }
  }

  getAccessPolicyBadge(node: DiagramNode): { label: string; title: string; cssClass: string } | null {
    if (node.kind === 'role' && node.role === 'ClusterRole') {
      return { label: 'CR', title: $localize`:@@diagram.clusterRoleBadge:ClusterRole`, cssClass: 'diagram-node__rbac-badge--cluster-role' };
    }
    return null;
  }

  showReplicaBadge(node: DiagramNode): boolean {
    return ['deployment', 'statefulset', 'daemonset'].includes(node.kind) && (node.replicas || 0) > 1;
  }

  isPrimeIcon(icon?: string): boolean {
    return !!icon && icon.trim().startsWith('pi ');
  }

  trackNode(_: number, node: DiagramNode): string {
    return node.id;
  }

  trackLink(_: number, link: DiagramLinkView): string {
    return link.id;
  }

  // ------------------------------------------------------------------ node panel

  onNodeClick(event: MouseEvent, node: DiagramNode): void {
    event.stopPropagation();
    if (this.suppressClick) {
      this.suppressClick = false;
      return;
    }
    this.selectedNode = node;
    this.loadOverlayPods(node);
    this.nodeOverlay?.hide();
    const target = event.currentTarget as HTMLElement;
    setTimeout(() => this.nodeOverlay?.show(event, target), 0);
  }

  clearSelection(): void {
    this.selectedNode = null;
    this.nodeOverlay?.hide();
  }

  /** Object whose manifest a node shows: containers show their workload's manifest. */
  manifestTarget(node: TopologyNode): { kind: string; name: string } | null {
    if (node.status === 'missing' || (node.kind === 'role' && node.role === 'ClusterRole')) {
      return null;
    }
    const target = node.kind === 'container' && node.owner ? parseNodeId(node.owner) : parseNodeId(node.id);
    return MANIFEST_KINDS.has(target.kind) ? target : null;
  }

  showManifest(node: TopologyNode): void {
    this.showText(node, 'yaml');
  }

  showDescribe(node: TopologyNode): void {
    this.showText(node, 'describe');
  }

  private showText(node: TopologyNode, mode: TextMode): void {
    const target = this.manifestTarget(node);
    const namespace = this.namespace;
    if (!target || !namespace) {
      return;
    }
    this.nodeOverlay?.hide();
    this.manifestSubscription?.unsubscribe();
    const title = `${KIND_LABELS[target.kind] ?? target.kind} ${target.name} · ${mode === 'yaml' ? 'YAML' : 'Describe'}`;
    this.manifest = { visible: true, mode, title, yaml: '', loading: true, error: null, copied: false };
    const request = mode === 'yaml'
      ? this.kubeExplorerService.getManifest(namespace, target.kind, target.name)
      : this.kubeExplorerService.describe(namespace, target.kind, target.name);
    this.manifestSubscription = request.pipe(
      finalize(() => {
        this.manifest = { ...this.manifest, loading: false };
        this.cdr.markForCheck();
      })
    ).subscribe({
      next: yaml => this.manifest = { ...this.manifest, yaml },
      error: error => this.manifest = { ...this.manifest, error: textError(error, mode === 'yaml' ? 'Unable to load the manifest.' : 'Unable to describe the object.') }
    });
  }

  /** Opens the logs of a pod behind the block (the given one, else the first); a container block preselects its container. */
  showLogs(node: TopologyNode, pod?: PodSummary): void {
    const pods = this.overlayPods;
    const chosen = pod ?? pods.find(p => p.status === 'Running') ?? pods[0];
    if (!chosen) {
      return;
    }
    this.nodeOverlay?.hide();
    const preferred = node.kind === 'container' ? node.name : null;
    this.logs = {
      ...this.logs,
      visible: true,
      title: `Logs · ${KIND_LABELS[node.kind] ?? node.kind} ${node.name}`,
      pods: [...pods],
      pod: chosen.name,
      container: preferred && chosen.containers?.includes(preferred) ? preferred : chosen.containers?.[0] ?? null,
      previous: false,
      text: '',
      error: null,
      copied: false
    };
    this.reloadLogs();
  }

  get logContainers(): string[] {
    return this.logs.pods.find(pod => pod.name === this.logs.pod)?.containers ?? [];
  }

  onLogsPodChange(pod: string): void {
    const containers = this.logs.pods.find(p => p.name === pod)?.containers ?? [];
    const container = this.logs.container && containers.includes(this.logs.container) ? this.logs.container : containers[0] ?? null;
    this.logs = { ...this.logs, pod, container };
    this.reloadLogs();
  }

  onLogsOptionChange(change: Partial<LogViewer>): void {
    this.logs = { ...this.logs, ...change };
    this.reloadLogs();
  }

  reloadLogs(): void {
    const namespace = this.namespace;
    const pod = this.logs.pod;
    if (!namespace || !pod) {
      return;
    }
    this.logsSubscription?.unsubscribe();
    this.stopFollowing();
    if (this.logs.follow && !this.logs.previous) {
      this.followLogs(namespace, pod);
      return;
    }
    this.logs = { ...this.logs, loading: true, error: null, copied: false };
    this.logsSubscription = this.kubeExplorerService.getLogs(namespace, pod, {
      container: this.logs.container ?? undefined,
      previous: this.logs.previous,
      tailLines: this.logs.tailLines
    }).pipe(
      finalize(() => {
        this.logs = { ...this.logs, loading: false };
        this.cdr.markForCheck();
      })
    ).subscribe({
      next: text => {
        this.logs = { ...this.logs, text };
        // show the most recent lines
        setTimeout(() => {
          const element = this.logsText?.nativeElement;
          if (element) {
            element.scrollTop = element.scrollHeight;
          }
        });
      },
      error: error => this.logs = { ...this.logs, text: '', error: textError(error, 'Unable to read the logs.') }
    });
  }

  onLogsVisibleChange(visible: boolean): void {
    this.logs = { ...this.logs, visible };
    if (!visible) {
      this.logsSubscription?.unsubscribe();
      this.stopFollowing();
    }
  }

  /** kubectl logs -f: the last lines, then each new line as it is written. */
  private followLogs(namespace: string, pod: string): void {
    const url = this.kubeExplorerService.followLogsUrl(namespace, pod, {
      container: this.logs.container ?? undefined,
      tailLines: this.logs.tailLines
    });
    this.logs = { ...this.logs, text: '', loading: true, error: null, copied: false };
    const stream = new EventSource(url);
    this.logStream = stream;
    let lines: string[] = [];
    let pending = false;
    const flush = () => {
      pending = false;
      if (lines.length > DiagramComponent.FOLLOW_MAX_LINES) {
        lines = lines.slice(-DiagramComponent.FOLLOW_MAX_LINES);
      }
      const element = this.logsText?.nativeElement;
      const atBottom = !element || element.scrollHeight - element.scrollTop - element.clientHeight < 40;
      this.logs = { ...this.logs, text: lines.join('\n'), loading: false };
      this.cdr.markForCheck();
      if (atBottom) {
        setTimeout(() => {
          const el = this.logsText?.nativeElement;
          if (el) {
            el.scrollTop = el.scrollHeight;
          }
        });
      }
    };
    this.zone.runOutsideAngular(() => {
      stream.addEventListener('line', event => {
        lines.push((event as MessageEvent).data);
        if (!pending) {
          pending = true;
          setTimeout(() => this.zone.run(flush), 150);
        }
      });
      stream.addEventListener('end', () => this.zone.run(() => {
        this.stopFollowing();
        flush();
        this.logs = { ...this.logs, follow: false };
        this.notifications.info('Log ended', 'The container stopped writing to its log.');
      }));
      stream.onopen = () => this.zone.run(() => {
        this.logs = { ...this.logs, loading: false };
        this.cdr.markForCheck();
      });
      stream.onerror = () => this.zone.run(() => {
        if (stream.readyState === EventSource.CLOSED) {
          this.stopFollowing();
          this.logs = { ...this.logs, loading: false, follow: false, error: this.logs.text ? null : 'Unable to follow the logs.' };
          this.cdr.markForCheck();
        }
      });
    });
  }

  private stopFollowing(): void {
    this.logStream?.close();
    this.logStream = undefined;
  }

  copyLogs(): void {
    navigator.clipboard?.writeText(this.logs.text).then(() => {
      this.logs = { ...this.logs, copied: true };
      this.cdr.markForCheck();
    });
  }

  copyManifest(): void {
    navigator.clipboard?.writeText(this.manifest.yaml).then(() => {
      this.manifest = { ...this.manifest, copied: true };
      this.cdr.markForCheck();
    });
  }

  // ------------------------------------------------------------------ actions (k9s-style)

  canScale(node: TopologyNode): boolean {
    return (node.kind === 'deployment' || node.kind === 'statefulset') && node.status !== 'missing';
  }

  canRestart(node: TopologyNode): boolean {
    return (node.kind === 'deployment' || node.kind === 'statefulset' || node.kind === 'daemonset') && node.status !== 'missing';
  }

  canDelete(node: TopologyNode): boolean {
    return node.kind !== 'container' && !!this.manifestTarget(node);
  }

  canShell(node: TopologyNode): boolean {
    return this.canListPods(node) && node.kind !== 'job';
  }

  openScale(node: TopologyNode): void {
    if (!this.canScale(node)) {
      return;
    }
    this.nodeOverlay?.hide();
    this.scaleDialog = { visible: true, kind: node.kind, name: node.name, replicas: node.replicas ?? 1, busy: false };
  }

  applyScale(): void {
    const namespace = this.namespace;
    const { kind, name, replicas } = this.scaleDialog;
    if (!namespace || !Number.isInteger(replicas) || replicas < 0) {
      return;
    }
    this.scaleDialog = { ...this.scaleDialog, busy: true };
    this.kubeExplorerService.scale(namespace, kind, name, replicas).pipe(
      finalize(() => {
        this.scaleDialog = { ...this.scaleDialog, busy: false };
        this.cdr.markForCheck();
      })
    ).subscribe({
      next: () => {
        this.scaleDialog = { ...this.scaleDialog, visible: false };
        this.notifications.success('Scaled', `${KIND_LABELS[kind] ?? kind} ${name} → ${replicas} replicas`);
        this.changed.emit();
      },
      error: error => this.notifications.error('Scale failed', actionError(error))
    });
  }

  restart(node: TopologyNode): void {
    const namespace = this.namespace;
    if (!namespace || !this.canRestart(node)) {
      return;
    }
    this.nodeOverlay?.hide();
    const label = `${KIND_LABELS[node.kind] ?? node.kind} ${node.name}`;
    this.confirmation.confirm({
      header: 'Rollout restart',
      message: `Restart ${label} in ${namespace}? Its pods are replaced one by one.`,
      icon: 'pi pi-refresh',
      acceptLabel: 'Restart',
      rejectLabel: 'Cancel',
      accept: () => this.kubeExplorerService.restart(namespace, node.kind, node.name).subscribe({
        next: () => {
          this.notifications.success('Restarting', label);
          this.changed.emit();
        },
        error: error => this.notifications.error('Restart failed', actionError(error))
      })
    });
  }

  deleteNode(node: TopologyNode): void {
    const target = this.manifestTarget(node);
    if (!target || !this.canDelete(node)) {
      return;
    }
    this.confirmDelete(target.kind, target.name);
  }

  deletePod(pod: PodSummary): void {
    this.confirmDelete('pod', pod.name);
  }

  private confirmDelete(kind: string, name: string): void {
    const namespace = this.namespace;
    if (!namespace) {
      return;
    }
    this.nodeOverlay?.hide();
    const label = `${KIND_LABELS[kind] ?? kind} ${name}`;
    this.confirmation.confirm({
      header: kind === 'pod' ? 'Kill pod' : 'Delete',
      message: kind === 'pod'
        ? `Delete pod ${name} in ${namespace}? If a controller owns it, a new pod replaces it.`
        : `Delete ${label} in ${namespace}? This cannot be undone.`,
      icon: 'pi pi-exclamation-triangle',
      acceptLabel: kind === 'pod' ? 'Kill' : 'Delete',
      rejectLabel: 'Cancel',
      acceptButtonStyleClass: 'p-button-danger',
      accept: () => this.kubeExplorerService.deleteObject(namespace, kind, name).subscribe({
        next: () => {
          this.notifications.success('Deleted', label);
          this.changed.emit();
        },
        error: error => this.notifications.error('Delete failed', actionError(error))
      })
    });
  }

  /** Opens a shell in a pod behind the block (the given one, else a running one); a container block preselects its container. */
  openShell(node: TopologyNode, pod?: PodSummary): void {
    const chosen = pod ?? this.overlayPods.find(p => p.status === 'Running') ?? this.overlayPods[0];
    if (!chosen) {
      return;
    }
    this.nodeOverlay?.hide();
    const containers = chosen.containers ?? [];
    const preferred = node.kind === 'container' && containers.includes(node.name) ? node.name : containers[0] ?? null;
    this.shell = { visible: true, pod: chosen.name, container: preferred, containers };
  }

  /** k9s-style keys on the selected block (only while its panel is open and no dialog is). */
  @HostListener('document:keydown', ['$event'])
  onShortcut(event: KeyboardEvent): void {
    const node = this.selectedNode;
    const target = event.target as HTMLElement | null;
    if (!node || !this.nodeOverlay?.overlayVisible || this.manifest.visible || this.logs.visible
      || this.shell.visible || this.scaleDialog.visible || event.altKey || event.metaKey
      || (target && ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName))) {
      return;
    }
    const key = event.key.toLowerCase();
    let handled = true;
    if (event.ctrlKey) {
      if (key === 'd' && this.canDelete(node)) {
        this.deleteNode(node);
      } else {
        handled = false;
      }
    } else if (key === 'y' && this.manifestTarget(node)) {
      this.showManifest(node);
    } else if (key === 'd' && this.manifestTarget(node)) {
      this.showDescribe(node);
    } else if (key === 'l' && this.canListPods(node) && this.overlayPods.length) {
      this.showLogs(node);
    } else if (key === 's' && this.canScale(node)) {
      this.openScale(node);
    } else if (key === 's' && this.canShell(node) && this.overlayPods.length) {
      this.openShell(node);
    } else if (key === 'r' && this.canRestart(node)) {
      this.restart(node);
    } else {
      handled = false;
    }
    if (handled) {
      event.preventDefault();
    }
  }

  canListPods(node: TopologyNode): boolean {
    return node.hasPods || node.kind === 'container' && !!node.owner && parseNodeId(node.owner).kind !== 'cronjob';
  }

  /** Activity indicator: the object is changing right now (rollout, pods starting or terminating, job running). */
  isActive(node: TopologyNode): boolean {
    return node.active;
  }

  private loadOverlayPods(node: DiagramNode): void {
    this.podsSubscription?.unsubscribe();
    this.overlayPods = [];
    this.overlayPodsError = null;
    if (!this.namespace || !this.canListPods(node)) {
      this.overlayPodsLoading = false;
      return;
    }
    const target = node.kind === 'container' && node.owner ? parseNodeId(node.owner) : parseNodeId(node.id);
    this.overlayPodsLoading = true;
    this.podsSubscription = this.kubeExplorerService.getWorkloadPods(this.namespace, target.kind, target.name).pipe(
      finalize(() => {
        this.overlayPodsLoading = false;
        this.cdr.markForCheck();
      })
    ).subscribe({
      next: pods => this.overlayPods = pods,
      error: error => this.overlayPodsError = error?.error?.message || $localize`:@@diagram.unableToLoadPods:Unable to load pods for this workload.`
    });
  }

  // ------------------------------------------------------------------ geometry

  getNodeOuterSize(_node?: DiagramNode): { width: number; height: number } {
    const size = this.nodeContentSize + this.nodeBorderWidth * 2;
    return { width: size, height: size };
  }

  private getNodeCenter(node: DiagramNode): Point {
    const size = this.getNodeOuterSize(node);
    return { x: node.x + size.width / 2, y: node.y + size.height / 2 };
  }

  private getConnectionPoints(node: DiagramNode): ConnectionPoint[] {
    const { width, height } = this.getNodeOuterSize(node);
    return [
      { side: 'top', x: node.x + width / 2, y: node.y },
      { side: 'right', x: node.x + width, y: node.y + height / 2 },
      { side: 'bottom', x: node.x + width / 2, y: node.y + height },
      { side: 'left', x: node.x, y: node.y + height / 2 }
    ];
  }

  private getNearestConnectionPointTowardsTarget(node: DiagramNode, targetNode: DiagramNode): ConnectionPoint {
    const targetCenter = this.getNodeCenter(targetNode);
    return this.getConnectionPoints(node).reduce((best, point) =>
      Math.hypot(point.x - targetCenter.x, point.y - targetCenter.y) < Math.hypot(best.x - targetCenter.x, best.y - targetCenter.y)
        ? point
        : best);
  }

  private updateLinkGeometry(): void {
    const byId = new Map(this.nodes.map(node => [node.id, node]));
    this.links.forEach(link => {
      const from = byId.get(link.from);
      const to = byId.get(link.to);
      if (!from || !to) {
        return;
      }
      const start = this.getNearestConnectionPointTowardsTarget(from, to);
      const end = this.getNearestConnectionPointTowardsTarget(to, from);
      link.x1 = start.x;
      link.y1 = start.y;
      link.x2 = end.x;
      link.y2 = end.y;
    });
  }

  private updateSurfaceSize(): void {
    const canvas = this.diagramCanvas?.nativeElement;
    let maxX = 0;
    let maxY = 0;
    this.nodes.forEach(node => {
      const size = this.getNodeOuterSize(node);
      maxX = Math.max(maxX, node.x + size.width);
      maxY = Math.max(maxY, node.y + size.height);
    });
    this.surfaceWidth = Math.max(canvas?.clientWidth || 0, maxX + this.surfacePadding, 400);
    this.surfaceHeight = Math.max(canvas?.clientHeight || 0, maxY + this.surfacePadding, 300);
    this.updateViewportRect();
  }

  // ------------------------------------------------------------------ dragging, panning, zoom

  private initializeDrag(): void {
    interact('.diagram-node').unset();
    interact('.diagram-node').draggable({
      listeners: {
        move: event => this.onNodeDragMove(event),
        end: event => this.zone.run(() => this.onNodeDragEnd(event))
      },
      inertia: false
    }).styleCursor(false);
  }

  private onNodeDragMove(event: any): void {
    const nodeId = (event.target as HTMLElement)?.getAttribute('data-node-id');
    const node = nodeId ? this.nodes.find(n => n.id === nodeId) : undefined;
    if (!node) {
      return;
    }
    if (this.spaceHeld || this.isPanning) {
      return;
    }
    const scale = this.viewportState.scale || 1;
    this.autoFit = false;
    node.x += event.dx / scale;
    node.y += event.dy / scale;
    this.zone.run(() => this.updateLinkGeometry());
  }

  private onNodeDragEnd(event: any): void {
    const nodeId = (event.target as HTMLElement)?.getAttribute('data-node-id');
    const node = nodeId ? this.nodes.find(n => n.id === nodeId) : undefined;
    if (!node) {
      return;
    }
    this.suppressClick = true;
    setTimeout(() => this.suppressClick = false, 50);
    this.positions.set(node.id, { x: Math.round(node.x), y: Math.round(node.y) });
    this.draggedIds.add(node.id);
    this.persistPositions();
    this.updateSurfaceSize();
  }

  /**
   * Figma-style navigation: wheel / two-finger scroll pans (Shift: horizontal), Ctrl/Cmd + wheel and
   * trackpad pinch zoom at the cursor, Space + drag or middle-button drag pans from anywhere,
   * dragging the empty canvas pans too. Keys: Shift+1 fit, Shift+0 100%, Ctrl/Cmd +/- zoom.
   */
  private initializePanAndZoom(): void {
    const viewportEl = this.diagramCanvas.nativeElement;
    const onPointerDown = (event: PointerEvent) => {
      const target = event.target as HTMLElement | null;
      if (!target || target.closest('.diagram-toolbar, .diagram-legend, .diagram-legend-toggle, .diagram-minimap, .minimap-toggle')) {
        return;
      }
      const panAnywhere = event.button === 1 || (event.button === 0 && this.spaceHeld);
      const panCanvas = event.button === 0 && !target.closest('.diagram-node');
      if (!panAnywhere && !panCanvas) {
        return;
      }
      if (panAnywhere) {
        event.preventDefault();
        event.stopPropagation();
      }
      this.isPanning = true;
      this.panStart = { x: event.clientX, y: event.clientY, offsetX: this.viewportState.offsetX, offsetY: this.viewportState.offsetY };
      viewportEl.classList.add('pan-active');
      viewportEl.setPointerCapture(event.pointerId);
    };
    const onPointerMove = (event: PointerEvent) => {
      if (!this.isPanning) {
        return;
      }
      if (Math.hypot(event.clientX - this.panStart.x, event.clientY - this.panStart.y) > 3) {
        this.autoFit = false;
      }
      this.viewportState.offsetX = this.panStart.offsetX + (event.clientX - this.panStart.x);
      this.viewportState.offsetY = this.panStart.offsetY + (event.clientY - this.panStart.y);
      this.applyViewportTransform();
      this.zone.run(() => this.updateViewportRect());
    };
    const onPointerUp = (event: PointerEvent) => {
      const moved = Math.hypot(event.clientX - this.panStart.x, event.clientY - this.panStart.y) > 3;
      if (this.isPanning && moved) {
        this.suppressClick = true;
        setTimeout(() => this.suppressClick = false, 50);
      }
      this.isPanning = false;
      viewportEl.classList.remove('pan-active');
      if (viewportEl.hasPointerCapture(event.pointerId)) {
        viewportEl.releasePointerCapture(event.pointerId);
      }
    };
    const onWheel = (event: WheelEvent) => {
      const overPanel = !!(event.target as HTMLElement | null)?.closest('.diagram-legend, .diagram-minimap');
      if (overPanel && !event.ctrlKey && !event.metaKey) {
        return; // plain wheel scrolls the legend
      }
      // Ctrl/Cmd + wheel always zooms the diagram, never the browser page
      event.preventDefault();
      const unit = event.deltaMode === 1 ? 16 : event.deltaMode === 2 ? viewportEl.clientHeight : 1;
      if (event.ctrlKey || event.metaKey) {
        // Ctrl/Cmd + wheel, and trackpad pinch (reported as ctrl + wheel): zoom at the cursor.
        // A mouse-wheel notch is ~100-120 px: clamp it so one notch is ~22%, while the small deltas
        // of a pinch keep zooming smoothly.
        const delta = Math.max(-50, Math.min(50, event.deltaY * unit));
        const factor = Math.exp(-delta * 0.004);
        this.zone.run(() => this.zoomAt(event.clientX, event.clientY, factor));
        return;
      }
      // Wheel / two-finger scroll: pan; Shift turns a vertical wheel into horizontal panning
      const dx = (event.shiftKey && !event.deltaX ? event.deltaY : event.deltaX) * unit;
      const dy = (event.shiftKey && !event.deltaX ? 0 : event.deltaY) * unit;
      this.autoFit = false;
      this.viewportState.offsetX -= dx;
      this.viewportState.offsetY -= dy;
      this.applyViewportTransform();
      this.zone.run(() => this.updateViewportRect());
    };
    const isTyping = (event: KeyboardEvent) =>
      !!(event.target as HTMLElement | null)?.closest('input, textarea, select, [contenteditable="true"]');
    const onKeyDown = (event: KeyboardEvent) => {
      if (isTyping(event)) {
        return;
      }
      if (event.code === 'Space') {
        event.preventDefault();
        if (!this.spaceHeld) {
          this.spaceHeld = true;
          viewportEl.classList.add('space-pan');
        }
      } else if (event.shiftKey && event.code === 'Digit1') {
        this.zone.run(() => this.refit());
      } else if (event.shiftKey && event.code === 'Digit0') {
        this.zone.run(() => this.zoomAtCenter(1 / this.viewportState.scale));
      } else if ((event.ctrlKey || event.metaKey) && (event.key === '+' || event.key === '=')) {
        event.preventDefault();
        this.zone.run(() => this.zoomIn());
      } else if ((event.ctrlKey || event.metaKey) && event.key === '-') {
        event.preventDefault();
        this.zone.run(() => this.zoomOut());
      }
    };
    const onKeyUp = (event: KeyboardEvent) => {
      if (event.code === 'Space') {
        this.spaceHeld = false;
        viewportEl.classList.remove('space-pan');
      }
    };
    const onBlur = () => {
      this.spaceHeld = false;
      viewportEl.classList.remove('space-pan');
    };
    // The browser's middle-click autoscroll would fight the pan
    const onMouseDown = (event: MouseEvent) => {
      if (event.button === 1) {
        event.preventDefault();
      }
    };
    viewportEl.addEventListener('pointerdown', onPointerDown);
    viewportEl.addEventListener('pointermove', onPointerMove);
    viewportEl.addEventListener('pointerup', onPointerUp);
    viewportEl.addEventListener('pointercancel', onPointerUp);
    viewportEl.addEventListener('wheel', onWheel, { passive: false });
    viewportEl.addEventListener('mousedown', onMouseDown);
    window.addEventListener('keydown', onKeyDown);
    window.addEventListener('keyup', onKeyUp);
    window.addEventListener('blur', onBlur);
    this.listeners.push(
      () => viewportEl.removeEventListener('mousedown', onMouseDown),
      () => window.removeEventListener('keydown', onKeyDown),
      () => window.removeEventListener('keyup', onKeyUp),
      () => window.removeEventListener('blur', onBlur),
      () => viewportEl.removeEventListener('pointerdown', onPointerDown),
      () => viewportEl.removeEventListener('pointermove', onPointerMove),
      () => viewportEl.removeEventListener('pointerup', onPointerUp),
      () => viewportEl.removeEventListener('pointercancel', onPointerUp),
      () => viewportEl.removeEventListener('wheel', onWheel)
    );
  }

  onCanvasClick(): void {
    if (this.suppressClick) {
      this.suppressClick = false;
      return;
    }
    this.clearSelection();
  }

  zoomIn(): void {
    this.zoomAtCenter(1.2);
  }

  zoomOut(): void {
    this.zoomAtCenter(1 / 1.2);
  }

  private zoomAtCenter(factor: number): void {
    const rect = this.diagramCanvas.nativeElement.getBoundingClientRect();
    this.zoomAt(rect.left + rect.width / 2, rect.top + rect.height / 2, factor);
  }

  private zoomAt(clientX: number, clientY: number, factor: number): void {
    this.autoFit = false;
    const rect = this.diagramCanvas.nativeElement.getBoundingClientRect();
    const oldScale = this.viewportState.scale;
    const newScale = Math.min(2.5, Math.max(0.15, oldScale * factor));
    const px = clientX - rect.left;
    const py = clientY - rect.top;
    this.viewportState.offsetX = px - (px - this.viewportState.offsetX) * (newScale / oldScale);
    this.viewportState.offsetY = py - (py - this.viewportState.offsetY) * (newScale / oldScale);
    this.viewportState.scale = newScale;
    this.applyViewportTransform();
    this.updateViewportRect();
  }

  fitToView(): void {
    const canvas = this.diagramCanvas?.nativeElement;
    if (!canvas || !this.nodes.length || !canvas.clientWidth || !canvas.clientHeight) {
      return;
    }
    const size = this.getNodeOuterSize();
    const minX = Math.min(...this.nodes.map(n => n.x));
    const minY = Math.min(...this.nodes.map(n => n.y));
    const maxX = Math.max(...this.nodes.map(n => n.x + size.width));
    const maxY = Math.max(...this.nodes.map(n => n.y + size.height));
    const margin = 40;
    const scale = Math.min(1.2, Math.max(0.15, Math.min(
      (canvas.clientWidth - margin * 2) / Math.max(1, maxX - minX),
      (canvas.clientHeight - margin * 2) / Math.max(1, maxY - minY))));
    this.viewportState.scale = scale;
    this.viewportState.offsetX = (canvas.clientWidth - (maxX - minX) * scale) / 2 - minX * scale;
    this.viewportState.offsetY = Math.max(margin, (canvas.clientHeight - (maxY - minY) * scale) / 2) - minY * scale;
    this.applyViewportTransform();
    this.updateViewportRect();
    this.cdr.markForCheck();
  }

  refit(): void {
    this.autoFit = true;
    this.fitToView();
  }

  get zoomPercent(): number {
    return Math.round(this.viewportState.scale * 100);
  }

  @HostListener('window:resize')
  onWindowResize(): void {
    this.updateSurfaceSize();
  }

  // ------------------------------------------------------------------ minimap

  toggleMinimap(): void {
    this.minimapVisible = !this.minimapVisible;
    this.persistFlag(this.minimapPreferenceKey, this.minimapVisible);
  }

  onMinimapClick(event: MouseEvent): void {
    event.stopPropagation();
    this.panDiagramToMinimapEvent(event);
  }

  onMinimapMouseDown(event: MouseEvent): void {
    event.preventDefault();
    event.stopPropagation();
    this.isDraggingMinimap = true;
    this.panDiagramToMinimapEvent(event);
  }

  @HostListener('document:mousemove', ['$event'])
  onDocumentMouseMove(event: MouseEvent): void {
    if (this.isDraggingMinimap) {
      this.panDiagramToMinimapEvent(event);
    }
  }

  @HostListener('document:mouseup')
  onDocumentMouseUp(): void {
    this.isDraggingMinimap = false;
  }

  getMinimapLinkEndpoints(link: DiagramLinkView): { x1: number; y1: number; x2: number; y2: number } {
    return { x1: link.x1, y1: link.y1, x2: link.x2, y2: link.y2 };
  }

  private panDiagramToMinimapEvent(event: MouseEvent): void {
    const svgEl = this.minimapSvg?.nativeElement;
    if (!svgEl) {
      return;
    }
    const rect = svgEl.getBoundingClientRect();
    const scale = Math.min(rect.width / this.surfaceWidth, rect.height / this.surfaceHeight);
    if (scale <= 0) {
      return;
    }
    const offsetX = (rect.width - this.surfaceWidth * scale) / 2;
    const offsetY = (rect.height - this.surfaceHeight * scale) / 2;
    const canvas = this.diagramCanvas.nativeElement;
    const targetX = (event.clientX - rect.left - offsetX) / scale;
    const targetY = (event.clientY - rect.top - offsetY) / scale;
    this.viewportState.offsetX = canvas.clientWidth / 2 - targetX * this.viewportState.scale;
    this.viewportState.offsetY = canvas.clientHeight / 2 - targetY * this.viewportState.scale;
    this.applyViewportTransform();
    this.updateViewportRect();
  }

  private updateViewportRect(): void {
    const canvas = this.diagramCanvas?.nativeElement;
    if (!canvas) {
      return;
    }
    const scale = this.viewportState.scale || 1;
    this.viewportRect = {
      // "0 - x" instead of "-x": -0 would be seen as a changed binding.
      x: 0 - this.viewportState.offsetX / scale,
      y: 0 - this.viewportState.offsetY / scale,
      width: canvas.clientWidth / scale,
      height: canvas.clientHeight / scale
    };
    this.updateGridBackground();
  }

  private applyViewportTransform(): void {
    const { offsetX, offsetY, scale } = this.viewportState;
    this.viewportTransform = `translate(${offsetX}px, ${offsetY}px) scale(${scale})`;
    if (this.diagramSurface?.nativeElement) {
      this.diagramSurface.nativeElement.style.transform = this.viewportTransform;
    }
    this.updateGridBackground();
  }

  private updateGridBackground(): void {
    if (!this.diagramGrid) {
      return;
    }
    const size = 20 * (this.viewportState.scale || 1);
    const gridEl = this.diagramGrid.nativeElement;
    gridEl.style.backgroundSize = `${size}px ${size}px`;
    gridEl.style.backgroundPosition = `${this.viewportState.offsetX % size}px ${this.viewportState.offsetY % size}px`;
  }

  // ------------------------------------------------------------------ persistence

  private positionsKey(namespace: string): string {
    return `izykube:layout:${namespace}`;
  }

  private restorePositions(namespace: string): Map<string, Point> {
    try {
      const raw = localStorage.getItem(this.positionsKey(namespace));
      const parsed = raw ? JSON.parse(raw) as Record<string, Point> : {};
      return new Map(Object.entries(parsed).filter(([, point]) => Number.isFinite(point?.x) && Number.isFinite(point?.y)));
    } catch {
      return new Map();
    }
  }

  private persistPositions(): void {
    if (!this.namespace) {
      return;
    }
    try {
      if (this.positions.size) {
        localStorage.setItem(this.positionsKey(this.namespace), JSON.stringify(Object.fromEntries(this.positions)));
      } else {
        localStorage.removeItem(this.positionsKey(this.namespace));
      }
    } catch {
      // Storage may be unavailable (private mode): positions simply are not remembered.
    }
  }

  private restoreFlag(key: string, fallback: boolean): boolean {
    try {
      const stored = localStorage.getItem(key);
      return stored === null ? fallback : stored === '1';
    } catch {
      return fallback;
    }
  }

  private persistFlag(key: string, value: boolean): void {
    try {
      localStorage.setItem(key, value ? '1' : '0');
    } catch {
      // Ignore storage errors
    }
  }
}
