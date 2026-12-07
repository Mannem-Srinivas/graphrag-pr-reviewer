package com.graphrag.reviewer.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * Limits and scope for repository indexing, bound from {@code app.indexing.*}. The caps protect a
 * small free-tier deployment from a huge or hostile archive (zip bombs, generated sources).
 *
 * @param sourceRoots     directories whose {@code *.java} files are indexed, matched at any depth (multi-module builds)
 * @param maxFiles        files beyond this count are ignored and the job reports truncation
 * @param maxFileSize     larger files (usually generated code) are skipped
 * @param maxArchiveSize  download is aborted beyond this size
 * @param maxExtractedSize total uncompressed bytes allowed out of the archive
 * @param writeBatchSize  rows per {@code UNWIND} batch when writing the graph
 */
@Validated
@ConfigurationProperties("app.indexing")
public record IndexingProperties(
        @NotEmpty List<String> sourceRoots,
        @Min(1) int maxFiles,
        @NotNull DataSize maxFileSize,
        @NotNull DataSize maxArchiveSize,
        @NotNull DataSize maxExtractedSize,
        @Min(1) int writeBatchSize) {
}
