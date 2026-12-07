import { afterEach, vi } from 'vitest';
import { api, ApiError, query } from './client';

afterEach(() => vi.unstubAllGlobals());

describe('api client', () => {
  it('returns JSON bodies and sends JSON content type only with a body', async () => {
    const fetchMock = vi.fn(async () => new Response('{"ok":true}', { status: 200, headers: { 'Content-Type': 'application/json' } }));
    vi.stubGlobal('fetch', fetchMock);

    await expect(api('/api/x')).resolves.toEqual({ ok: true });
    await api('/api/y', { method: 'POST', body: '{}' });

    const [, getInit] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    const [, postInit] = fetchMock.mock.calls[1] as unknown as [string, RequestInit];
    expect((getInit.headers as Record<string, string>)['Content-Type']).toBeUndefined();
    expect((postInit.headers as Record<string, string>)['Content-Type']).toBe('application/json');
  });

  it('turns problem details into ApiError', async () => {
    vi.stubGlobal('fetch', vi.fn(async () =>
      new Response(JSON.stringify({ title: 'Conflict', detail: 'Repository acme~shop is already being indexed', correlationId: 'c1' }), {
        status: 409,
        headers: { 'Content-Type': 'application/problem+json' },
      })));

    const error = await api('/api/repos/index').catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect((error as ApiError).status).toBe(409);
    expect((error as ApiError).message).toBe('Repository acme~shop is already being indexed');
    expect((error as ApiError).problem?.correlationId).toBe('c1');
  });

  it('handles 204 and non-JSON errors', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(null, { status: 204 })));
    await expect(api('/api/z', { method: 'DELETE' })).resolves.toBeUndefined();

    vi.stubGlobal('fetch', vi.fn(async () => new Response('<html>bad gateway</html>', { status: 502 })));
    await expect(api('/api/z')).rejects.toThrow('Request failed with HTTP 502');
  });

  it('builds query strings without empty values', () => {
    expect(query({ a: 'x y', b: '', c: undefined, d: 0 })).toBe('?a=x+y&d=0');
    expect(query({})).toBe('');
  });
});
