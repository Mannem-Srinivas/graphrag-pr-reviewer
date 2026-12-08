package com.graphrag.reviewer.ai;

import com.graphrag.reviewer.config.RetrievalProperties;
import com.graphrag.reviewer.graph.GraphNodeKind;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.InitializingBean;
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
 *
 * <p><b>Why search bypasses {@code VectorStore.similaritySearch}.</b> Neo4j 5's vector index cannot
 * pre-filter: Spring AI runs {@code db.index.vector.queryNodes(index, topK, …)} and applies the
 * {@code repoId} filter to those K rows afterwards. With several repositories indexed, other repositories'
 * code takes the top-K slots and is then thrown away, so a review silently gets fewer (or no) snippets.
 * Search therefore scores only the repository's own embeddings with {@code vector.similarity.cosine}
 * (same normalised score as the index), using the {@code metadata.repoId} index to find them. That is an
 * exact scan per repository: linear in its chunk count, a few milliseconds for the thousands of methods
 * a repository here has, and always correct. Writes and deletes still go through the {@code VectorStore}.
 */
@Component
public class CodeVectorIndex implements InitializingBean {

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
    private final EmbeddingModel embeddingModel;
    private final RetrievalProperties retrievalProperties;
    private final Neo4jClient neo4jClient;
    private final String label;
    private final String embeddingProperty;

    public CodeVectorIndex(VectorStore vectorStore, EmbeddingModel embeddingModel, RetrievalProperties retrievalProperties,
                           Neo4jClient neo4jClient, @Value("${spring.ai.vectorstore.neo4j.label}") String label,
                           @Value("${spring.ai.vectorstore.neo4j.embedding-property:embedding}") String embeddingProperty) {
        if (!LABEL.matcher(label).matches()) {
            throw new IllegalArgumentException("Invalid vector store label: " + label);
        }
        if (!LABEL.matcher(embeddingProperty).matches()) {
            throw new IllegalArgumentException("Invalid embedding property: " + embeddingProperty);
        }
        this.vectorStore = vectorStore;
        this.embeddingModel = embeddingModel;
        this.retrievalProperties = retrievalProperties;
        this.neo4jClient = neo4jClient;
        this.label = label;
        this.embeddingProperty = embeddingProperty;
    }

    /** Index behind every per-repository lookup (hashes, deletes, search). Idempotent, so safe on each start. */
    @Override
    public void afterPropertiesSet() {
        neo4jClient.query("CREATE INDEX code_embedding_repo IF NOT EXISTS FOR (e:%s) ON (e.`metadata.%s`)"
                .formatted(label, REPO_ID)).run();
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
        if (topK <= 0 || query == null || query.isBlank()) {
            return List.of();
        }
        List<Double> embedding = new ArrayList<>();
        for (float value : embeddingModel.embed(query)) {
            embedding.add((double) value);
        }
        return List.copyOf(neo4jClient.query("""
                        MATCH (e:%1$s) WHERE e.`metadata.%2$s` = $repoId
                        WITH e, vector.similarity.cosine(e.`%3$s`, $embedding) AS score
                        WHERE score >= $threshold
                        RETURN e.`metadata.%4$s` AS nodeId, e.`metadata.%5$s` AS kind, e.`metadata.%6$s` AS filePath,
                               e.`metadata.%7$s` AS startLine, e.`metadata.%8$s` AS endLine, e.text AS text, score
                        ORDER BY score DESC, nodeId
                        LIMIT $topK"""
                        .formatted(label, REPO_ID, embeddingProperty, NODE_ID, KIND, FILE_PATH, START_LINE, END_LINE))
                .bindAll(Map.of("repoId", repoId, "embedding", embedding,
                        "threshold", retrievalProperties.similarityThreshold(), "topK", topK))
                .fetch().all().stream()
                .map(CodeVectorIndex::toHit)
                .toList());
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

    static VectorHit toHit(Map<String, Object> row) {
        return new VectorHit(
                String.valueOf(row.get("nodeId")),
                GraphNodeKind.valueOf(String.valueOf(row.get("kind"))),
                String.valueOf(row.get("filePath")),
                ((Number) row.get("startLine")).intValue(),
                ((Number) row.get("endLine")).intValue(),
                row.get("score") == null ? 0.0 : ((Number) row.get("score")).doubleValue(),
                (String) row.get("text"));
    }
}
