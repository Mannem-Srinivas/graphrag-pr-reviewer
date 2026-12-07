package com.graphrag.reviewer.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.ai.transformers.TransformersEmbeddingModel;

/**
 * Runs the real local ONNX model (no Docker, no API key). The model is downloaded once on first run
 * and cached in the same directory the application uses.
 */
class LocalEmbeddingModelTest {

    private static TransformersEmbeddingModel model;

    @BeforeAll
    static void loadModel() throws Exception {
        model = new TransformersEmbeddingModel();
        model.setResourceCacheDirectory(
                Path.of(System.getProperty("user.home"), ".cache", "graphrag-pr-reviewer", "onnx").toString());
        model.afterPropertiesSet();
    }

    @Test
    void producesThe384DimensionalVectorsTheIndexExpects() {
        assertThat(model.dimensions()).isEqualTo(384);
        assertThat(model.embed("public void charge(BigDecimal amount)")).hasSize(384);

        new EmbeddingDimensionVerifier(model, 384).afterPropertiesSet();
        assertThatThrownBy(() -> new EmbeddingDimensionVerifier(model, 768).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("384")
                .hasMessageContaining("768");
    }

    @Test
    void similarCodeIsCloserThanUnrelatedCode() {
        float[] query = model.embed("charge the customer's credit card");
        float[] payment = model.embed("public Receipt charge(BigDecimal amount) { creditCardGateway.authorize(card, amount); }");
        float[] email = model.embed("public void sendWelcomeEmail(String address) { smtp.send(address, \"Welcome!\"); }");

        assertThat(cosine(query, payment)).isGreaterThan(cosine(query, email));
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }
}
