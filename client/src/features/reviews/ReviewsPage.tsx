import { ChevronDown, ChevronRight, ExternalLink, GitPullRequest, Network } from 'lucide-react';
import { useState } from 'react';
import { useRepositories, useReview, useReviews, type ReviewFilters } from '../../api/queries';
import type { ReviewComment, ReviewSummary, RiskLevel } from '../../api/types';
import { CategoryTag, RiskBadge, SeverityBadge, StatusBadge } from '../../components/Badges';
import { Card, EmptyState, ErrorBanner, Spinner } from '../../components/Feedback';
import { PageHeader } from '../../components/Layout';
import { formatDate, formatDuration, shortSha } from '../../format';
import { navigate, routeHref } from '../../router';

const RISKS: RiskLevel[] = ['LOW', 'MEDIUM', 'HIGH', 'CRITICAL'];

export function ReviewsPage({ expandedId }: { expandedId?: string }) {
  const [filters, setFilters] = useState<ReviewFilters>({ repositoryId: '', risk: '', from: '', page: 0 });
  const repositories = useRepositories();
  const reviews = useReviews({
    ...filters,
    from: filters.from ? new Date(`${filters.from}T00:00:00`).toISOString() : '',
  });
  const update = (patch: Partial<ReviewFilters>) => setFilters((f) => ({ ...f, ...patch, page: 0 }));

  return (
    <>
      <PageHeader title="PR Reviews" description="Every AI review, with risk, findings and the graph context it used." />
      <Card className="mb-4 flex flex-wrap gap-3 p-3">
        <select
          aria-label="Repository"
          value={filters.repositoryId}
          onChange={(e) => update({ repositoryId: e.target.value })}
          className="rounded-lg border border-slate-300 px-2 py-1.5 text-sm"
        >
          <option value="">All repositories</option>
          {repositories.data?.map((r) => (
            <option key={r.id} value={r.id}>
              {r.owner}/{r.name}
            </option>
          ))}
        </select>
        <select
          aria-label="Risk"
          value={filters.risk}
          onChange={(e) => update({ risk: e.target.value as RiskLevel | '' })}
          className="rounded-lg border border-slate-300 px-2 py-1.5 text-sm"
        >
          <option value="">Any risk</option>
          {RISKS.map((r) => (
            <option key={r} value={r}>
              {r}
            </option>
          ))}
        </select>
        <label className="flex items-center gap-2 text-sm text-slate-600">
          Since
          <input
            type="date"
            value={filters.from}
            onChange={(e) => update({ from: e.target.value })}
            className="rounded-lg border border-slate-300 px-2 py-1 text-sm"
          />
        </label>
      </Card>

      {reviews.isPending && <Spinner />}
      {reviews.isError && <ErrorBanner error={reviews.error} />}
      {reviews.data?.items.length === 0 && (
        <EmptyState icon={<GitPullRequest className="size-8" />} title="No reviews match">
          Reviews appear here when GitHub sends a pull_request webhook, or when one is triggered through
          POST /api/internal/reviews.
        </EmptyState>
      )}
      <div className="space-y-3">
        {reviews.data?.items.map((review) => (
          <ReviewRow
            key={review.id}
            review={review}
            expanded={review.id === expandedId}
            onToggle={() => navigate({ page: 'reviews', reviewId: review.id === expandedId ? undefined : review.id })}
          />
        ))}
      </div>
      {reviews.data && reviews.data.totalPages > 1 && (
        <div className="mt-4 flex items-center justify-center gap-3 text-sm">
          <button
            disabled={filters.page === 0}
            onClick={() => setFilters((f) => ({ ...f, page: f.page - 1 }))}
            className="rounded-md border border-slate-300 px-3 py-1 disabled:opacity-40"
          >
            Previous
          </button>
          <span className="text-slate-500">
            Page {filters.page + 1} of {reviews.data.totalPages}
          </span>
          <button
            disabled={filters.page + 1 >= reviews.data.totalPages}
            onClick={() => setFilters((f) => ({ ...f, page: f.page + 1 }))}
            className="rounded-md border border-slate-300 px-3 py-1 disabled:opacity-40"
          >
            Next
          </button>
        </div>
      )}
    </>
  );
}

