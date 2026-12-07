package com.graphrag.reviewer.persistence;

import com.graphrag.reviewer.ai.Category;
import com.graphrag.reviewer.ai.Severity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * One comment produced by a review. {@code postedInline} records whether it was posted on its line, or
 * moved into the review body because the line was outside the PR's changed hunks.
 */
@Entity
@Table(name = "review_comment")
public class ReviewCommentEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "review_id", nullable = false)
    private PullRequestReviewEntity review;

    @Column(nullable = false)
    private String filePath;

    @Column(nullable = false)
    private int lineNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Severity severity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Category category;

    @Column(nullable = false)
    private String issueDescription;

    private String suggestedFix;

    @Column(nullable = false)
    private boolean postedInline;

    protected ReviewCommentEntity() {
    }

    public ReviewCommentEntity(String filePath, int lineNumber, Severity severity, Category category,
                               String issueDescription, String suggestedFix, boolean postedInline) {
        this.filePath = filePath;
        this.lineNumber = lineNumber;
        this.severity = severity;
        this.category = category;
        this.issueDescription = issueDescription;
        this.suggestedFix = suggestedFix;
        this.postedInline = postedInline;
    }

    void attachTo(PullRequestReviewEntity owner) {
        this.review = owner;
    }

    public Long getId() { return id; }
    public String getFilePath() { return filePath; }
    public int getLineNumber() { return lineNumber; }
    public Severity getSeverity() { return severity; }
    public Category getCategory() { return category; }
    public String getIssueDescription() { return issueDescription; }
    public String getSuggestedFix() { return suggestedFix; }
    public boolean isPostedInline() { return postedInline; }
}
