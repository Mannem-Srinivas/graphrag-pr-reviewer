import type { JobStatus, ReviewStatus, RiskLevel, Severity } from '../api/types';

const base = 'inline-flex items-center rounded-full px-2 py-0.5 text-xs font-semibold ring-1 ring-inset';

const riskStyles: Record<RiskLevel, string> = {
  LOW: 'bg-emerald-50 text-emerald-700 ring-emerald-600/20',
  MEDIUM: 'bg-amber-50 text-amber-800 ring-amber-600/20',
  HIGH: 'bg-orange-50 text-orange-700 ring-orange-600/20',
  CRITICAL: 'bg-red-50 text-red-700 ring-red-600/20',
};

const severityStyles: Record<Severity, string> = {
  CRITICAL: 'bg-red-50 text-red-700 ring-red-600/20',
  WARNING: 'bg-amber-50 text-amber-800 ring-amber-600/20',
  INFO: 'bg-sky-50 text-sky-700 ring-sky-600/20',
};

const statusStyles: Record<JobStatus | ReviewStatus, string> = {
  PENDING: 'bg-slate-100 text-slate-600 ring-slate-500/20',
  RUNNING: 'bg-indigo-50 text-indigo-700 ring-indigo-600/20',
  SUCCEEDED: 'bg-emerald-50 text-emerald-700 ring-emerald-600/20',
  COMPLETED: 'bg-emerald-50 text-emerald-700 ring-emerald-600/20',
  FAILED: 'bg-red-50 text-red-700 ring-red-600/20',
};

export function RiskBadge({ risk }: { risk: RiskLevel | null }) {
  if (!risk) return <span className={`${base} bg-slate-50 text-slate-400 ring-slate-300`}>n/a</span>;
  return <span className={`${base} ${riskStyles[risk]}`}>{risk}</span>;
}

export function SeverityBadge({ severity }: { severity: Severity }) {
  return <span className={`${base} ${severityStyles[severity]}`}>{severity}</span>;
}

export function StatusBadge({ status }: { status: JobStatus | ReviewStatus }) {
  const live = status === 'RUNNING' || status === 'PENDING';
  return (
    <span className={`${base} ${statusStyles[status]} gap-1`}>
      {live && <span className="size-1.5 animate-pulse rounded-full bg-current" />}
      {status}
    </span>
  );
}

export function CategoryTag({ category }: { category: string }) {
  return (
    <span className="rounded bg-slate-100 px-1.5 py-0.5 font-mono text-[11px] text-slate-600">
      {category.replaceAll('_', ' ').toLowerCase()}
    </span>
  );
}
