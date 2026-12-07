package com.graphrag.reviewer.ai;

import com.graphrag.reviewer.graph.GraphNodeKind;

/**
 * Text of one method or class to embed, plus the location metadata that links its vector back to the graph.
 *
 * @param nodeId      id of the {@code (:Method)} or {@code (:Class)} node; also used as the embedding document id
 * @param contentHash hash of {@code text}; stored with the embedding so unchanged code is not re-embedded
 */
public record CodeChunk(
        String nodeId,
        String repoId,
        GraphNodeKind kind,
        String filePath,
        int startLine,
        int endLine,
        String text,
        String contentHash) {
}
