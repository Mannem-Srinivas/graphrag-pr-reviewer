import { fireEvent, screen } from '@testing-library/react';
import { afterEach, vi } from 'vitest';
import type { ReviewDetail, ReviewSummary } from '../../api/types';
import { mockFetch, renderWithQuery } from '../../test/utils';
import { ReviewsPage } from './ReviewsPage';

afterEach(() => vi.unstubAllGlobals());

const summary: ReviewSummary = {
  id: 'r1',
  repositoryId: 'acme~shop',
  prNumber: 42,
  prTitle: 'Add order search',
  headSha: '1234567890',
  triggerSource: 'WEBHOOK',
  status: 'COMPLETED',
  riskLevel: 'HIGH',
  overallSummary: 'Adds a search endpoint that builds SQL from input.',
  impactedComponents: ['OrderController', 'OrderRepository'],
  modelName: 'gemini-3.5-flash-lite',
  githubReviewUrl: 'https://github.com/acme/shop/pull/42#pullrequestreview-1',
  changedMethodsCount: 3,
  totalMs: 8400,
  errorMessage: null,
  createdAt: '2026-12-07T10:00:00Z',
  completedAt: '2026-12-07T10:00:08Z',
};

const detail: ReviewDetail = {
  review: summary,
  llmAttempts: 1,
  retrievalMs: 120,
  llmMs: 7000,
  githubReviewId: 1,
  comments: [
    {
      filePath: 'src/main/java/acme/OrderRepository.java',
      lineNumber: 31,
      severity: 'CRITICAL',
      category: 'SECURITY',
      issueDescription: 'Query concatenates user input.',
      suggestedFix: 'Use a bound parameter.',
      postedInline: true,
    },
  ],
};

describe('ReviewsPage', () => {
  it('lists reviews with badges and shows findings when expanded', async () => {
    const fetchMock = mockFetch({
      '/api/repos': [],
      '/api/reviews/r1': detail,
      '/api/reviews': { items: [summary], page: 0, size: 20, totalElements: 1, totalPages: 1 },
    });

    const { rerender } = renderWithQuery(<ReviewsPage />);

    expect(await screen.findByText('acme/shop #42')).toBeInTheDocument();
    expect(screen.getByText('HIGH', { selector: 'span' })).toBeInTheDocument();
    expect(screen.getByText('COMPLETED')).toBeInTheDocument();

    rerender(<ReviewsPage expandedId="r1" />);
    expect(await screen.findByText('Use a bound parameter.')).toBeInTheDocument();
    expect(screen.getByText('OrderController')).toBeInTheDocument();
    expect(screen.getByText('src/main/java/acme/OrderRepository.java:31')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /view on github/i })).toHaveAttribute('href', summary.githubReviewUrl);

    fireEvent.change(screen.getByLabelText('Risk'), { target: { value: 'CRITICAL' } });
    expect(fetchMock.mock.calls.some(([url]) => String(url).includes('risk=CRITICAL'))).toBe(true);
  });
});
