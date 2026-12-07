package com.graphrag.reviewer.parser;

import com.graphrag.reviewer.config.IndexingProperties;
import com.graphrag.reviewer.github.ArchiveTooLargeException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.springframework.stereotype.Component;

/**
 * Extracts only the Java sources we index from a GitHub zipball.
 *
 * <p>The archive is untrusted input, so extraction is defensive:
 * <ul>
 *   <li><b>Zip slip</b> — every entry path is normalised and must stay inside the target directory.</li>
 *   <li><b>Zip bombs</b> — the uncompressed total is counted while streaming and capped, and oversized
 *       single files are skipped; declared sizes in the archive are not trusted.</li>
 *   <li><b>Scope</b> — only {@code *.java} under a configured source root is written to disk, so
 *       tests, generated code and non-Java content never reach the parser.</li>
 * </ul>
 * GitHub wraps everything in one {@code owner-repo-sha/} folder; it is stripped so stored paths match
 * the paths GitHub reports in pull request diffs.
 */
@Component
public class SourceArchiveExtractor {

    private final IndexingProperties properties;

    public SourceArchiveExtractor(IndexingProperties properties) {
        this.properties = properties;
    }

    public ExtractedSources extract(Path zipFile, Path targetDir) throws IOException {
        Path root = targetDir.toAbsolutePath().normalize();
        Files.createDirectories(root);
        long maxFileBytes = properties.maxFileSize().toBytes();
        long maxTotalBytes = properties.maxExtractedSize().toBytes();
        List<String> files = new ArrayList<>();
        Set<Path> sourceRoots = new LinkedHashSet<>();
        int skippedTooLarge = 0;
        boolean truncated = false;
        long totalBytes = 0;

        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(zipFile))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String relative = stripTopFolder(entry.getName());
                if (relative == null || !isIndexedJavaFile(relative)) {
                    continue;
                }
                if (files.size() >= properties.maxFiles()) {
                    truncated = true;
                    continue;
                }
                Path destination = root.resolve(relative).normalize();
                if (!destination.startsWith(root)) {
                    throw new IOException("Archive entry escapes the extraction directory: " + entry.getName());
                }
                Files.createDirectories(destination.getParent());
                long written = copyBounded(zip, destination, maxFileBytes);
                if (written < 0) {
                    Files.deleteIfExists(destination);
                    skippedTooLarge++;
                    continue;
                }
                totalBytes += written;
                if (totalBytes > maxTotalBytes) {
                    throw new ArchiveTooLargeException("Extracted sources exceed the "
                            + properties.maxExtractedSize().toMegabytes() + " MB limit");
                }
                files.add(relative);
                sourceRoots.add(root.resolve(sourceRootPrefix(relative)).normalize());
            }
        }
        files.sort(String::compareTo);
        return new ExtractedSources(root, List.copyOf(files), Set.copyOf(sourceRoots), skippedTooLarge, truncated);
    }

    boolean isIndexedJavaFile(String path) {
        if (!path.endsWith(".java") || path.endsWith("package-info.java") || path.endsWith("module-info.java")) {
            return false;
        }
        return properties.sourceRoots().stream().anyMatch(r -> path.startsWith(r + "/") || path.contains("/" + r + "/"));
    }

    /** The part of {@code path} up to and including the first matching source root. */
    String sourceRootPrefix(String path) {
        for (String r : properties.sourceRoots()) {
            if (path.startsWith(r + "/")) {
                return r;
            }
            int index = path.indexOf("/" + r + "/");
            if (index >= 0) {
                return path.substring(0, index + 1 + r.length());
            }
        }
        throw new IllegalArgumentException("Not under a source root: " + path);
    }

    static String stripTopFolder(String entryName) {
        String name = entryName.replace('\\', '/');
        int slash = name.indexOf('/');
        if (slash < 0 || slash == name.length() - 1) {
            return null;
        }
        String relative = name.substring(slash + 1);
        return relative.isBlank() ? null : relative;
    }

    /** Copies at most {@code maxBytes}; returns bytes written, or -1 if the entry was larger. */
    private static long copyBounded(InputStream in, Path destination, long maxBytes) throws IOException {
        byte[] buffer = new byte[16 * 1024];
        long total = 0;
        try (OutputStream out = Files.newOutputStream(destination)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    return -1;
                }
                out.write(buffer, 0, read);
            }
        }
        return total;
    }
}
