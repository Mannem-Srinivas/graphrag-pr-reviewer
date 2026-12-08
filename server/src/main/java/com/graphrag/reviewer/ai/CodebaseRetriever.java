package com.graphrag.reviewer.ai;

import com.graphrag.reviewer.config.ChatProperties;
import com.graphrag.reviewer.dto.ChatSource;
import com.graphrag.reviewer.graph.GraphEdgeView;
import com.graphrag.reviewer.graph.GraphNodeKind;
import com.graphrag.reviewer.graph.GraphNodeView;
import com.graphrag.reviewer.graph.GraphTraversalRepository;
import com.graphrag.reviewer.graph.ImpactRole;
import com.graphrag.reviewer.graph.ImpactSubgraph;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * GraphRAG retrieval for chat questions: vector top-K, then one hop along {@code CALLS} from every
 * matched method.
 *
 * <p>Vector search finds code that <em>looks like</em> the question; the graph adds code that is
 * <em>connected</em> to it but may share no vocabulary with the question (the controller that calls the
 * matched service method, the repository it delegates to). Each matched chunk is listed with its callers
 * and callees as one-line references, and as much neighbour code as the token budget allows is added after
 * all semantic matches. Every source is headed by its path and line range, so the model can cite
 * {@code path:line} and the UI can link to it. The headers deliberately carry <em>no</em> source numbers:
 * given {@code [3] path:…}, models cite "[3]", which the UI cannot link. The numbered list the UI shows
 * comes from {@link ChatSource#index()} in the {@code meta} event instead.
 */
@Component
public class CodebaseRetriever {

    static final int CHARS_PER_TOKEN = 4;
    static final int MAX_CHUNK_CHARS = 2500;

    private final CodeVectorIndex vectorIndex;
    private final GraphTraversalRepository graph;
    private final ChatProperties properties;

    public CodebaseRetriever(CodeVectorIndex vectorIndex, GraphTraversalRepository graph, ChatProperties properties) {
        this.vectorIndex = vectorIndex;
        this.graph = graph;
        this.properties = properties;
    }

    public ChatContext retrieve(String repoId, String question) {
        List<VectorHit> hits = vectorIndex.search(repoId, question, properties.topK());
        if (hits.isEmpty()) {
            return new ChatContext("(no matching code)", List.of());
        }
        List<String> methodIds = hits.stream().filter(h -> h.kind() == GraphNodeKind.METHOD).map(VectorHit::nodeId).toList();
        ImpactSubgraph neighbourhood = methodIds.isEmpty() || properties.maxGraphRows() == 0
                ? ImpactSubgraph.empty()
                : graph.expand(repoId, methodIds, 1, properties.maxGraphRows());
        Map<String, GraphNodeView> nodes = neighbourhood.nodes().stream()
                .collect(Collectors.toMap(GraphNodeView::id, Function.identity(), (a, b) -> a));

        int budget = properties.maxContextTokens() * CHARS_PER_TOKEN;
        StringBuilder out = new StringBuilder();
        List<ChatSource> sources = new ArrayList<>();
        Set<String> included = new LinkedHashSet<>();
        Set<String> neighbourIds = new LinkedHashSet<>();

        for (VectorHit hit : hits) {
            String name = label(hit, nodes.get(hit.nodeId()));
            StringBuilder item = new StringBuilder()
                    .append(header(hit.filePath(), hit.startLine(), hit.endLine(), name))
                    .append(String.format(" (semantic match %.2f)%n", hit.score()));
            for (GraphEdgeView edge : neighbourhood.edges()) {
                if (!"CALLS".equals(edge.type())) {
                    continue;
                }
                boolean outgoing = edge.source().equals(hit.nodeId());
                boolean incoming = edge.target().equals(hit.nodeId());
                GraphNodeView other = nodes.get(outgoing ? edge.target() : incoming ? edge.source() : null);
                if (other == null || other.id().equals(hit.nodeId())) {
                    continue;
                }
                item.append(outgoing ? "  calls: " : "  called by: ").append(other.detail()).append(" (")
                        .append(location(other)).append(')')
                        .append(Boolean.FALSE.equals(edge.resolved()) ? " [unresolved]" : "").append('\n');
                neighbourIds.add(other.id());
            }
            item.append(code(hit.text()));
            if (item.length() > budget && !sources.isEmpty()) {
                break;
            }
            out.append(item);
            budget -= item.length();
            included.add(hit.nodeId());
            sources.add(new ChatSource(sources.size() + 1, hit.nodeId(), hit.kind(), name, hit.filePath(),
                    hit.startLine(), hit.endLine(), hit.score(), "semantic"));
        }

        neighbourIds.removeAll(included);
        if (!neighbourIds.isEmpty() && budget > 0) {
            Map<String, String> texts = vectorIndex.textsFor(neighbourIds);
            for (String id : neighbourIds) {
                GraphNodeView node = nodes.get(id);
                String text = texts.get(id);
                if (node == null || text == null || node.startLine() == null) {
                    continue;
                }
                String via = node.role() == ImpactRole.CALLER ? "caller" : "callee";
                String item = header(node.filePath(), node.startLine(), node.endLine(), node.detail())
                        + " (" + via + " of a match)\n" + code(text);
                if (item.length() > budget) {
                    continue;
                }
                out.append(item);
                budget -= item.length();
                sources.add(new ChatSource(sources.size() + 1, id, node.kind(), node.detail(), node.filePath(),
                        node.startLine(), node.endLine(), null, via));
            }
        }
        return new ChatContext(out.toString(), List.copyOf(sources));
    }

    private static String header(String path, int start, int end, String name) {
        return "Source " + path + ":" + start + "-" + end + " — " + name;
    }

    private static String location(GraphNodeView node) {
        return node.filePath() + (node.startLine() == null ? "" : ":" + node.startLine());
    }

    /** Embedded chunks start with {@code // <signature>}; that line is the most readable name. */
    static String label(VectorHit hit, GraphNodeView node) {
        if (node != null && node.detail() != null) {
            return node.detail();
        }
        String text = hit.text() == null ? "" : hit.text();
        if (text.startsWith("// ")) {
            int end = text.indexOf('\n');
            return text.substring(3, end < 0 ? text.length() : end).strip();
        }
        return hit.nodeId().substring(hit.nodeId().indexOf(':') + 1);
    }

    private static String code(String text) {
        if (text == null || text.isBlank()) {
            return "\n";
        }
        String body = text.length() > MAX_CHUNK_CHARS ? text.substring(0, MAX_CHUNK_CHARS) + "\n// ..." : text;
        return "```java\n" + body.strip() + "\n```\n\n";
    }
}
