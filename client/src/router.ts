import { useEffect, useState } from 'react';

/**
 * Minimal hash router: four pages do not justify a routing dependency, and hash URLs work behind any
 * static file server (nginx needs no SPA fallback rules for deep links).
 */
export type Route =
  | { page: 'repositories' }
  | { page: 'reviews'; reviewId?: string }
  | { page: 'chat'; conversationId?: string }
  | { page: 'graph'; reviewId?: string };

export function parseRoute(hash: string): Route {
  const [page, param] = hash.replace(/^#\/?/, '').split('/');
  switch (page) {
    case 'reviews':
      return { page: 'reviews', reviewId: param || undefined };
    case 'chat':
      return { page: 'chat', conversationId: param || undefined };
    case 'graph':
      return { page: 'graph', reviewId: param || undefined };
    default:
      return { page: 'repositories' };
  }
}

export function routeHref(route: Route): string {
  switch (route.page) {
    case 'repositories':
      return '#/repositories';
    case 'reviews':
      return route.reviewId ? `#/reviews/${route.reviewId}` : '#/reviews';
    case 'chat':
      return route.conversationId ? `#/chat/${route.conversationId}` : '#/chat';
    case 'graph':
      return route.reviewId ? `#/graph/${route.reviewId}` : '#/graph';
  }
}

export function navigate(route: Route) {
  window.location.hash = routeHref(route);
}

export function useRoute(): Route {
  const [route, setRoute] = useState(() => parseRoute(window.location.hash));
  useEffect(() => {
    const onChange = () => setRoute(parseRoute(window.location.hash));
    window.addEventListener('hashchange', onChange);
    return () => window.removeEventListener('hashchange', onChange);
  }, []);
  return route;
}
