import { fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, vi } from 'vitest';
import type { Repository } from '../../api/types';
import { mockFetch, renderWithQuery } from '../../test/utils';
import { ChatPage } from './ChatPage';

afterEach(() => {
  vi.unstubAllGlobals();
  window.location.hash = '';
});

const repo = {
  id: 'acme~shop',
  url: 'https://github.com/acme/shop',
  owner: 'acme',
  name: 'shop',
  defaultBranch: 'main',
  lastCommitSha: 'abc123',
  lastIndexedAt: null,
  latestJob: null,
  graph: { files: 1, classes: 1, methods: 5, callEdges: 0, resolvedCallEdges: 0, resolvedPercent: 0 },
} satisfies Repository;

function sse(events: [string, unknown][]): Response {
  const text = events.map(([e, d]) => `event:${e}\ndata:${JSON.stringify(d)}\n\n`).join('');
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      controller.enqueue(new TextEncoder().encode(text));
      controller.close();
    },
  });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

describe('ChatPage', () => {
  it('streams an answer with linked citations and sources, then opens the new conversation', async () => {
    const fetchMock = mockFetch({
      '/api/repos': [repo],
      '/api/chat/conversations': [],
      '/api/chat': () =>
        sse([
          ['meta', { conversationId: 'c1', sources: [{ index: 1, nodeId: 'n', kind: 'METHOD', name: 'Order.total()', filePath: 'src/Order.java', startLine: 10, endLine: 20, score: 0.9, via: 'semantic' }] }],
          ['token', { text: 'It is computed in ' }],
          ['token', { text: '`src/Order.java:12`.' }],
          ['done', { conversationId: 'c1', model: 'm', elapsedMs: 3, citations: [{ filePath: 'src/Order.java', startLine: 12, endLine: 12, verified: true }] }],
        ]),
    });

    renderWithQuery(<ChatPage />);
    const box = await screen.findByLabelText('Question');
    fireEvent.change(box, { target: { value: 'Where is the total computed?' } });
    fireEvent.click(screen.getByRole('button', { name: /send/i }));

    expect(await screen.findByRole('link', { name: 'src/Order.java:12' })).toHaveAttribute(
      'href',
      'https://github.com/acme/shop/blob/abc123/src/Order.java#L12',
    );
    expect(screen.getByText('Where is the total computed?')).toBeInTheDocument();
    expect(screen.getByText('1 retrieved sources')).toBeInTheDocument();
    await waitFor(() => expect(window.location.hash).toBe('#/chat/c1'));

    const post = fetchMock.mock.calls.find(([url, init]) => url === '/api/chat' && init?.method === 'POST');
    expect(JSON.parse(post?.[1]?.body as string)).toEqual({ repoId: 'acme~shop', message: 'Where is the total computed?' });
  });

  it('shows the server error event', async () => {
    mockFetch({
      '/api/repos': [repo],
      '/api/chat/conversations': [],
      '/api/chat': () => sse([['meta', { conversationId: 'c2', sources: [] }], ['error', { message: 'Gemini is rate limiting' }]]),
    });

    renderWithQuery(<ChatPage />);
    fireEvent.change(await screen.findByLabelText('Question'), { target: { value: 'q' } });
    fireEvent.click(screen.getByRole('button', { name: /send/i }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Gemini is rate limiting');
  });

  it('explains that a repository must be indexed first', async () => {
    mockFetch({ '/api/repos': [{ ...repo, graph: { ...repo.graph, methods: 0 } }], '/api/chat/conversations': [] });
    renderWithQuery(<ChatPage />);
    expect(await screen.findByText('No indexed repository yet')).toBeInTheDocument();
  });
});
