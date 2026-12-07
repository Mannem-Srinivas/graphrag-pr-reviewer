import { fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, vi } from 'vitest';
import type { Repository } from '../../api/types';
import { mockFetch, renderWithQuery } from '../../test/utils';
import { RepositoriesPage } from './RepositoriesPage';

afterEach(() => vi.unstubAllGlobals());

const repo: Repository = {
  id: 'acme~shop',
  url: 'https://github.com/acme/shop',
  owner: 'acme',
  name: 'shop',
  defaultBranch: 'main',
  lastCommitSha: 'abcdef1234567',
  lastIndexedAt: '2026-12-07T10:00:00Z',
  latestJob: {
    jobId: 'j1',
    repositoryId: 'acme~shop',
    status: 'FAILED',
    branch: 'main',
    commitSha: 'abcdef1234567',
    counts: { filesTotal: 0, filesParsed: 0, filesSkipped: 0, classes: 0, methods: 0, methodsEmbedded: 0, callEdges: 0, resolvedCallEdges: 0 },
    errorMessage: 'Repository archive exceeds the 200 MB limit',
    createdAt: '2026-12-07T10:00:00Z',
    startedAt: null,
    finishedAt: null,
  },
  graph: { files: 12, classes: 15, methods: 1234, callEdges: 300, resolvedCallEdges: 270, resolvedPercent: 90 },
};

describe('RepositoriesPage', () => {
  it('shows graph stats and the last job error', async () => {
    mockFetch({ '/api/repos': [repo] });

    renderWithQuery(<RepositoriesPage />);

    expect(await screen.findByText('acme/shop')).toBeInTheDocument();
    expect(screen.getByText((1234).toLocaleString())).toBeInTheDocument();
    expect(screen.getByText('90.0%')).toBeInTheDocument();
    expect(screen.getByText('FAILED')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('exceeds the 200 MB limit');
  });

  it('submits the index form and surfaces server errors', async () => {
    const fetchMock = mockFetch({
      '/api/repos/index': () =>
        new Response(JSON.stringify({ title: 'Conflict', detail: 'already being indexed' }), {
          status: 409,
          headers: { 'Content-Type': 'application/problem+json' },
        }),
      '/api/repos': [],
    });

    renderWithQuery(<RepositoriesPage />);
    expect(await screen.findByText('No repositories yet')).toBeInTheDocument();

    fireEvent.change(screen.getByPlaceholderText(/owner\/name/), { target: { value: ' acme/shop ' } });
    fireEvent.click(screen.getByRole('button', { name: /index/i }));

    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('already being indexed'));
    const post = fetchMock.mock.calls.find(([url]) => url === '/api/repos/index');
    expect(JSON.parse((post?.[1] as RequestInit).body as string)).toEqual({ repoUrl: 'acme/shop' });
  });
});