function ReviewRow({ review, expanded, onToggle }: { review: ReviewSummary; expanded: boolean; onToggle: () => void }) {
  return (
    <Card>
      <button onClick={onToggle} className="flex w-full items-start gap-3 p-4 text-left" aria-expanded={expanded}>
        {expanded ? <ChevronDown className="mt-0.5 size-4 shrink-0" /> : <ChevronRight className="mt-0.5 size-4 shrink-0" />}
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-2">
            <span className="font-semibold">
              {review.repositoryId.replace('~', '/')} #{review.prNumber}
            </span>
            {review.prTitle && <span className="truncate text-slate-600">{review.prTitle}</span>}
          </div>
          <p className="mt-1 text-xs text-slate-500">
            {formatDate(review.createdAt)} · {review.triggerSource.toLowerCase()} · {shortSha(review.headSha)} ·{' '}
            {formatDuration(review.totalMs)}
          </p>
          {review.overallSummary && !expanded && <p className="mt-2 line-clamp-2 text-sm text-slate-700">{review.overallSummary}</p>}
        </div>
        <div className="flex shrink-0 items-center gap-2">
          <RiskBadge risk={review.riskLevel} />
          <StatusBadge status={review.status} />
        </div>
      </button>
      {expanded && <ReviewDetailPanel id={review.id} />}
    </Card>
  );
}

function ReviewDetailPanel({ id }: { id: string }) {
  const detail = useReview(id);
  if (detail.isPending) return <Spinner />;
  if (detail.isError) return <div className="p-4"><ErrorBanner error={detail.error} /></div>;
  const { review, comments } = detail.data;

  return (
    <div className="space-y-4 border-t border-slate-100 p-4">
      {review.errorMessage && <ErrorBanner error={new Error(review.errorMessage)} />}
      {review.overallSummary && <p className="text-sm leading-relaxed text-slate-800">{review.overallSummary}</p>}
      {review.impactedComponents.length > 0 && (
        <div className="flex flex-wrap items-center gap-1.5">
          <span className="text-xs font-medium text-slate-500">Impacted:</span>
          {review.impactedComponents.map((c) => (
            <span key={c} className="rounded-md bg-indigo-50 px-2 py-0.5 font-mono text-xs text-indigo-700">
              {c}
            </span>
          ))}
        </div>
      )}
      <div className="flex flex-wrap gap-4 text-xs text-slate-500">
        <span>Model: {review.modelName ?? '—'}</span>
        <span>LLM attempts: {detail.data.llmAttempts ?? '—'}</span>
        <span>Retrieval: {formatDuration(detail.data.retrievalMs)}</span>
        <span>LLM: {formatDuration(detail.data.llmMs)}</span>
        <span>Changed methods: {review.changedMethodsCount ?? '—'}</span>
        {review.githubReviewUrl && (
          <a href={review.githubReviewUrl} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 text-indigo-600 hover:underline">
            View on GitHub <ExternalLink className="size-3" />
          </a>
        )}
        <a href={routeHref({ page: 'graph', reviewId: review.id })} className="inline-flex items-center gap-1 text-indigo-600 hover:underline">
          <Network className="size-3" /> Dependency graph
        </a>
      </div>
      {comments.length === 0 ? (
        review.status === 'COMPLETED' && <p className="text-sm text-slate-500">No findings.</p>
      ) : (
        <ul className="space-y-2">
          {comments.map((c, i) => (
            <CommentItem key={`${c.filePath}:${c.lineNumber}:${i}`} comment={c} />
          ))}
        </ul>
      )}
    </div>
  );
}

function CommentItem({ comment }: { comment: ReviewComment }) {
  const [open, setOpen] = useState(comment.severity === 'CRITICAL');
  return (
    <li className="rounded-lg border border-slate-200">
      <button onClick={() => setOpen(!open)} className="flex w-full flex-wrap items-center gap-2 px-3 py-2 text-left" aria-expanded={open}>
        <SeverityBadge severity={comment.severity} />
        <CategoryTag category={comment.category} />
        <span className="font-mono text-xs text-slate-600">
          {comment.filePath}:{comment.lineNumber}
        </span>
        {!comment.postedInline && <span className="text-[11px] text-slate-400">(in review body)</span>}
        <span className="w-full text-sm text-slate-800 sm:w-auto sm:flex-1 sm:truncate">{comment.issueDescription}</span>
      </button>
      {open && (
        <div className="space-y-2 border-t border-slate-100 px-3 py-2 text-sm">
          <p className="text-slate-800">{comment.issueDescription}</p>
          {comment.suggestedFix && (
            <div>
              <p className="text-xs font-semibold text-slate-500">Suggested fix</p>
              <pre className="mt-1 overflow-x-auto whitespace-pre-wrap rounded-md bg-slate-900 p-3 font-mono text-xs text-slate-100">
                {comment.suggestedFix}
              </pre>
            </div>
          )}
        </div>
      )}
    </li>
  );
}
