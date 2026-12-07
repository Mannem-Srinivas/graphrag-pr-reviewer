import type { GraphEdge, GraphNode, ImpactRole, ReviewGraph } from '../../api/types';

export const ROLE_STYLE: Record<ImpactRole, { color: string; label: string }> = {
  SEED: { color: '#dc2626', label: 'Changed method' },
  CALLER: { color: '#d97706', label: 'Caller (upstream)' },
  CALLEE: { color: '#2563eb', label: 'Callee (downstream)' },
  DECLARING_TYPE: { color: '#475569', label: 'Declaring type' },
  SUBTYPE: { color: '#7c3aed', label: 'Subtype / implementer' },
  SEED_FILE: { color: '#0f766e', label: 'Changed file' },
  IMPORTER: { color: '#16a34a', label: 'Importing file' },
};

export interface ForceNode extends GraphNode {
  degree: number;
}

export interface ForceLink {
  source: string;
  target: string;
  type: string;
  resolved: boolean | null;
}

/**
 * Copies the API graph into fresh objects for the force layout: the library mutates nodes (x/y) and
 * replaces link endpoints with node objects, which must not leak into the React Query cache.
 */
export function toForceData(graph: ReviewGraph): { nodes: ForceNode[]; links: ForceLink[] } {
  const degree = new Map<string, number>();
  for (const link of graph.links) {
    degree.set(link.source, (degree.get(link.source) ?? 0) + 1);
    degree.set(link.target, (degree.get(link.target) ?? 0) + 1);
  }
  return {
    nodes: graph.nodes.map((n) => ({ ...n, degree: degree.get(n.id) ?? 0 })),
    links: graph.links.map((l: GraphEdge) => ({ source: l.source, target: l.target, type: l.type, resolved: l.resolved })),
  };
}

export function nodeRadius(node: ForceNode): number {
  const base = node.role === 'SEED' ? 7 : node.kind === 'METHOD' ? 4 : 5;
  return base + Math.min(4, node.degree * 0.5);
}

export function countByRole(graph: ReviewGraph): Partial<Record<ImpactRole, number>> {
  const counts: Partial<Record<ImpactRole, number>> = {};
  for (const node of graph.nodes) counts[node.role] = (counts[node.role] ?? 0) + 1;
  return counts;
}
