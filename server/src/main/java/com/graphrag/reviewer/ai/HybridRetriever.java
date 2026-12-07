package com.graphrag.reviewer.ai;

import com.graphrag.reviewer.config.RetrievalProperties;
import com.graphrag.reviewer.github.GitHubModels.PullRequestFile;
import com.graphrag.reviewer.graph.GraphNodeView;
import com.graphrag.reviewer.graph.GraphStats;
import com.graphrag.reviewer.graph.GraphTraversalRepository;
import com.graphrag.reviewer.graph.ImpactRole;
import com.graphrag.reviewer.graph.ImpactSubgraph;
import com.graphrag.reviewer.parser.FileDiff;
import com.graphrag.reviewer.parser.UnifiedDiffParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * GraphRAG retrieval for a pull request: <b>structure</b> from the graph plus <b>meaning</b> from vectors.
 *
 * <ol>
 *   <li>Each Java file's diff is parsed; old-side changed lines are mapped to {@code (:Method)} nodes of
 *       the indexed snapshot by line overlap — these are the seeds.</li>
 *   <li>The graph is expanded from the seeds (callers, callees, declaring/sub types, importers). This is
 *       what a text-only RAG cannot see: a caller two hops away shares no words with the diff.</li>
 *   <li>The added code is embedded and searched (top-K, filtered by repository) to find similar code —
 *       duplicated logic or established patterns the change should follow — that the graph does not
 *       connect.</li>
 * </ol>
 * When the repository has not been indexed yet, the review still runs on the diff alone.
 */
@Component
public class HybridRetriever {

    /** Longest semantic query; MiniLM truncates long inputs anyway, so more text adds nothing. */
    static final int MAX_QUERY_CHARS = 2000;

    private final UnifiedDiffParser diffParser;
    private final GraphTraversalRepository graph;
    private final CodeVectorIndex vectorIndex;
    private final RetrievalProperties properties;

    public HybridRetriever(UnifiedDiffParser diffParser, GraphTraversalRepository graph, CodeVectorIndex vectorIndex,
                           RetrievalProperties properties) {
        this.diffParser = diffParser;
        this.graph = graph;
        this.vectorIndex = vectorIndex;
        this.properties = properties;
    }

    public ReviewContext retrieve(String repositoryId, List<PullRequestFile> files) {
        Map<String, FileDiff> diffs = new LinkedHashMap<>();
        for (PullRequestFile file : files) {
            diffs.put(file.filename(), diffParser.parse(file.patch()));
        }
        GraphStats stats = graph.stats(repositoryId);
        boolean indexed = stats.methods() > 0;
        if (!indexed) {
            return new ReviewContext(repositoryId, files, diffs, List.of(), ImpactSubgraph.empty(), Map.of(), List.of(), false);
        }

        Map<String, GraphNodeView> seeds = new LinkedHashMap<>();
        StringBuilder query = new StringBuilder();
        for (PullRequestFile file : files) {
            if (!file.filename().endsWith(".java")) {
                continue;
            }
            FileDiff diff = diffs.get(file.filename());
            String basePath = file.previousFilename() != null ? file.previousFilename() : file.filename();
            graph.findMethodsOverlapping(repositoryId, basePath, diff.oldChangedRanges())
                    .forEach(m -> seeds.putIfAbsent(m.id(), m));
            query.append(diff.addedCode().isBlank() ? diff.removedCode() : diff.addedCode());
        }

        ImpactSubgraph impact = graph.expand(repositoryId, seeds.keySet(), properties.graphHops(), properties.maxGraphRows());

        Set<String> snippetIds = new LinkedHashSet<>(seeds.keySet());
        impact.nodes().stream()
                .filter(n -> n.role() == ImpactRole.CALLER || n.role() == ImpactRole.CALLEE)
                .filter(n -> isDirectNeighbour(n.id(), seeds.keySet(), impact))
                .forEach(n -> snippetIds.add(n.id()));
        Map<String, String> snippets = vectorIndex.textsFor(snippetIds);

        List<VectorHit> semantic = new ArrayList<>();
        String queryText = query.length() > MAX_QUERY_CHARS ? query.substring(0, MAX_QUERY_CHARS) : query.toString();
        if (!queryText.isBlank()) {
            vectorIndex.search(repositoryId, queryText, properties.topK() + seeds.size()).stream()
                    .filter(hit -> !seeds.containsKey(hit.nodeId()))
                    .limit(properties.topK())
                    .forEach(semantic::add);
        }
        return new ReviewContext(repositoryId, files, diffs, List.copyOf(seeds.values()), impact, snippets, semantic, true);
    }

    private static boolean isDirectNeighbour(String nodeId, Set<String> seeds, ImpactSubgraph impact) {
        return impact.edges().stream().anyMatch(e -> "CALLS".equals(e.type())
                && (e.source().equals(nodeId) && seeds.contains(e.target())
                || e.target().equals(nodeId) && seeds.contains(e.source())));
    }
}
