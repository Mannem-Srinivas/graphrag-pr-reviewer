package com.graphrag.reviewer.controller;

import com.graphrag.reviewer.config.ReviewProperties;
import com.graphrag.reviewer.dto.ManualReviewRequest;
import com.graphrag.reviewer.dto.ReviewAcceptedResponse;
import com.graphrag.reviewer.github.GitHubRepoRef;
import com.graphrag.reviewer.persistence.TriggerSource;
import com.graphrag.reviewer.service.ReviewSubmitter;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import com.graphrag.reviewer.dto.InternalReviewRequest;
import com.graphrag.reviewer.dto.ReviewPreviewResponse;
import com.graphrag.reviewer.service.ReviewPreviewService;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Manual review endpoints for development: run the review pipeline on any PR number without a webhook.
 * Each call spends Gemini quota, so the controller only exists when
 * {@code app.review.internal-endpoints-enabled=true}; turn it off on any shared deployment.
 */
@RestController
@RequestMapping("/api/internal/reviews")
@ConditionalOnProperty(name = "app.review.internal-endpoints-enabled", havingValue = "true")
public class InternalReviewController {

    private final ReviewPreviewService previewService;
    private final ReviewSubmitter submitter;
    private final ReviewProperties properties;

    public InternalReviewController(ReviewPreviewService previewService, ReviewSubmitter submitter,
                                    ReviewProperties properties) {
        this.previewService = previewService;
        this.submitter = submitter;
        this.properties = properties;
    }

    /**
     * Runs the full asynchronous pipeline (as a webhook would) and stores the result. It is posted to
     * GitHub only when the request asks for it and publishing is enabled globally.
     */
    @PostMapping
    public ResponseEntity<ReviewAcceptedResponse> review(@Valid @RequestBody ManualReviewRequest request) {
        GitHubRepoRef repo = GitHubRepoRef.parse(request.repoUrl());
        UUID id = submitter.submit(repo, request.prNumber(), null, null, null, TriggerSource.MANUAL,
                request.publish() && properties.publishEnabled());
        return ResponseEntity.accepted()
                .location(URI.create("/api/reviews/" + id))
                .body(new ReviewAcceptedResponse("accepted", id));
    }

    /** Dry run: retrieves context and asks Gemini, but neither posts to GitHub nor stores the result. */
    @PostMapping("/preview")
    public ReviewPreviewResponse preview(@Valid @RequestBody InternalReviewRequest request) {
        return previewService.preview(request.repoUrl(), request.prNumber());
    }
}
