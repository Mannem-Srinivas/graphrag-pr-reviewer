import { toApiError } from './client';
import type { ChatCitation, ChatSource } from './types';

export interface SseEvent {
  event: string;
  data: string;
}

/**
 * Incremental Server-Sent Events parser. Network chunks split events at arbitrary byte positions, so
 * text is buffered until a blank line ends an event. Multiple {@code data:} lines are joined with "\n"
 * as the SSE spec requires; a single optional space after the colon is stripped.
 */
export class SseParser {
  private buffer = '';

  push(chunk: string): SseEvent[] {
    this.buffer += chunk.replace(/\r\n?/g, '\n');
    const events: SseEvent[] = [];
    let boundary = this.buffer.indexOf('\n\n');
    while (boundary !== -1) {
      const block = this.buffer.slice(0, boundary);
      this.buffer = this.buffer.slice(boundary + 2);
      const parsed = parseBlock(block);
      if (parsed) events.push(parsed);
      boundary = this.buffer.indexOf('\n\n');
    }
    return events;
  }
}

function parseBlock(block: string): SseEvent | null {
  let event = 'message';
  const data: string[] = [];
  for (const line of block.split('\n')) {
    if (line.startsWith(':')) continue;
    const colon = line.indexOf(':');
    const field = colon === -1 ? line : line.slice(0, colon);
    let value = colon === -1 ? '' : line.slice(colon + 1);
    if (value.startsWith(' ')) value = value.slice(1);
    if (field === 'event') event = value;
    else if (field === 'data') data.push(value);
  }
  return data.length === 0 ? null : { event, data: data.join('\n') };
}

export interface ChatStreamHandlers {
  onMeta: (meta: { conversationId: string; sources: ChatSource[] }) => void;
  onToken: (text: string) => void;
  onDone: (done: { conversationId: string; model: string; elapsedMs: number; citations: ChatCitation[] }) => void;
  onError: (message: string) => void;
}

/**
 * POSTs a question and dispatches the streamed events. {@code EventSource} only supports GET, and the
 * question belongs in a request body, so the stream is read from {@code fetch}. Request errors before
 * the stream starts (404, 409, 400) arrive as ProblemDetail JSON and are thrown as ApiError.
 */
export async function streamChat(
  body: { repoId: string; conversationId?: string; message: string },
  handlers: ChatStreamHandlers,
  signal?: AbortSignal,
): Promise<void> {
  const response = await fetch('/api/chat', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream, application/problem+json' },
    body: JSON.stringify(body),
    signal,
  });
  if (!response.ok || !response.body) {
    throw await toApiError(response);
  }
  const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
  const parser = new SseParser();
  for (;;) {
    const { value, done } = await reader.read();
    if (done) break;
    for (const event of parser.push(value)) {
      dispatch(event, handlers);
    }
  }
}

function dispatch(event: SseEvent, handlers: ChatStreamHandlers) {
  const payload: unknown = JSON.parse(event.data);
  switch (event.event) {
    case 'meta':
      handlers.onMeta(payload as Parameters<ChatStreamHandlers['onMeta']>[0]);
      break;
    case 'token':
      handlers.onToken((payload as { text: string }).text);
      break;
    case 'done':
      handlers.onDone(payload as Parameters<ChatStreamHandlers['onDone']>[0]);
      break;
    case 'error':
      handlers.onError((payload as { message: string }).message);
      break;
  }
}
