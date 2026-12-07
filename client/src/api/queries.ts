import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, query } from './client';
import type {
  ChatConversation,
  ChatMessage,
  IndexingJob,
  Page,
  Repository,
  ReviewDetail,
  ReviewGraph,
  ReviewSummary,
  RiskLevel,
} from './types';

export const keys = {
  repositories: ['repositories'] as const,
  reviews: (filters: ReviewFilters) => ['reviews', filters] as const,
  review: (id: string) => ['review', id] as const,
  reviewGraph: (id: string) => ['review', id, 'graph'] as const,
  conversations: (repositoryId?: string) => ['conversations', repositoryId ?? ''] as const,
  messages: (conversationId: string) => ['conversations', 'messages', conversationId] as const,
};

const isActive = (job: IndexingJob | null) => job?.status === 'PENDING' || job?.status === 'RUNNING';

/** Polls every 3 s while any repository has an indexing job in flight, otherwise stays idle. */
export function useRepositories() {
  return useQuery({
    queryKey: keys.repositories,
    queryFn: () => api<Repository[]>('/api/repos'),
    refetchInterval: (q) => (q.state.data?.some((r) => isActive(r.latestJob)) ? 3000 : false),
  });
}

export function useIndexRepository() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: { repoUrl: string; branch?: string }) =>
      api<IndexingJob>('/api/repos/index', { method: 'POST', body: JSON.stringify(body) }),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.repositories }),
  });
}

export interface ReviewFilters {
  repositoryId?: string;
  risk?: RiskLevel | '';
  from?: string;
  page: number;
}

export function useReviews(filters: ReviewFilters) {
  return useQuery({
    queryKey: keys.reviews(filters),
    queryFn: () =>
      api<Page<ReviewSummary>>(
        `/api/reviews${query({ repositoryId: filters.repositoryId, risk: filters.risk, from: filters.from, page: filters.page, size: 20 })}`,
      ),
    // Reviews in flight change state on the server; refresh until they settle.
    refetchInterval: (q) =>
      q.state.data?.items.some((r) => r.status === 'PENDING' || r.status === 'RUNNING') ? 4000 : false,
  });
}

export function useReview(id: string | null) {
  return useQuery({
    queryKey: keys.review(id ?? ''),
    queryFn: () => api<ReviewDetail>(`/api/reviews/${id}`),
    enabled: id !== null,
  });
}

export function useReviewGraph(id: string | null) {
  return useQuery({
    queryKey: keys.reviewGraph(id ?? ''),
    queryFn: () => api<ReviewGraph>(`/api/reviews/${id}/graph`),
    enabled: id !== null,
  });
}

export function useConversations(repositoryId?: string) {
  return useQuery({
    queryKey: keys.conversations(repositoryId),
    queryFn: () => api<ChatConversation[]>(`/api/chat/conversations${query({ repositoryId })}`),
  });
}

export function useConversationMessages(conversationId: string | null) {
  return useQuery({
    queryKey: keys.messages(conversationId ?? ''),
    queryFn: () => api<ChatMessage[]>(`/api/chat/conversations/${conversationId}/messages`),
    enabled: conversationId !== null,
  });
}

export function useDeleteConversation() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api<void>(`/api/chat/conversations/${id}`, { method: 'DELETE' }),
    onSuccess: () => client.invalidateQueries({ queryKey: ['conversations'] }),
  });
}
