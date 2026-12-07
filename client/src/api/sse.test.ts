import { afterEach, vi } from 'vitest';
import { SseParser, streamChat } from './sse';

afterEach(() => vi.unstubAllGlobals());

describe('SseParser', () => {
  it('parses events split across arbitrary chunks', () => {
    const parser = new SseParser();
    expect(parser.push('event:meta\ndata:{"a"')).toEqual([]);
    expect(parser.push(':1}\n\nevent: token\r\ndata: {"text":"x"}\r\n\r\n: comment\n\ndata:plain\n\n')).toEqual([
      { event: 'meta', data: '{"a":1}' },
      { event: 'token', data: '{"text":"x"}' },
      { event: 'message', data: 'plain' },
    ]);
  });

  it('joins multi-line data', () => {
    expect(new SseParser().push('data:one\ndata:two\n\n')).toEqual([{ event: 'message', data: 'one\ntwo' }]);
  });
});

function sseResponse(chunks: string[]): Response {
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      const encoder = new TextEncoder();
      chunks.forEach((c) => controller.enqueue(encoder.encode(c)));
      controller.close();
    },
  });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

describe('streamChat', () => {
  it('dispatches meta, tokens and done in order', async () => {
    vi.stubGlobal('fetch', vi.fn(async () =>
      sseResponse([
        'event:meta\ndata:{"conversationId":"c1","sources":[]}\n\n',
        'event:token\ndata:{"text":"Hello\\n"}\n\nevent:tok',
        'en\ndata:{"text":"world"}\n\n',
        'event:done\ndata:{"conversationId":"c1","model":"m","elapsedMs":5,"citations":[]}\n\n',
      ])));
    const log: string[] = [];

    await streamChat({ repoId: 'r', message: 'q' }, {
      onMeta: (m) => log.push(`meta:${m.conversationId}`),
      onToken: (t) => log.push(`token:${t}`),
      onDone: (d) => log.push(`done:${d.model}`),
      onError: (e) => log.push(`error:${e}`),
    });

    expect(log).toEqual(['meta:c1', 'token:Hello\n', 'token:world', 'done:m']);
  });

  it('throws problem details for rejected requests', async () => {
    vi.stubGlobal('fetch', vi.fn(async () =>
      new Response(JSON.stringify({ detail: 'Repository x has not been indexed yet' }), {
        status: 409,
        headers: { 'Content-Type': 'application/problem+json' },
      })));
    const noop = () => {};

    await expect(streamChat({ repoId: 'x', message: 'q' }, { onMeta: noop, onToken: noop, onDone: noop, onError: noop }))
      .rejects.toThrow('not been indexed');
  });
});
