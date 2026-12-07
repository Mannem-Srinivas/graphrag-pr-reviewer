package com.graphrag.reviewer.controller;

import com.graphrag.reviewer.ai.RiskLevel;
import com.graphrag.reviewer.dto.PageResponse;
import com.graphrag.reviewer.dto.ReviewDetailResponse;
import com.graphrag.reviewer.dto.ReviewGraphResponse;
import com.graphrag.reviewer.dto.ReviewSummaryResponse;
import com.graphrag.reviewer.service.ReviewQueryService;
import java.time.Instant;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Review audit log for the dashboard. */
@RestController
@RequestMapping("/api/reviews")
public class ReviewController {

    private final ReviewQueryService reviews;

    public ReviewController(ReviewQueryService reviews) {
        this.reviews = reviews;
    }

    @GetMapping
    public PageResponse<ReviewSummaryResponse> list(
            @RequestParam(required = false) String repositoryId,
            @RequestParam(required = false) RiskLevel risk,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return reviews.search(repositoryId, risk, from, to, page, size);
    }

    @GetMapping("/{id}")
    public ReviewDetailResponse get(@PathVariable UUID id) {
        return reviews.get(id);
    }

    /** The impacted subgraph captured when the review ran, for the dependency visualizer. */
    @GetMapping("/{id}/graph")
    public ReviewGraphResponse graph(@PathVariable UUID id) {
        return reviews.graph(id);
    }
}
