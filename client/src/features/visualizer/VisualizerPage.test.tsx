import { fireEvent, screen } from '@testing-library/react';
import { afterEach, vi } from 'vitest';
import type { ReviewGraph } from '../../api/types';
import { mockFetch, renderWithQuery } from '../../test/utils';
import { countByRole, toForceData } from './graphModel';
import { VisualizerPage } from './VisualizerPage';

// The real component draws on <canvas>, which jsdom cannot render; capture the props instead.
const forceGraphProps = vi.hoisted(() => ({ last: null as null | { graphData: { nodes: unknown[]; links: unknown[] } } }));
vi.mock('react-force-graph-2d', () => ({
  default: (props: { graphData: { nodes: unknown[]; links: unknown[] } }) => {
    forceGraphProps.last = props;
    return <div data-testid="force-graph">{props.graphData.nodes.length} nodes</div>;
  },
}));

afterEach(() => vi.unstubAllGlobals());

const graph: ReviewGraph = {
  nodes: [
    { id: 's', kind: 'METHOD', name: 'place', detail: 'acme.OrderService.place(String)', filePath: 'Order.java', startLine: 10, endLine: 20, role: 'SEED' },
    { id: 'c', kind: 'METHOD', name: 'handle', detail: 'acme.Controller.handle()', filePath: 'Ctl.java', startLine: 3, endLine: 8, role: 'CALLER' },
    { id: 'd', kind: 'METHOD', name: 'save', detail: 'acme.Repo.save(Order)', filePath: 'Repo.java', startLine: 5, endLine: 6, role: 'CALLEE' },
  ],
  links: [
    { source: 'c', target: 's', type: 'CALLS', resolved: true },
    { source: 's', target: 'd', type: 'CALLS', resolved: false },
  ],
  truncated: true,
};

describe('graphModel', () => {
  it('copies data for the layout and counts roles', () => {
    const data = toForceData(graph);
    expect(data.nodes.find((n) => n.id === 's')?.degree).toBe(2);
    expect(data.links[0]).not.toBe(graph.links[0]);
    expect(countByRole(graph)).toEqual({ SEED: 1, CALLER: 1, CALLEE: 1 });
  });
});

describe('VisualizerPage', () => {
  it('renders the selected review graph with a role legend that filters nodes', async () => {
    mockFetch({
      '/api/reviews/r1/graph': graph,
      '/api/reviews': { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 },
    });

    renderWithQuery(<VisualizerPage reviewId="r1" />);

    expect(await screen.findByTestId('force-graph')).toHaveTextContent('3 nodes');
    expect(screen.getByText(/more dependents exist/)).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: /Caller \(upstream\) \(1\)/ }));
    expect(screen.getByTestId('force-graph')).toHaveTextContent('2 nodes');
    expect(forceGraphProps.last?.graphData.links).toHaveLength(1);
  });
});
