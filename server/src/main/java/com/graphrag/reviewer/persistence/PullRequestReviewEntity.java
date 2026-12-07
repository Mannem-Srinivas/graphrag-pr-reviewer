package com.graphrag.reviewer.persistence;

import com.graphrag.reviewer.ai.RiskLevel;
import com.graphrag.reviewer.graph.ImpactSubgraph;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Audit record of one AI review of a pull request: outcome, timing, model and the impacted subgraph.
 *
 * <p>Impacted components and the graph snapshot are JSONB rather than child tables: they are always
 * read and written as a whole with their review and never queried by element, so normalising them
 * would add joins without enabling any query.
 */
@Entity
@Table(name = "pr_review")
public class PullRequestReviewEntity {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String repositoryId;

    @Column(nullable = false)
    private int prNumber;

    private String prTitle;

    private String headSha;
    private String deliveryId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TriggerSource triggerSource;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ReviewStatus status;

    @Enumerated(EnumType.STRING)
    private RiskLevel riskLevel;

    private String overallSummary;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private List<String> impactedComponents = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.JSON)
    private ImpactSubgraph graphSnapshot;

    private String modelName;
    private Long githubReviewId;
    private String githubReviewUrl;
    private Integer changedMethodsCount;
    private Integer llmAttempts;
    private Long retrievalMs;
    private Long llmMs;
    private Long totalMs;
    private String errorMessage;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    private Instant completedAt;

    @OneToMany(mappedBy = "review", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("filePath ASC, lineNumber ASC")
    private List<ReviewCommentEntity> comments = new ArrayList<>();

    protected PullRequestReviewEntity() {
    }

    public PullRequestReviewEntity(UUID id, String repositoryId, int prNumber, String prTitle, String headSha,
                                   String deliveryId, TriggerSource triggerSource) {
        this.id = id;
        this.repositoryId = repositoryId;
        this.prNumber = prNumber;
        this.prTitle = prTitle;
        this.headSha = headSha;
        this.deliveryId = deliveryId;
        this.triggerSource = triggerSource;
        this.status = ReviewStatus.PENDING;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public void markRunning() {
        this.status = ReviewStatus.RUNNING;
    }

    /** Title and head commit as fetched when the review ran (a webhook payload may already be stale). */
    public void recordPullRequest(String title, String headCommitSha) {
        this.prTitle = title;
        this.headSha = headCommitSha;
    }

    public void recordPublication(Long reviewId, String reviewUrl) {
        this.githubReviewId = reviewId;
        this.githubReviewUrl = reviewUrl;
    }

    public void recordRetrieval(ImpactSubgraph snapshot, int changedMethods, long retrievalMillis) {
        this.graphSnapshot = snapshot;
        this.changedMethodsCount = changedMethods;
        this.retrievalMs = retrievalMillis;
    }

    public void complete(RiskLevel risk, String summary, List<String> components, String model,
                         int attempts, long llmMillis, long totalMillis) {
        this.riskLevel = risk;
        this.overallSummary = summary;
        this.impactedComponents = new ArrayList<>(components);
        this.modelName = model;
        this.llmAttempts = attempts;
        this.llmMs = llmMillis;
        this.totalMs = totalMillis;
        this.status = ReviewStatus.COMPLETED;
        this.completedAt = Instant.now();
    }

    public void fail(String message, String model, Integer attempts, long totalMillis) {
        this.errorMessage = message;
        this.modelName = model;
        this.llmAttempts = attempts;
        this.totalMs = totalMillis;
        this.status = ReviewStatus.FAILED;
        this.completedAt = Instant.now();
    }

    public void addComment(ReviewCommentEntity comment) {
        comment.attachTo(this);
        comments.add(comment);
    }

    public UUID getId() { return id; }
    public String getRepositoryId() { return repositoryId; }
    public int getPrNumber() { return prNumber; }
    public String getPrTitle() { return prTitle; }
    public String getHeadSha() { return headSha; }
    public String getDeliveryId() { return deliveryId; }
    public TriggerSource getTriggerSource() { return triggerSource; }
    public ReviewStatus getStatus() { return status; }
    public RiskLevel getRiskLevel() { return riskLevel; }
    public String getOverallSummary() { return overallSummary; }
    public List<String> getImpactedComponents() { return List.copyOf(impactedComponents); }
    public ImpactSubgraph getGraphSnapshot() { return graphSnapshot; }
    public String getModelName() { return modelName; }
    public Long getGithubReviewId() { return githubReviewId; }
    public String getGithubReviewUrl() { return githubReviewUrl; }
    public Integer getChangedMethodsCount() { return changedMethodsCount; }
    public Integer getLlmAttempts() { return llmAttempts; }
    public Long getRetrievalMs() { return retrievalMs; }
    public Long getLlmMs() { return llmMs; }
    public Long getTotalMs() { return totalMs; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getCompletedAt() { return completedAt; }
    public List<ReviewCommentEntity> getComments() { return List.copyOf(comments); }
}
