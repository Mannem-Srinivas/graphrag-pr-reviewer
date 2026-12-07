package com.graphrag.reviewer.ai;

import com.graphrag.reviewer.config.RetrievalProperties;
import com.graphrag.reviewer.graph.GraphNodeKind;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Component;

/**
 * The vector half of GraphRAG: stores one embedding per method/class in Neo4j and searches it.
 *
 * <p><b>The join.</b> Every embedding document's id <em>and</em> its {@code nodeId} metadata equal the
 * id of the graph node it describes. Retrieval is therefore: vector top-K → take {@code nodeId}s →
 * Cypher expansion from exactly those nodes
 * ({@link com.graphrag.reviewer.graph.GraphTraversalRepository#expand}). Semantic similarity finds
 * relevant code even when nothing calls it; the graph then adds structurally connected code that
 * shares no vocabulary with the query.
 *
 * <p>Embeddings live on separate {@code (:CodeEmbedding)} nodes rather than on the {@code Method}
 * nodes themselves. Spring AI's store owns its nodes ({@code MERGE}/{@code DETACH DELETE} by id), so
 * keeping them apart means deleting or re-embedding vectors can never remove graph nodes or edges.
 * Every query is filtered by {@code repoId}, so repositories never leak into each other's context.
 */
@Component
public class CodeVectorIndex {

    public static final String REPO_ID = "repoId";
    public static final String NODE_ID = "nodeId";
    public static final String KIND = "kind";
    public static final String FILE_PATH = "filePath";
    public static final String START_LINE = "startLine";
    public static final String END_LINE = "endLine";
    public static final String CONTENT_HASH = "contentHash";
    private static final java.util.regex.Pattern LABEL = java.util.regex.Pattern.compile("[A-Za-z][A-Za-z0-9_]*");

    /** Local ONNX embedding is CPU bound; modest batches keep memory flat during large indexing runs. */
    static final int BATCH_SIZE = 64;

    private final VectorStore vectorStore;
    private final RetrievalProperties retrievalProperties;
    private final Neo4jClient neo4jClient;
    private final String label;

    public CodeVectorIndex(VectorStore vectorStore, RetrievalProperties retrievalProperties, Neo4jClient neo4jClient,
                           @Value("${spring.ai.vectorstore.neo4j.label}") String label) {
        if (!LABEL.matcher(label).matches()) {
            throw new IllegalArgumentException("Invalid vector store label: " + label);
        }
        this.vectorStore = vectorStore;
        this.retrievalProperties = retrievalProperties;
        this.neo4jClient = neo4jClient;
        this.label = label;
    }

    /**
     * Content hash of every stored embedding of a repository, by node id. Comparing these with freshly
     * parsed hashes tells the indexer exactly what to (re-)embed and what to delete. The embeddings
     * themselves are the source of truth: if a previous run died after writing the graph but before
     * embedding, the missing vectors are still detected.
     */
    public Map<String, String> embeddedHashes(String repoId) {
        Map<String, String> hashes = new HashMap<>();
        neo4jClient.query("MATCH (e:%s) WHERE e.`metadata.%s` = $repoId RETURN e.id AS id, e.`metadata.%s` AS hash"
                        .formatted(label, REPO_ID, CONTENT_HASH))
                .bind(repoId).to("repoId")
                .fetch().all()
                .forEach(row -> hashes.put((String) row.get("id"), (String) row.get("hash")));
        return hashes;
    }

    /** Embeds and stores chunks; an existing embedding with the same node id is replaced. */
    public void upsert(List<CodeChunk> chunks) {
        for (int from = 0; from < chunks.size(); from += BATCH_SIZE) {
            List<Document> batch = chunks.subList(from, Math.min(from + BATCH_SIZE, chunks.size())).stream()
                    .map(CodeVectorIndex::toDocument)
                    .toList();
            vectorStore.add(batch);
        }
    }

    public void delete(Collection<String> nodeIds) {
        if (!nodeIds.isEmpty()) {
            vectorStore.delete(List.copyOf(nodeIds));
        }
    }

    public void deleteRepository(String repoId) {
        vectorStore.delete(new FilterExpressionBuilder().eq(REPO_ID, repoId).build());
    }

    /** Stored source text (the embedded chunk) for the given node ids, used as code snippets in prompts. */
    public Map<String, String> textsFor(Collection<String> nodeIds) {
        Map<String, String> texts = new HashMap<>();
        if (nodeIds.isEmpty()) {
            return texts;
        }
        neo4jClient.query("MATCH (e:%s) WHERE e.id IN $ids RETURN e.id AS id, e.text AS text".formatted(label))
                .bind(List.copyOf(nodeIds)).to("ids")
                .fetch().all()
                .forEach(row -> texts.put((String) row.get("id"), (String) row.get("text")));
        return texts;
    }

    /** Top-K most similar methods/classes of one repository, using the configured default K. */
    public List<VectorHit> search(String repoId, String query) {
        return search(repoId, query, retrievalProperties.topK());
    }

    public List<VectorHit> search(String repoId, String query, int topK) {
        SearchRequest request = SearchRequest.builder()
                .query(query)
                .topK(topK)
                .similarityThreshold(retrievalProperties.similarityThreshold())
                .filterExpression(new FilterExpressionBuilder().eq(REPO_ID, repoId).build())
                .build();
        List<Document> documents = vectorStore.similaritySearch(request);
        return documents == null ? List.of() : documents.stream().map(CodeVectorIndex::toHit).toList();
    }

    static Document toDocument(CodeChunk chunk) {
        Map<String, Object> metadata = Map.of(
                REPO_ID, chunk.repoId(),
                NODE_ID, chunk.nodeId(),
                KIND, chunk.kind().name(),
                FILE_PATH, chunk.filePath(),
                START_LINE, chunk.startLine(),
                END_LINE, chunk.endLine(),
                CONTENT_HASH, chunk.contentHash());
        return Document.builder().id(chunk.nodeId()).text(chunk.text()).metadata(metadata).build();
    }

    static VectorHit toHit(Document document) {
        Map<String, Object> metadata = document.getMetadata();
        return new VectorHit(
                String.valueOf(metadata.get(NODE_ID)),
                GraphNodeKind.valueOf(String.valueOf(metadata.get(KIND))),
                String.valueOf(metadata.get(FILE_PATH)),
                ((Number) metadata.get(START_LINE)).intValue(),
                ((Number) metadata.get(END_LINE)).intValue(),
                document.getScore() == null ? 0.0 : document.getScore(),
                document.getText());
    }
}
