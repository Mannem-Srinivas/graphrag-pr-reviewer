package com.graphrag.reviewer.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.graphrag.reviewer.IntegrationTest;
import com.graphrag.reviewer.ai.Category;
import com.graphrag.reviewer.ai.RiskLevel;
import com.graphrag.reviewer.ai.Severity;
import com.graphrag.reviewer.graph.GraphEdgeView;
import com.graphrag.reviewer.graph.GraphNodeKind;
import com.graphrag.reviewer.graph.GraphNodeView;
import com.graphrag.reviewer.graph.ImpactRole;
import com.graphrag.reviewer.graph.ImpactSubgraph;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

/** Flyway baseline + Hibernate validation + round trips through the JPA repositories. */
@IntegrationTest
class PersistenceIT {

    @Autowired
    private CodeRepositoryRepository repositories;

    @Autowired
    private IndexingJobRepository jobs;

    @Autowired
    private PullRequestReviewRepository reviews;

    @Autowired
    private WebhookDeliveryRepository deliveries;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void flywayAppliedBaseline() {
        Integer applied = jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success", Integer.class);
        assertThat(applied).isEqualTo(1);
    }

    @Test
    void indexingJobLifecycleAndSingleActiveJobPerRepository() {
        String repoId = "github:acme/jobs";
        repositories.save(new CodeRepositoryEntity(repoId, "https://github.com/acme/jobs", "acme", "jobs"));

        IndexingJobEntity job = new IndexingJobEntity(UUID.randomUUID(), repoId, null);
        job.start("main", "abc123");
        jobs.saveAndFlush(job);

        assertThatThrownBy(() -> jobs.saveAndFlush(new IndexingJobEntity(UUID.randomUUID(), repoId, "main")))
                .isInstanceOf(DataIntegrityViolationException.class);

        IndexingJobEntity running = jobs.findById(job.getId()).orElseThrow();
        running.succeed(new IndexingCounts(10, 9, 1, 12, 80, 80, 150, 120));
        jobs.saveAndFlush(running);

        IndexingJobEntity latest = jobs.findFirstByRepositoryIdOrderByCreatedAtDesc(repoId).orElseThrow();
        assertThat(latest.getStatus()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(latest.getCounts().resolvedCallEdges()).isEqualTo(120);
        assertThat(latest.getFinishedAt()).isNotNull();
        assertThat(jobs.existsByRepositoryIdAndStatusIn(repoId, List.of(JobStatus.PENDING, JobStatus.RUNNING))).isFalse();
    }

    @Test
    void reviewWithCommentsJsonAndSnapshotRoundTrips() {
        String repoId = "github:acme/reviews";
        repositories.save(new CodeRepositoryEntity(repoId, "https://github.com/acme/reviews", "acme", "reviews"));
        deliveries.save(new WebhookDeliveryEntity("delivery-1", "pull_request", "opened", "acme/reviews", 7,
                DeliveryStatus.RECEIVED));

        assertThatThrownBy(() -> deliveries.saveAndFlush(new WebhookDeliveryEntity("delivery-1", "pull_request",
                "synchronize", "acme/reviews", 7, DeliveryStatus.RECEIVED)))
                .isInstanceOf(DataIntegrityViolationException.class);

        ImpactSubgraph snapshot = new ImpactSubgraph(
                List.of(new GraphNodeView("m1", GraphNodeKind.METHOD, "place", "acme.OrderService.place()", "Order.java", 10, 20, ImpactRole.SEED),
                        new GraphNodeView("m2", GraphNodeKind.METHOD, "handle", "acme.Controller.handle()", "Ctl.java", 3, 9, ImpactRole.CALLER)),
                List.of(new GraphEdgeView("m2", "m1", "CALLS", true)),
                false);
        PullRequestReviewEntity review = new PullRequestReviewEntity(UUID.randomUUID(), repoId, 7, "Add orders", "def456",
                "delivery-1", TriggerSource.WEBHOOK);
        review.recordRetrieval(snapshot, 1, 42);
        review.addComment(new ReviewCommentEntity("Order.java", 12, Severity.WARNING, Category.EDGE_CASE,
                "Quantity is not validated", "Reject quantity <= 0", true));
        review.addComment(new ReviewCommentEntity("Ctl.java", 99, Severity.INFO, Category.MAINTAINABILITY,
                "Outside the diff", null, false));
        review.complete(RiskLevel.MEDIUM, "Adds order placement", List.of("OrderService", "Controller"),
                "gemini-3.5-flash-lite", 1, 900, 1200);
        review.recordPublication(555L, "https://github.com/acme/reviews/pull/7#pullrequestreview-555");
        reviews.saveAndFlush(review);

        PullRequestReviewEntity loaded = reviews.findWithCommentsById(review.getId()).orElseThrow();
        assertThat(loaded.getStatus()).isEqualTo(ReviewStatus.COMPLETED);
        assertThat(loaded.getPrTitle()).isEqualTo("Add orders");
        assertThat(loaded.getGithubReviewId()).isEqualTo(555L);
        assertThat(loaded.getImpactedComponents()).containsExactly("OrderService", "Controller");
        assertThat(loaded.getGraphSnapshot()).isEqualTo(snapshot);
        assertThat(loaded.getComments()).extracting(ReviewCommentEntity::getLineNumber).containsExactly(99, 12);

        assertThat(reviews.search(repoId, RiskLevel.MEDIUM, Instant.EPOCH, Instant.now().plusSeconds(60),
                PageRequest.of(0, 10)).getContent()).hasSize(1);
        assertThat(reviews.search(null, RiskLevel.CRITICAL, Instant.EPOCH, Instant.now().plusSeconds(60),
                PageRequest.of(0, 10)).getContent()).isEmpty();
    }
}
