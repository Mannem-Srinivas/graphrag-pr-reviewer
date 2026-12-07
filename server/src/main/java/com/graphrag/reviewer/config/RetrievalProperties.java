package com.graphrag.reviewer.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Tuning knobs for hybrid (vector + graph) retrieval, bound from {@code app.retrieval.*}.
 *
 * <p>Validated at startup so a bad value fails fast instead of producing an oversized prompt or an
 * unbounded traversal at review time.
 *
 * @param topK               vector hits per query
 * @param graphHops          relationship hops expanded around each seed (1–2)
 * @param maxGraphRows       row cap per traversal category
 * @param similarityThreshold minimum cosine similarity (0 accepts every hit)
 */
@Validated
@ConfigurationProperties("app.retrieval")
public record RetrievalProperties(
        @Min(1) @Max(50) int topK,
        @Min(1) @Max(2) int graphHops,
        @Min(1) @Max(2000) int maxGraphRows,
        @DecimalMin("0.0") @DecimalMax("1.0") double similarityThreshold) {
}
