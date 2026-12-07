import { Network } from 'lucide-react';
import { useEffect, useMemo, useRef, useState } from 'react';
import ForceGraph2D from 'react-force-graph-2d';
import { useReviewGraph, useReviews } from '../../api/queries';
import type { ImpactRole, ReviewGraph, RiskLevel } from '../../api/types';
import { RiskBadge } from '../../components/Badges';
import { Card, EmptyState, ErrorBanner, Spinner } from '../../components/Feedback';
import { PageHeader } from '../../components/Layout';
import { navigate } from '../../router';
import { countByRole, nodeRadius, ROLE_STYLE, toForceData, type ForceLink, type ForceNode } from './graphModel';

export function VisualizerPage({ reviewId }: { reviewId?: string }) {
  const reviews = useReviews({ page: 0 });
  const selected = reviewId ?? reviews.data?.items.find((r) => r.status === 'COMPLETED')?.id ?? null;
  const graph = useReviewGraph(selected);
  const review = reviews.data?.items.find((r) => r.id === selected);

  return (
    <>
      <PageHeader
        title="Dependency Graph"
        description="The impacted subgraph captured when a review ran: changed methods, their callers, callees and related types."
        actions={
          <select
            aria-label="Review"
            value={selected ?? ''}
            onChange={(e) => navigate({ page: 'graph', reviewId: e.target.value })}
            className="max-w-xs rounded-lg border border-slate-300 px-2 py-1.5 text-sm"
          >
            {!selected && <option value="">Select a review</option>}
            {reviewId && !review && <option value={reviewId}>Review {reviewId.slice(0, 8)}</option>}
            {reviews.data?.items.map((r) => (
              <option key={r.id} value={r.id}>
                {r.repositoryId.replace('~', '/')} #{r.prNumber} {r.prTitle ? `— ${r.prTitle}` : ''}
              </option>
            ))}
          </select>
        }
      />
      {reviews.isError && <ErrorBanner error={reviews.error} />}
      {!selected && reviews.isSuccess && (
        <EmptyState icon={<Network className="size-8" />} title="No reviews yet">
          The graph of a review appears once a pull request has been reviewed.
        </EmptyState>
      )}
      {selected && graph.isPending && <Spinner label="Loading graph…" />}
      {graph.isError && <ErrorBanner error={graph.error} />}
      {graph.data &&
        (graph.data.nodes.length === 0 ? (
          <EmptyState icon={<Network className="size-8" />} title="Empty subgraph">
            No indexed method overlapped this pull request's changes (new code only, non-Java files, or the
            repository was not indexed when the review ran).
          </EmptyState>
        ) : (
          <GraphView key={selected} data={graph.data} riskLevel={review?.riskLevel ?? null} />
        ))}
    </>
  );
}

