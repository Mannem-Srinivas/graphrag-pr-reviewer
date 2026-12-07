package com.graphrag.reviewer.graph;

import com.graphrag.reviewer.config.IndexingProperties;
import com.graphrag.reviewer.parser.ParsedRepository;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedCall;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedFile;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedImport;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedMethod;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedType;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedTypeEdge;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Component;

/**
 * Replaces one repository's code graph with a freshly parsed snapshot using batched {@code UNWIND} Cypher.
 *
 * <p>Each statement sends up to {@code writeBatchSize} rows in one round trip instead of one
 * transaction per node, which is the difference between seconds and many minutes for a mid-sized
 * repository. Node writes are {@code MERGE} on the deterministic id, so unchanged nodes keep their
 * identity (and their embeddings stay valid). The sequence is:
 * <ol>
 *   <li>drop every relationship between this repository's nodes (structure is cheap to recreate and
 *       this removes edges to methods that moved or were deleted);</li>
 *   <li>delete nodes that no longer exist in the snapshot;</li>
 *   <li>upsert files, classes and methods, recreating containment edges;</li>
 *   <li>recreate {@code CALLS}, {@code EXTENDS}/{@code IMPLEMENTS} and {@code IMPORTS}.</li>
 * </ol>
 * Statements run as separate auto-commit transactions to keep memory flat on the database. A review
 * running in the middle of a re-index may see a partial graph; that is acceptable because the graph is
 * derived data and the next review sees the complete one.
 */
@Component
public class GraphWriter {

    private final Neo4jClient neo4jClient;
    private final int batchSize;

    public GraphWriter(Neo4jClient neo4jClient, IndexingProperties properties) {
        this.neo4jClient = neo4jClient;
        this.batchSize = properties.writeBatchSize();
    }

    public void replaceRepositoryGraph(RepositoryNode repository, ParsedRepository parsed) {
        String repoId = repository.id();
        upsertRepository(repository);

        neo4jClient.query("MATCH (:Repository {id: $repoId})-[r:HAS_FILE]->() DELETE r").bind(repoId).to("repoId").run();
        neo4jClient.query("MATCH (n:File|Class|Method {repoId: $repoId})-[r]->() DELETE r").bind(repoId).to("repoId").run();

        deleteStale("File", repoId, parsed.files().stream().map(ParsedFile::id).toList());
        deleteStale("Class", repoId, parsed.types().stream().map(ParsedType::id).toList());
        deleteStale("Method", repoId, parsed.methods().stream().map(ParsedMethod::id).toList());

        writeBatches(parsed.files(), file -> Map.of(
                "id", file.id(), "path", file.path(), "packageName", file.packageName(), "contentHash", file.contentHash()), """
                UNWIND $rows AS row
                MATCH (r:Repository {id: $repoId})
                MERGE (f:File {id: row.id})
                SET f.repoId = $repoId, f.path = row.path, f.packageName = row.packageName, f.contentHash = row.contentHash
                CREATE (r)-[:HAS_FILE]->(f)""", repoId);

        writeBatches(parsed.types(), GraphWriter::typeRow, """
                UNWIND $rows AS row
                MATCH (f:File {id: row.fileId})
                MERGE (c:Class {id: row.id})
                SET c.repoId = $repoId, c.filePath = row.filePath, c.name = row.name, c.fullName = row.fullName,
                    c.kind = row.kind, c.annotations = row.annotations, c.startLine = row.startLine,
                    c.endLine = row.endLine, c.contentHash = row.contentHash
                CREATE (f)-[:DECLARES]->(c)""", repoId);

        writeBatches(parsed.methods(), GraphWriter::methodRow, """
                UNWIND $rows AS row
                MATCH (c:Class {id: row.classId})
                MERGE (m:Method {id: row.id})
                SET m.repoId = $repoId, m.filePath = row.filePath, m.name = row.name, m.signature = row.signature,
                    m.fqSignature = row.fqSignature, m.returnType = row.returnType, m.parameters = row.parameters,
                    m.annotations = row.annotations, m.startLine = row.startLine, m.endLine = row.endLine,
                    m.contentHash = row.contentHash, m.summary = row.summary
                CREATE (c)-[:HAS_METHOD]->(m)""", repoId);

        writeBatches(parsed.calls(), GraphWriter::callRow, """
                UNWIND $rows AS row
                MATCH (a:Method {id: row.from}), (b:Method {id: row.to})
                CREATE (a)-[:CALLS {resolved: row.resolved}]->(b)""", repoId);

        List<ParsedTypeEdge> extendsEdges = parsed.typeEdges().stream().filter(e -> e.type().equals("EXTENDS")).toList();
        List<ParsedTypeEdge> implementsEdges = parsed.typeEdges().stream().filter(e -> e.type().equals("IMPLEMENTS")).toList();
        writeBatches(extendsEdges, GraphWriter::typeEdgeRow, """
                UNWIND $rows AS row
                MATCH (a:Class {id: row.from}), (b:Class {id: row.to})
                CREATE (a)-[:EXTENDS]->(b)""", repoId);
        writeBatches(implementsEdges, GraphWriter::typeEdgeRow, """
                UNWIND $rows AS row
                MATCH (a:Class {id: row.from}), (b:Class {id: row.to})
                CREATE (a)-[:IMPLEMENTS]->(b)""", repoId);

        writeBatches(parsed.imports(), GraphWriter::importRow, """
                UNWIND $rows AS row
                MATCH (a:File {id: row.from}), (b:File {id: row.to})
                CREATE (a)-[:IMPORTS]->(b)""", repoId);
    }

