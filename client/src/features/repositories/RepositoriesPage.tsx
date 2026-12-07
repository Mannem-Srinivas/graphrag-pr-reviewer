import { ExternalLink, FolderGit2, GitBranch, Play } from 'lucide-react';
import { useState, type FormEvent } from 'react';
import { useIndexRepository, useRepositories } from '../../api/queries';
import type { Repository } from '../../api/types';
import { StatusBadge } from '../../components/Badges';
import { Card, EmptyState, ErrorBanner, Spinner } from '../../components/Feedback';
import { PageHeader } from '../../components/Layout';
import { formatDate, formatNumber, shortSha } from '../../format';

export function RepositoriesPage() {
  const repositories = useRepositories();
  return (
    <>
      <PageHeader
        title="Repositories"
        description="Index a public (or your own) GitHub repository into the code graph and vector index."
      />
      <IndexForm />
      <div className="mt-8 space-y-4">
        {repositories.isPending && <Spinner />}
        {repositories.isError && <ErrorBanner error={repositories.error} />}
        {repositories.data?.length === 0 && (
          <EmptyState icon={<FolderGit2 className="size-8" />} title="No repositories yet">
            Index one above. Small Spring projects take well under a minute; the first run also downloads the
            local embedding model.
          </EmptyState>
        )}
        {repositories.data?.map((repo) => <RepositoryCard key={repo.id} repo={repo} />)}
      </div>
    </>
  );
}

function IndexForm() {
  const [repoUrl, setRepoUrl] = useState('');
  const [branch, setBranch] = useState('');
  const index = useIndexRepository();

  const submit = (event: FormEvent) => {
    event.preventDefault();
    index.mutate(
      { repoUrl: repoUrl.trim(), ...(branch.trim() ? { branch: branch.trim() } : {}) },
      { onSuccess: () => setBranch('') },
    );
  };

  return (
    <Card className="p-4">
      <form onSubmit={submit} className="flex flex-col gap-3 md:flex-row md:items-end">
        <label className="flex flex-1 flex-col gap-1 text-sm">
          <span className="font-medium text-slate-700">Repository</span>
          <input
            required
            value={repoUrl}
            onChange={(e) => setRepoUrl(e.target.value)}
            placeholder="https://github.com/owner/name or owner/name"
            className="rounded-lg border border-slate-300 px-3 py-2 outline-none focus:border-indigo-500 focus:ring-2 focus:ring-indigo-100"
          />
        </label>
        <label className="flex flex-col gap-1 text-sm md:w-48">
          <span className="font-medium text-slate-700">Branch (optional)</span>
          <input
            value={branch}
            onChange={(e) => setBranch(e.target.value)}
            placeholder="default branch"
            className="rounded-lg border border-slate-300 px-3 py-2 outline-none focus:border-indigo-500 focus:ring-2 focus:ring-indigo-100"
          />
        </label>
        <button
          type="submit"
          disabled={index.isPending || !repoUrl.trim()}
          className="inline-flex items-center justify-center gap-2 rounded-lg bg-indigo-600 px-4 py-2 text-sm font-semibold text-white hover:bg-indigo-500 disabled:opacity-50"
        >
          <Play className="size-4" /> {index.isPending ? 'Starting…' : 'Index'}
        </button>
      </form>
      {index.isError && (
        <div className="mt-3">
          <ErrorBanner error={index.error} />
        </div>
      )}
      {index.isSuccess && (
        <p className="mt-3 text-sm text-emerald-700">Indexing job queued for {index.data.repositoryId}.</p>
      )}
    </Card>
  );
}

function Stat({ label, value }: { label: string; value: string }) {
  return (
    <div>
      <p className="text-xs uppercase tracking-wide text-slate-400">{label}</p>
      <p className="font-mono text-lg font-semibold text-slate-800">{value}</p>
    </div>
  );
}

export function RepositoryCard({ repo }: { repo: Repository }) {
  const job = repo.latestJob;
  return (
    <Card className="p-5">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <a href={repo.url} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1.5 font-semibold hover:text-indigo-600">
            {repo.owner}/{repo.name} <ExternalLink className="size-3.5" />
          </a>
          <p className="mt-1 flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-slate-500">
            <span className="inline-flex items-center gap-1">
              <GitBranch className="size-3" /> {job?.branch ?? repo.defaultBranch ?? '—'} @ {shortSha(repo.lastCommitSha)}
            </span>
            <span>Last indexed {formatDate(repo.lastIndexedAt)}</span>
            <span className="font-mono">{repo.id}</span>
          </p>
        </div>
        {job && <StatusBadge status={job.status} />}
      </div>

      <div className="mt-4 grid grid-cols-2 gap-4 sm:grid-cols-5">
        <Stat label="Files" value={formatNumber(repo.graph.files)} />
        <Stat label="Classes" value={formatNumber(repo.graph.classes)} />
        <Stat label="Methods" value={formatNumber(repo.graph.methods)} />
        <Stat label="Call edges" value={formatNumber(repo.graph.callEdges)} />
        <Stat label="Resolved" value={`${repo.graph.resolvedPercent.toFixed(1)}%`} />
      </div>

      {job && (job.status === 'RUNNING' || job.status === 'PENDING') && (
        <p className="mt-4 text-sm text-indigo-700">
          Indexing… {job.counts.filesParsed > 0 ? `${job.counts.filesParsed} files parsed so far.` : 'downloading and parsing.'}
        </p>
      )}
      {job?.status === 'SUCCEEDED' && (
        <p className="mt-4 text-xs text-slate-500">
          Last job: {job.counts.filesParsed} files parsed, {job.counts.filesSkipped} skipped,{' '}
          {job.counts.methodsEmbedded} methods (re-)embedded.
        </p>
      )}
      {job?.status === 'FAILED' && job.errorMessage && (
        <div className="mt-4">
          <ErrorBanner error={new Error(job.errorMessage)} />
        </div>
      )}
    </Card>
  );
}
