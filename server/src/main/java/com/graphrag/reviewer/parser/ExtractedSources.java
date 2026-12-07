package com.graphrag.reviewer.parser;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * Java sources taken out of a repository archive.
 *
 * @param root            directory holding the extracted files (archive's top-level folder removed)
 * @param javaFiles       repository-relative paths ({@code /}-separated) of the files to parse, sorted
 * @param sourceRootDirs  absolute source root directories, used by the symbol solver to resolve types
 * @param skippedTooLarge files ignored because they exceed the per-file size limit
 * @param truncated       {@code true} when more files matched than the configured maximum
 */
public record ExtractedSources(
        Path root,
        List<String> javaFiles,
        Set<Path> sourceRootDirs,
        int skippedTooLarge,
        boolean truncated) {
}
