import { parseRoute, routeHref } from './router';

describe('router', () => {
  it('parses hash routes with optional parameters', () => {
    expect(parseRoute('')).toEqual({ page: 'repositories' });
    expect(parseRoute('#/reviews')).toEqual({ page: 'reviews', reviewId: undefined });
    expect(parseRoute('#/reviews/abc')).toEqual({ page: 'reviews', reviewId: 'abc' });
    expect(parseRoute('#/chat/c1')).toEqual({ page: 'chat', conversationId: 'c1' });
    expect(parseRoute('#/graph/r1')).toEqual({ page: 'graph', reviewId: 'r1' });
    expect(parseRoute('#/nonsense')).toEqual({ page: 'repositories' });
  });

  it('round-trips through hrefs', () => {
    const route = { page: 'graph', reviewId: 'r1' } as const;
    expect(parseRoute(routeHref(route))).toEqual(route);
  });
});
