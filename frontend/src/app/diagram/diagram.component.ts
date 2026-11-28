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
import { OverlayPanel } from 'primeng/overlaypanel';
import { Subscription, finalize } from 'rxjs';
import interact from 'interactjs';
import { IconService } from '../services/icon.service';
import { KubeExplorerService } from '../services/kube-explorer.service';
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

export type DiagramAction =
  | { type: 'restart'; node: TopologyNode }
  | { type: 'yaml'; kind: string; name: string }
  | { type: 'logs'; pod: string; container?: string | null }
  | { type: 'shell'; pod: string; container?: string | null }
  | { type: 'restartPod'; pod: string };

const LINK_TITLES: Record<TopologyLinkType, string> = {
  Expose: 'Expose: Service → workload / Ingress / VirtualService, ConfigMap/Secret → user, workload → volume',
  Use: 'Use: workload uses another Service (DB, API)',
  Container: 'Container: workload runs this container',
  serviceAccountBinding: 'ServiceAccount binding: workload runs as this ServiceAccount',
  appliesTo: 'Applies to: RoleBinding → Role / ServiceAccount, HPA / PDB / NetworkPolicy → workload',
  Owns: 'Owns: controller creates this object (CronJob → Job, custom resource → objects)'
};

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
  @Input() readOnly = true;
  @Input() restarting: ReadonlySet<string> = new Set<string>();
  @Input() filterText = '';
  @Input() filters: DiagramFilters = { containers: true, configuration: true, rbac: true, policies: true };
  @Output() action = new EventEmitter<DiagramAction>();

  @ViewChild('diagramCanvas', { static: true }) diagramCanvas!: ElementRef<HTMLDivElement>;
  @ViewChild('diagramGrid', { static: true }) diagramGrid!: ElementRef<HTMLDivElement>;
  @ViewChild('diagramSurface', { static: true }) diagramSurface!: ElementRef<HTMLDivElement>;
  @ViewChild('nodeOverlay') nodeOverlay?: OverlayPanel;
  @ViewChild('minimapSvg') minimapSvg?: ElementRef<SVGElement>;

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
  readonly linkTitles = LINK_TITLES;
  readonly linkTypes = Object.keys(LINK_TITLES) as TopologyLinkType[];

  overlayPods: PodSummary[] = [];
  overlayPodsLoading = false;
  overlayPodsError: string | null = null;

  private namespace: string | null = null;
  private positions = new Map<string, Point>();
  private draggedIds = new Set<string>();
  private matchIds: Set<string> | null = null;
  private panStart = { x: 0, y: 0, offsetX: 0, offsetY: 0 };
  private isDraggingMinimap = false;
  private suppressClick = false;
  private podsSubscription?: Subscription;
  private readonly minimapPreferenceKey = 'diagram:minimap:visible';
  private readonly listeners: Array<() => void> = [];
  private fitPending = false;
  /** True until the user pans, zooms or drags: the view keeps fitting the diagram when the canvas resizes. */
  private autoFit = true;
  private resizeObserver?: ResizeObserver;

  constructor(
    private iconService: IconService,
    private kubeExplorerService: KubeExplorerService,
    private zone: NgZone,
    private cdr: ChangeDetectorRef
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
    this.matchIds = this.computeMatches();
    this.links = visibleLinks.map(link => ({ ...link, x1: 0, y1: 0, x2: 0, y2: 0 }));
    this.updateLinkGeometry();
    this.updateSurfaceSize();
    if (this.fitPending) {
      this.fitPending = false;
      setTimeout(() => this.fitToView(), 0);
    }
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
    return `${link.type}: ${describe(from.kind, from.name)} → ${describe(to.kind, to.name)}`;
  }

  linkDash(link: TopologyLink): string | null {
    if (link.type === 'Use') {
      return '6 3';
    }
    if (link.type === 'Owns') {
      return '2 4';
    }
    return null;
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

  // ------------------------------------------------------------------ node panel & actions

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

  canListPods(node: TopologyNode): boolean {
    return node.hasPods || node.kind === 'container' && !!node.owner && parseNodeId(node.owner).kind !== 'cronjob';
  }

  canRestart(node: TopologyNode): boolean {
    return !this.readOnly && node.restartable;
  }

  canShowYaml(node: TopologyNode): boolean {
    return !['container', 'cr', 'virtualservice'].includes(node.kind)
      && node.status !== 'missing'
      && !(node.kind === 'role' && node.role === 'ClusterRole');
  }

  canRestartPods(node: TopologyNode): boolean {
    return !this.readOnly && (node.kind !== 'pod' || (node.detail || '').startsWith('controlled by'));
  }

  isRestarting(node: TopologyNode): boolean {
    return this.restarting.has(node.id);
  }

  emitRestart(node: TopologyNode): void {
    this.nodeOverlay?.hide();
    this.action.emit({ type: 'restart', node });
  }

  emitYaml(node: TopologyNode): void {
    this.nodeOverlay?.hide();
    const { kind, name } = parseNodeId(node.id);
    this.action.emit({ type: 'yaml', kind, name });
  }

  emitLogs(pod: PodSummary, node: TopologyNode): void {
    this.nodeOverlay?.hide();
    this.action.emit({ type: 'logs', pod: pod.name, container: node.kind === 'container' ? node.name : null });
  }

  emitShell(pod: PodSummary, node: TopologyNode): void {
    this.nodeOverlay?.hide();
    this.action.emit({ type: 'shell', pod: pod.name, container: node.kind === 'container' ? node.name : null });
  }

  emitRestartPod(pod: PodSummary): void {
    this.nodeOverlay?.hide();
    this.action.emit({ type: 'restartPod', pod: pod.name });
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
    this.podsSubscription = this.kubeExplorerService.getWorkloadPods(target.kind, this.namespace, target.name).pipe(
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

  private initializePanAndZoom(): void {
    const viewportEl = this.diagramCanvas.nativeElement;
    const onPointerDown = (event: PointerEvent) => {
      const target = event.target as HTMLElement | null;
      if (event.button !== 0 || !target || target.closest('.diagram-node, .diagram-minimap, .diagram-toolbar, .diagram-legend, .minimap-toggle')) {
        return;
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
      if ((event.target as HTMLElement | null)?.closest('.diagram-minimap, .diagram-legend')) {
        return;
      }
      event.preventDefault();
      const factor = Math.exp(-event.deltaY * (event.ctrlKey ? 0.01 : 0.0015));
      this.zone.run(() => this.zoomAt(event.clientX, event.clientY, factor));
    };
    viewportEl.addEventListener('pointerdown', onPointerDown);
    viewportEl.addEventListener('pointermove', onPointerMove);
    viewportEl.addEventListener('pointerup', onPointerUp);
    viewportEl.addEventListener('pointercancel', onPointerUp);
    viewportEl.addEventListener('wheel', onWheel, { passive: false });
    this.listeners.push(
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
