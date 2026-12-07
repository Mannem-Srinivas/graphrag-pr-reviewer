import { lazy, Suspense } from 'react';
import { Spinner } from './components/Feedback';
import { Layout } from './components/Layout';
import { ChatPage } from './features/chat/ChatPage';
import { RepositoriesPage } from './features/repositories/RepositoriesPage';
import { ReviewsPage } from './features/reviews/ReviewsPage';
import { useRoute, type Route } from './router';

// The force-graph library (d3 + canvas) is as large as the rest of the app; load it only when opened.
const VisualizerPage = lazy(() =>
  import('./features/visualizer/VisualizerPage').then((m) => ({ default: m.VisualizerPage })),
);

function Page({ route }: { route: Route }) {
  switch (route.page) {
    case 'reviews':
      return <ReviewsPage expandedId={route.reviewId} />;
    case 'chat':
      return <ChatPage conversationId={route.conversationId} />;
    case 'graph':
      return (
        <Suspense fallback={<Spinner label="Loading graph view…" />}>
          <VisualizerPage reviewId={route.reviewId} />
        </Suspense>
      );
    case 'repositories':
      return <RepositoriesPage />;
  }
}

export function App() {
  const route = useRoute();
  return (
    <Layout route={route}>
      <Page route={route} />
    </Layout>
  );
}
