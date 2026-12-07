package com.graphrag.reviewer.ai;

import com.graphrag.reviewer.graph.GraphNodeKind;
import com.graphrag.reviewer.parser.ParsedRepository;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedMethod;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedType;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Brings a repository's embeddings in line with a freshly parsed snapshot, embedding only what changed.
 *
 * <p>Each chunk's hash covers its text <em>and</em> its line span. Including the location means a
 * method that merely moved (because code above it changed) is re-embedded too, so the line numbers in
 * its vector metadata — used for {@code filePath:line} citations — never go stale. Embedding runs
 * locally on the CPU, so that extra work costs milliseconds per method and no API quota.
 */
@Component
public class CodeEmbeddingSynchronizer {

    private static final Logger log = LoggerFactory.getLogger(CodeEmbeddingSynchronizer.class);

    /** How many chunks were embedded or removed. */
    public record SyncResult(int methodsEmbedded, int classesEmbedded, int unchanged, int deleted) {
    }

    private final CodeVectorIndex vectorIndex;

    public CodeEmbeddingSynchronizer(CodeVectorIndex vectorIndex) {
        this.vectorIndex = vectorIndex;
    }

    public SyncResult synchronize(String repoId, ParsedRepository parsed) {
        List<CodeChunk> chunks = new ArrayList<>();
        parsed.methods().forEach(m -> chunks.add(methodChunk(repoId, m)));
        parsed.types().forEach(t -> chunks.add(typeChunk(repoId, t)));

        Map<String, String> existing = vectorIndex.embeddedHashes(repoId);
        List<CodeChunk> changed = chunks.stream()
                .filter(c -> !c.contentHash().equals(existing.get(c.nodeId())))
                .toList();
        Set<String> current = new HashSet<>();
        chunks.forEach(c -> current.add(c.nodeId()));
        List<String> stale = existing.keySet().stream().filter(id -> !current.contains(id)).toList();

        vectorIndex.delete(stale);
        vectorIndex.upsert(changed);

        int methods = (int) changed.stream().filter(c -> c.kind() == GraphNodeKind.METHOD).count();
        SyncResult result = new SyncResult(methods, changed.size() - methods, chunks.size() - changed.size(), stale.size());
        log.info("Embeddings for {}: {} methods and {} classes embedded, {} unchanged, {} deleted",
                repoId, result.methodsEmbedded(), result.classesEmbedded(), result.unchanged(), result.deleted());
        return result;
    }

    static CodeChunk methodChunk(String repoId, ParsedMethod method) {
        String text = "// " + method.fqSignature() + "\n// " + method.filePath() + "\n" + method.sourceText();
        return new CodeChunk(method.id(), repoId, GraphNodeKind.METHOD, method.filePath(), method.startLine(),
                method.endLine(), text, hash(text, method.startLine(), method.endLine()));
    }

    static CodeChunk typeChunk(String repoId, ParsedType type) {
        String text = "// " + type.filePath() + "\n" + type.embeddingText();
        return new CodeChunk(type.id(), repoId, GraphNodeKind.CLASS, type.filePath(), type.startLine(),
                type.endLine(), text, hash(text, type.startLine(), type.endLine()));
    }

    static String hash(String text, int startLine, int endLine) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(text.getBytes(StandardCharsets.UTF_8));
            digest.update(("@" + startLine + "-" + endLine).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
