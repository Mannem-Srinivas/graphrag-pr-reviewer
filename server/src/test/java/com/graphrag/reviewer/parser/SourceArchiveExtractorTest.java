package com.graphrag.reviewer.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.graphrag.reviewer.config.IndexingProperties;
import com.graphrag.reviewer.github.ArchiveTooLargeException;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.unit.DataSize;

class SourceArchiveExtractorTest {

    @TempDir
    Path temp;

    private static SourceArchiveExtractor extractor(int maxFiles, long maxFileBytes, long maxTotalBytes) {
        return new SourceArchiveExtractor(new IndexingProperties(List.of("src/main/java"), maxFiles,
                DataSize.ofBytes(maxFileBytes), DataSize.ofMegabytes(10), DataSize.ofBytes(maxTotalBytes), 100));
    }

    private Path zip(Map<String, String> entries) throws IOException {
        Path zip = temp.resolve("repo.zip");
        try (OutputStream out = Files.newOutputStream(zip); ZipOutputStream zos = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(entry.getKey()));
                zos.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return zip;
    }

    @Test
    void keepsOnlyJavaUnderSourceRootsAndStripsTopFolder() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("acme-shop-abc123/README.md", "# shop");
        entries.put("acme-shop-abc123/src/main/java/a/A.java", "class A {}");
        entries.put("acme-shop-abc123/src/main/java/a/package-info.java", "package a;");
        entries.put("acme-shop-abc123/src/test/java/a/ATest.java", "class ATest {}");
        entries.put("acme-shop-abc123/billing/src/main/java/b/B.java", "class B {}");
        entries.put("acme-shop-abc123/src/main/java/a/Huge.java", "x".repeat(200));

        ExtractedSources sources = extractor(100, 100, 10_000).extract(zip(entries), temp.resolve("out"));

        assertThat(sources.javaFiles()).containsExactly("billing/src/main/java/b/B.java", "src/main/java/a/A.java");
        assertThat(sources.skippedTooLarge()).isEqualTo(1);
        assertThat(sources.truncated()).isFalse();
        assertThat(sources.sourceRootDirs()).containsExactlyInAnyOrder(
                temp.resolve("out/src/main/java").toAbsolutePath().normalize(),
                temp.resolve("out/billing/src/main/java").toAbsolutePath().normalize());
        assertThat(Files.readString(sources.root().resolve("src/main/java/a/A.java"))).isEqualTo("class A {}");
        assertThat(sources.root().resolve("README.md")).doesNotExist();
    }

    @Test
    void capsFileCount() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        for (int i = 0; i < 5; i++) {
            entries.put("top/src/main/java/C" + i + ".java", "class C" + i + " {}");
        }
        ExtractedSources sources = extractor(3, 1000, 10_000).extract(zip(entries), temp.resolve("out"));

        assertThat(sources.javaFiles()).hasSize(3);
        assertThat(sources.truncated()).isTrue();
    }

    @Test
    void rejectsZipSlip() throws IOException {
        Path zip = zip(Map.of("top/../../evil/src/main/java/E.java", "class E {}"));

        assertThatThrownBy(() -> extractor(10, 1000, 10_000).extract(zip, temp.resolve("out")))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("escapes");
        assertThat(temp.resolveSibling("evil")).doesNotExist();
    }

    @Test
    void stopsWhenTotalExtractedSizeExceedsLimit() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("top/src/main/java/A.java", "a".repeat(80));
        entries.put("top/src/main/java/B.java", "b".repeat(80));

        assertThatThrownBy(() -> extractor(10, 100, 120).extract(zip(entries), temp.resolve("out")))
                .isInstanceOf(ArchiveTooLargeException.class);
    }
}
