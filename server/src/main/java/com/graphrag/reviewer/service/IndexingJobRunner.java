package com.graphrag.reviewer.service;

import com.graphrag.reviewer.ai.CodeEmbeddingSynchronizer;
import com.graphrag.reviewer.config.AsyncConfig;
import com.graphrag.reviewer.config.CorrelationIdFilter;
import com.graphrag.reviewer.config.IndexingProperties;
import com.graphrag.reviewer.github.GitHubClient;
import com.graphrag.reviewer.github.GitHubRepoRef;
import com.graphrag.reviewer.graph.GraphWriter;
import com.graphrag.reviewer.graph.RepositoryNode;
import com.graphrag.reviewer.parser.ExtractedSources;
import com.graphrag.reviewer.parser.JavaSourceParser;
import com.graphrag.reviewer.parser.ParsedRepository;
import com.graphrag.reviewer.parser.SourceArchiveExtractor;
import com.graphrag.reviewer.persistence.CodeRepositoryRepository;
import com.graphrag.reviewer.persistence.IndexingCounts;
import com.graphrag.reviewer.persistence.IndexingJobEntity;
import com.graphrag.reviewer.persistence.IndexingJobRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * Runs one indexing job on the bounded indexing executor: resolve ref → download zipball → extract →
 * parse → write graph → sync embeddings → record counts.
 *
 * <p>The commit SHA is resolved first and used for the download, so the graph, the embeddings and the
 * job record all describe one exact snapshot even if the branch moves during indexing. Any failure marks
 * the job {@code FAILED} with a readable message and whatever counts were reached; the temporary
 * directory is always deleted.
 */
@Service
public class IndexingJobRunner {

    private static final Logger log = LoggerFactory.getLogger(IndexingJobRunner.class);

    private final IndexingJobRepository jobs;
    private final CodeRepositoryRepository repositories;
    private final GitHubClient gitHub;
    private final SourceArchiveExtractor extractor;
    private final JavaSourceParser parser;
    private final GraphWriter graphWriter;
    private final CodeEmbeddingSynchronizer embeddings;
    private final IndexingProperties properties;

    public IndexingJobRunner(IndexingJobRepository jobs, CodeRepositoryRepository repositories, GitHubClient gitHub,
                             SourceArchiveExtractor extractor, JavaSourceParser parser, GraphWriter graphWriter,
                             CodeEmbeddingSynchronizer embeddings, IndexingProperties properties) {
        this.jobs = jobs;
        this.repositories = repositories;
        this.gitHub = gitHub;
        this.extractor = extractor;
        this.parser = parser;
        this.graphWriter = graphWriter;
        this.embeddings = embeddings;
        this.properties = properties;
    }

    @Async(AsyncConfig.INDEXING_EXECUTOR)
    public void run(UUID jobId, GitHubRepoRef repo) {
        MDC.put(CorrelationIdFilter.MDC_KEY, "index-" + jobId);
        IndexingJobEntity job = jobs.findById(jobId).orElseThrow();
        IndexingCounts counts = IndexingCounts.zero();
        Path workDir = null;
        long started = System.nanoTime();
        try {
            String branch = job.getBranch() != null ? job.getBranch() : gitHub.getRepository(repo).defaultBranch();
            String sha = gitHub.resolveCommitSha(repo, branch);
            job.start(branch, sha);
            jobs.save(job);
            log.info("Indexing {} at {} ({})", repo.fullName(), branch, sha);

            workDir = Files.createTempDirectory("graphrag-index-");
            Path zip = workDir.resolve("repository.zip");
            gitHub.downloadZipball(repo, sha, zip, properties.maxArchiveSize().toBytes());
            ExtractedSources sources = extractor.extract(zip, workDir.resolve("sources"));
            Files.delete(zip);
            if (sources.truncated()) {
                log.warn("{} has more than {} Java files; only the first {} are indexed",
                        repo.fullName(), properties.maxFiles(), properties.maxFiles());
            }
            counts = new IndexingCounts(sources.javaFiles().size() + sources.skippedTooLarge(), 0,
                    sources.skippedTooLarge(), 0, 0, 0, 0, 0);

            ParsedRepository parsed = parser.parse(repo.repositoryId(), sources);
            counts = new IndexingCounts(counts.filesTotal(), parsed.files().size(),
                    sources.skippedTooLarge() + parsed.skippedFiles().size(), parsed.types().size(),
                    parsed.methods().size(), 0, parsed.calls().size(), (int) parsed.resolvedCallCount());

            Instant indexedAt = Instant.now();
            graphWriter.replaceRepositoryGraph(new RepositoryNode(repo.repositoryId(), repo.htmlUrl(), repo.owner(),
                    repo.name(), branch, indexedAt, sha), parsed);
            CodeEmbeddingSynchronizer.SyncResult sync = embeddings.synchronize(repo.repositoryId(), parsed);
            counts = new IndexingCounts(counts.filesTotal(), counts.filesParsed(), counts.filesSkipped(),
                    counts.classes(), counts.methods(), sync.methodsEmbedded(), counts.callEdges(),
                    counts.resolvedCallEdges());

            job.succeed(counts);
            jobs.save(job);
            repositories.findById(repo.repositoryId()).ifPresent(entity -> {
                entity.recordIndexed(branch, sha, indexedAt);
                repositories.save(entity);
            });
            log.info("Indexed {} in {} ms: {}", repo.fullName(), (System.nanoTime() - started) / 1_000_000, counts);
        } catch (Exception e) {
            log.error("Indexing job {} failed", jobId, e);
            job.fail(describe(e), counts);
            jobs.save(job);
        } finally {
            deleteQuietly(workDir);
            MDC.remove(CorrelationIdFilter.MDC_KEY);
        }
    }

    private static String describe(Exception e) {
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return message.length() > 1000 ? message.substring(0, 1000) : message;
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        } catch (IOException e) {
            log.warn("Could not delete temporary directory {}", dir, e);
        }
    }
}
