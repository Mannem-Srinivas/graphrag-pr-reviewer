import { Layout } from './components/Layout';
import { RepositoriesPage } from './features/repositories/RepositoriesPage';
import { ReviewsPage } from './features/reviews/ReviewsPage';
import { useRoute } from './router';

export function App() {
  const route = useRoute();
  return (
    <Layout route={route}>
      {route.page === 'reviews' ? <ReviewsPage expandedId={route.reviewId} /> : <RepositoriesPage />}
    </Layout>
  );
}