function GraphView({ data, riskLevel }: { data: ReviewGraph; riskLevel: RiskLevel | null }) {
  const forceData = useMemo(() => toForceData(data), [data]);
  const counts = useMemo(() => countByRole(data), [data]);
  const [hidden, setHidden] = useState<Set<ImpactRole>>(new Set());
  const [active, setActive] = useState<ForceNode | null>(null);
  const container = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(800);

  useEffect(() => {
    const element = container.current;
    if (!element || typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(([entry]) => entry && setWidth(entry.contentRect.width));
    observer.observe(element);
    return () => observer.disconnect();
  }, []);

  const visible = useMemo(() => {
    const nodes = forceData.nodes.filter((n) => !hidden.has(n.role));
    const ids = new Set(nodes.map((n) => n.id));
    const endpoint = (end: string | ForceNode) => (typeof end === 'string' ? end : end.id);
    return { nodes, links: forceData.links.filter((l) => ids.has(endpoint(l.source)) && ids.has(endpoint(l.target))) };
  }, [forceData, hidden]);

  const toggle = (role: ImpactRole) =>
    setHidden((h) => {
      const next = new Set(h);
      if (next.has(role)) next.delete(role);
      else next.add(role);
      return next;
    });

  return (
    <div className="grid gap-4 xl:grid-cols-[1fr_18rem]">
      <Card className="overflow-hidden">
        <div className="flex flex-wrap items-center gap-2 border-b border-slate-100 px-3 py-2 text-xs">
          {(Object.keys(ROLE_STYLE) as ImpactRole[])
            .filter((role) => counts[role])
            .map((role) => (
              <button
                key={role}
                onClick={() => toggle(role)}
                aria-pressed={!hidden.has(role)}
                className={`inline-flex items-center gap-1.5 rounded-full border px-2 py-0.5 ${hidden.has(role) ? 'opacity-40' : ''}`}
              >
                <span className="size-2.5 rounded-full" style={{ background: ROLE_STYLE[role].color }} />
                {ROLE_STYLE[role].label} ({counts[role]})
              </button>
            ))}
          <span className="ml-auto inline-flex items-center gap-2 text-slate-500">
            <span className="inline-block w-6 border-t-2 border-dashed border-slate-400" /> unresolved call
          </span>
        </div>
        <div ref={container} className="h-[65vh] bg-slate-50" data-testid="graph-canvas">
          <ForceGraph2D<ForceNode, ForceLink>
            graphData={visible}
            width={width}
            height={Math.round(window.innerHeight * 0.65)}
            nodeId="id"
            nodeLabel={(n) => `${n.detail}\n${n.filePath ?? ''}${n.startLine ? `:${n.startLine}` : ''}`}
            nodeColor={(n) => ROLE_STYLE[n.role].color}
            nodeVal={(n) => nodeRadius(n)}
            linkColor={(l) => (l.type === 'CALLS' ? '#94a3b8' : '#cbd5e1')}
            linkLineDash={(l) => (l.resolved === false ? [3, 3] : null)}
            linkDirectionalArrowLength={4}
            linkDirectionalArrowRelPos={1}
            cooldownTicks={120}
            onNodeClick={(n) => setActive(n)}
            nodeCanvasObjectMode={() => 'after'}
            nodeCanvasObject={(node, ctx, scale) => {
              if (scale < 1.4 && node.role !== 'SEED') return;
              ctx.font = `${11 / scale}px sans-serif`;
              ctx.fillStyle = '#0f172a';
              ctx.textAlign = 'center';
              ctx.fillText(node.name, node.x ?? 0, (node.y ?? 0) + nodeRadius(node) + 9 / scale);
            }}
          />
        </div>
        {data.truncated && (
          <p className="border-t border-slate-100 px-3 py-2 text-xs text-amber-700">
            The traversal hit its size limit; more dependents exist than are shown.
          </p>
        )}
      </Card>
      <Card className="p-4 text-sm">
        <div className="mb-3 flex items-center justify-between">
          <span className="font-semibold">Details</span>
          <RiskBadge risk={riskLevel} />
        </div>
        <p className="text-xs text-slate-500">
          {data.nodes.length} nodes · {data.links.length} edges
        </p>
        {active ? (
          <dl className="mt-4 space-y-2 break-words">
            <dt className="text-xs uppercase text-slate-400">Role</dt>
            <dd style={{ color: ROLE_STYLE[active.role].color }} className="font-medium">
              {ROLE_STYLE[active.role].label}
            </dd>
            <dt className="text-xs uppercase text-slate-400">{active.kind.toLowerCase()}</dt>
            <dd className="font-mono text-xs">{active.detail}</dd>
            {active.filePath && (
              <>
                <dt className="text-xs uppercase text-slate-400">Location</dt>
                <dd className="font-mono text-xs">
                  {active.filePath}
                  {active.startLine ? `:${active.startLine}-${active.endLine}` : ''}
                </dd>
              </>
            )}
          </dl>
        ) : (
          <p className="mt-4 text-slate-500">Click a node to see its signature and location. Toggle roles in the legend.</p>
        )}
      </Card>
    </div>
  );
}
