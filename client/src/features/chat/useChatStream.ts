import { useQueryClient } from '@tanstack/react-query';
import { useCallback, useRef, useState } from 'react';
import { keys } from '../../api/queries';
import { streamChat } from '../../api/sse';
import type { ChatCitation, ChatSource } from '../../api/types';

export interface Turn {
  question: string;
  answer: string;
  sources: ChatSource[];
  citations?: ChatCitation[];
  error?: string;
  streaming: boolean;
}

/**
 * State of the live exchange in the current conversation. Earlier turns come from the server's stored
 * history; turns sent in this session are kept here (with their sources and citation verdicts, which
 * the history endpoint does not return).
 */
export function useChatStream(onConversationCreated: (id: string) => void) {
  const client = useQueryClient();
  const [turns, setTurns] = useState<Turn[]>([]);
  const abort = useRef<AbortController | null>(null);
  const streaming = turns.some((t) => t.streaming);

  const update = (patch: (t: Turn) => Turn) =>
    setTurns((all) => all.map((t, i) => (i === all.length - 1 ? patch(t) : t)));

  const send = useCallback(
    async (repoId: string, conversationId: string | undefined, question: string) => {
      const controller = new AbortController();
      abort.current = controller;
      setTurns((all) => [...all, { question, answer: '', sources: [], streaming: true }]);
      let createdId: string | undefined;
      try {
        await streamChat(
          { repoId, conversationId, message: question },
          {
            onMeta: (meta) => {
              createdId = conversationId ? undefined : meta.conversationId;
              update((t) => ({ ...t, sources: meta.sources }));
            },
            onToken: (text) => update((t) => ({ ...t, answer: t.answer + text })),
            onDone: (done) => update((t) => ({ ...t, citations: done.citations, streaming: false })),
            onError: (message) => update((t) => ({ ...t, error: message, streaming: false })),
          },
          controller.signal,
        );
      } catch (e) {
        const message = e instanceof DOMException && e.name === 'AbortError' ? 'Stopped.' : e instanceof Error ? e.message : 'Request failed';
        update((t) => ({ ...t, error: message }));
      } finally {
        update((t) => ({ ...t, streaming: false }));
        abort.current = null;
        await client.invalidateQueries({ queryKey: ['conversations'] });
        if (createdId) onConversationCreated(createdId);
        else if (conversationId) await client.invalidateQueries({ queryKey: keys.messages(conversationId) });
      }
    },
    [client, onConversationCreated],
  );

  return {
    turns,
    streaming,
    send,
    stop: () => abort.current?.abort(),
    reset: () => setTurns([]),
  };
}
