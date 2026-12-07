package com.graphrag.reviewer.parser;

import com.graphrag.reviewer.graph.ClassKind;
import java.util.List;

/**
 * Everything the indexer extracted from one repository snapshot, ready to be written to the graph.
 * All ids are the deterministic graph node ids.
 */
public record ParsedRepository(
        List<ParsedFile> files,
        List<ParsedType> types,
        List<ParsedMethod> methods,
        List<ParsedCall> calls,
        List<ParsedTypeEdge> typeEdges,
        List<ParsedImport> imports,
        List<SkippedFile> skippedFiles) {

    public record ParsedFile(String id, String path, String packageName, String contentHash) {
    }

    /**
     * @param embeddingText compact description of the type (header, Javadoc, member signatures) for its embedding
     */
    public record ParsedType(
            String id,
            String fileId,
            String filePath,
            String name,
            String fullName,
            ClassKind kind,
            List<String> annotations,
            int startLine,
            int endLine,
            String contentHash,
            String embeddingText) {
    }

    /**
     * @param sourceText original source of the method (with Javadoc), used as its embedding text
     */
    public record ParsedMethod(
            String id,
            String classId,
            String filePath,
            String name,
            String signature,
            String fqSignature,
            String returnType,
            List<String> parameters,
            List<String> annotations,
            int startLine,
            int endLine,
            String contentHash,
            String summary,
            String sourceText) {
    }

    /** @param resolved {@code true} when the symbol solver identified the exact target */
    public record ParsedCall(String fromMethodId, String toMethodId, boolean resolved) {
    }

    /** @param type {@code EXTENDS} or {@code IMPLEMENTS} */
    public record ParsedTypeEdge(String fromClassId, String toClassId, String type) {
    }

    public record ParsedImport(String fromFileId, String toFileId) {
    }

    public record SkippedFile(String path, String reason) {
    }

    public long resolvedCallCount() {
        return calls.stream().filter(ParsedCall::resolved).count();
    }
}
