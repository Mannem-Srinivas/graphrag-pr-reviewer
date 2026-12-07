package com.graphrag.reviewer.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Fails startup if the embedding model's output size differs from the Neo4j vector index dimension.
 *
 * <p>A Neo4j vector index has a fixed dimension. If someone swaps the local model (say, to a 768-dim
 * one) without changing {@code spring.ai.vectorstore.neo4j.embedding-dimension}, writes would fail —
 * or worse, an index rebuilt at the new size would silently hold vectors from two models. Checking
 * once at startup turns that into an immediate, explicit error.
 */
@Component
public class EmbeddingDimensionVerifier implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingDimensionVerifier.class);

    private final EmbeddingModel embeddingModel;
    private final int indexDimension;

    public EmbeddingDimensionVerifier(
            EmbeddingModel embeddingModel,
            @Value("${spring.ai.vectorstore.neo4j.embedding-dimension}") int indexDimension) {
        this.embeddingModel = embeddingModel;
        this.indexDimension = indexDimension;
    }

    @Override
    public void afterPropertiesSet() {
        int modelDimension = embeddingModel.dimensions();
        if (modelDimension != indexDimension) {
            throw new IllegalStateException("Embedding model produces " + modelDimension
                    + "-dimensional vectors but the Neo4j vector index is configured for " + indexDimension
                    + " (spring.ai.vectorstore.neo4j.embedding-dimension).");
        }
        log.info("Embedding model dimension {} matches the vector index", modelDimension);
    }
}
