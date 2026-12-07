package com.graphrag.reviewer.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.graphrag.reviewer.graph.GraphNodeKind;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

class CodeVectorIndexTest {

    @Test
    void documentIdAndNodeIdMetadataAreTheGraphNodeId() {
        CodeChunk chunk = new CodeChunk("github:a/b:x.Y.z()", "github:a/b", GraphNodeKind.METHOD, "src/Y.java", 4, 9, "void z() {}", "hash-1");

        Document document = CodeVectorIndex.toDocument(chunk);

        assertThat(document.getId()).isEqualTo("github:a/b:x.Y.z()");
        assertThat(document.getText()).isEqualTo("void z() {}");
        assertThat(document.getMetadata())
                .containsEntry(CodeVectorIndex.NODE_ID, "github:a/b:x.Y.z()")
                .containsEntry(CodeVectorIndex.REPO_ID, "github:a/b")
                .containsEntry(CodeVectorIndex.KIND, "METHOD")
                .containsEntry(CodeVectorIndex.FILE_PATH, "src/Y.java")
                .containsEntry(CodeVectorIndex.START_LINE, 4)
                .containsEntry(CodeVectorIndex.END_LINE, 9)
                .containsEntry(CodeVectorIndex.CONTENT_HASH, "hash-1");
    }

    @Test
    void hitReadsNeo4jLongMetadataBack() {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put(CodeVectorIndex.NODE_ID, "n1");
        metadata.put(CodeVectorIndex.KIND, "CLASS");
        metadata.put(CodeVectorIndex.FILE_PATH, "A.java");
        metadata.put(CodeVectorIndex.START_LINE, 3L);   // Neo4j returns integers as Long
        metadata.put(CodeVectorIndex.END_LINE, 30L);
        Document document = Document.builder().id("n1").text("class A {}").metadata(metadata).score(0.87).build();

        VectorHit hit = CodeVectorIndex.toHit(document);

        assertThat(hit).isEqualTo(new VectorHit("n1", GraphNodeKind.CLASS, "A.java", 3, 30, 0.87, "class A {}"));
    }
}
