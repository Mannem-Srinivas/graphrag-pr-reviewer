package com.graphrag.reviewer.service;

import com.graphrag.reviewer.ai.RiskLevel;
import com.graphrag.reviewer.dto.PageResponse;
import com.graphrag.reviewer.dto.ReviewDetailResponse;
import com.graphrag.reviewer.dto.ReviewGraphResponse;
import com.graphrag.reviewer.dto.ReviewSummaryResponse;
import com.graphrag.reviewer.exception.ResourceNotFoundException;
import com.graphrag.reviewer.persistence.PullRequestReviewRepository;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side of reviews for the dashboard. */
@Service
@Transactional(readOnly = true)
public class ReviewQueryService {

    /** Upper bound for "no end date"; far enough ahead, and still a valid PostgreSQL timestamp. */
    private static final Instant FAR_FUTURE = Instant.parse("9999-01-01T00:00:00Z");
    private static final int MAX_PAGE_SIZE = 100;

    private final PullRequestReviewRepository reviews;

    public ReviewQueryService(PullRequestReviewRepository reviews) {
        this.reviews = reviews;
    }

    public PageResponse<ReviewSummaryResponse> search(String repositoryId, RiskLevel risk, Instant from, Instant to,
                                                      int page, int size) {
        PageRequest pageRequest = PageRequest.of(Math.max(0, page), Math.clamp(size, 1, MAX_PAGE_SIZE));
        String repo = repositoryId == null || repositoryId.isBlank() ? null : repositoryId;
        return PageResponse.from(reviews.search(repo, risk, from == null ? Instant.EPOCH : from,
                to == null ? FAR_FUTURE : to, pageRequest), ReviewSummaryResponse::from);
    }

    public ReviewDetailResponse get(UUID id) {
        return reviews.findWithCommentsById(id).map(ReviewDetailResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("Review " + id + " not found"));
    }

    public ReviewGraphResponse graph(UUID id) {
        return reviews.findById(id).map(r -> ReviewGraphResponse.from(r.getGraphSnapshot()))
                .orElseThrow(() -> new ResourceNotFoundException("Review " + id + " not found"));
    }
}