    private void upsertRepository(RepositoryNode repository) {
        Map<String, Object> params = new HashMap<>();
        params.put("id", repository.id());
        params.put("url", repository.url());
        params.put("owner", repository.owner());
        params.put("name", repository.name());
        params.put("defaultBranch", repository.defaultBranch());
        params.put("lastCommitSha", repository.lastCommitSha());
        params.put("lastIndexedAt", repository.lastIndexedAt() == null ? null
                : repository.lastIndexedAt().atZone(ZoneOffset.UTC));
        neo4jClient.query("""
                MERGE (r:Repository {id: $id})
                SET r.url = $url, r.owner = $owner, r.name = $name, r.defaultBranch = $defaultBranch,
                    r.lastCommitSha = $lastCommitSha, r.lastIndexedAt = $lastIndexedAt""")
                .bindAll(params)
                .run();
    }

    private void deleteStale(String label, String repoId, List<String> keepIds) {
        neo4jClient.query("MATCH (n:%s {repoId: $repoId}) WHERE NOT n.id IN $keep DETACH DELETE n".formatted(label))
                .bindAll(Map.of("repoId", repoId, "keep", keepIds))
                .run();
    }

    private <T> void writeBatches(List<T> items, Function<T, Map<String, Object>> toRow, String cypher, String repoId) {
        for (int from = 0; from < items.size(); from += batchSize) {
            List<Map<String, Object>> rows = items.subList(from, Math.min(from + batchSize, items.size())).stream()
                    .map(toRow)
                    .toList();
            neo4jClient.query(cypher).bindAll(Map.of("rows", rows, "repoId", repoId)).run();
        }
    }

    private static Map<String, Object> typeRow(ParsedType type) {
        Map<String, Object> row = new HashMap<>();
        row.put("id", type.id());
        row.put("fileId", type.fileId());
        row.put("filePath", type.filePath());
        row.put("name", type.name());
        row.put("fullName", type.fullName());
        row.put("kind", type.kind().name());
        row.put("annotations", type.annotations());
        row.put("startLine", type.startLine());
        row.put("endLine", type.endLine());
        row.put("contentHash", type.contentHash());
        return row;
    }

    private static Map<String, Object> methodRow(ParsedMethod method) {
        Map<String, Object> row = new HashMap<>();
        row.put("id", method.id());
        row.put("classId", method.classId());
        row.put("filePath", method.filePath());
        row.put("name", method.name());
        row.put("signature", method.signature());
        row.put("fqSignature", method.fqSignature());
        row.put("returnType", method.returnType());
        row.put("parameters", method.parameters());
        row.put("annotations", method.annotations());
        row.put("startLine", method.startLine());
        row.put("endLine", method.endLine());
        row.put("contentHash", method.contentHash());
        row.put("summary", method.summary());
        return row;
    }

    private static Map<String, Object> callRow(ParsedCall call) {
        return Map.of("from", call.fromMethodId(), "to", call.toMethodId(), "resolved", call.resolved());
    }

    private static Map<String, Object> typeEdgeRow(ParsedTypeEdge edge) {
        return Map.of("from", edge.fromClassId(), "to", edge.toClassId());
    }

    private static Map<String, Object> importRow(ParsedImport edge) {
        return Map.of("from", edge.fromFileId(), "to", edge.toFileId());
    }
}
