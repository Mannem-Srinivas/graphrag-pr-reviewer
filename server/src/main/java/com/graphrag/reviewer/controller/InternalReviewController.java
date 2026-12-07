package com.graphrag.reviewer.controller;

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

    public InternalReviewController(ReviewPreviewService previewService) {
        this.previewService = previewService;
    }

    /** Dry run: retrieves context and asks Gemini, but neither posts to GitHub nor stores the result. */
    @PostMapping("/preview")
    public ReviewPreviewResponse preview(@Valid @RequestBody InternalReviewRequest request) {
        return previewService.preview(request.repoUrl(), request.prNumber());
    }
}
