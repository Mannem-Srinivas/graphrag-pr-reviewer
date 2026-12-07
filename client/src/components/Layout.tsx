import { FolderGit2, GitPullRequest, MessagesSquare, Network } from 'lucide-react';
import type { ReactNode } from 'react';
import { routeHref, type Route } from '../router';

const items: { page: Route['page']; label: string; icon: ReactNode }[] = [
  { page: 'repositories', label: 'Repositories', icon: <FolderGit2 className="size-4" /> },
  { page: 'reviews', label: 'PR Reviews', icon: <GitPullRequest className="size-4" /> },
  { page: 'chat', label: 'Codebase Chat', icon: <MessagesSquare className="size-4" /> },
  { page: 'graph', label: 'Dependency Graph', icon: <Network className="size-4" /> },
];

export function Layout({ route, children }: { route: Route; children: ReactNode }) {
  return (
    <div className="flex min-h-screen">
      <aside className="hidden w-60 shrink-0 flex-col border-r border-slate-200 bg-white md:flex">
        <div className="flex items-center gap-2 px-5 py-5">
          <img src="/favicon.svg" alt="" className="size-7" />
          <div>
            <p className="text-sm font-semibold leading-tight">GraphRAG</p>
            <p className="text-xs text-slate-500">PR Reviewer</p>
          </div>
        </div>
        <nav className="flex flex-col gap-1 px-3" aria-label="Main">
          {items.map((item) => (
            <a
              key={item.page}
              href={routeHref({ page: item.page } as Route)}
              aria-current={route.page === item.page ? 'page' : undefined}
              className={`flex items-center gap-2 rounded-lg px-3 py-2 text-sm font-medium ${
                route.page === item.page ? 'bg-indigo-50 text-indigo-700' : 'text-slate-600 hover:bg-slate-100'
              }`}
            >
              {item.icon}
              {item.label}
            </a>
          ))}
        </nav>
        <p className="mt-auto px-5 py-4 text-xs text-slate-400">Comment-only reviews · Gemini free tier</p>
      </aside>
      <div className="flex min-w-0 flex-1 flex-col">
        <nav className="flex gap-1 overflow-x-auto border-b border-slate-200 bg-white px-3 py-2 md:hidden" aria-label="Main">
          {items.map((item) => (
            <a
              key={item.page}
              href={routeHref({ page: item.page } as Route)}
              className={`flex shrink-0 items-center gap-1.5 rounded-md px-2.5 py-1.5 text-xs font-medium ${
                route.page === item.page ? 'bg-indigo-50 text-indigo-700' : 'text-slate-600'
              }`}
            >
              {item.icon}
              {item.label}
            </a>
          ))}
        </nav>
        <main className="mx-auto w-full max-w-6xl flex-1 p-4 md:p-8">{children}</main>
      </div>
    </div>
  );
}

export function PageHeader({ title, description, actions }: { title: string; description?: string; actions?: ReactNode }) {
  return (
    <div className="mb-6 flex flex-wrap items-end justify-between gap-3">
      <div>
        <h1 className="text-xl font-semibold tracking-tight">{title}</h1>
        {description && <p className="mt-1 text-sm text-slate-500">{description}</p>}
      </div>
      {actions}
    </div>
  );
}
