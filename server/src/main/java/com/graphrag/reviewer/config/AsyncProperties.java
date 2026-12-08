package com.graphrag.reviewer.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Sizes of the bounded executors, bound from {@code app.async.*}: background indexing and reviews, and
 * {@code web}, which writes streamed (SSE) responses for Spring MVC.
 */
@Validated
@ConfigurationProperties("app.async")
public record AsyncProperties(@NotNull @Valid Pool indexing, @NotNull @Valid Pool review, @NotNull @Valid Pool web) {

    public record Pool(@Min(1) int coreSize, @Min(1) int maxSize, @Min(0) int queueCapacity) {
    }
}
