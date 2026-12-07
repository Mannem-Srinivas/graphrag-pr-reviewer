package com.graphrag.reviewer.ai;

import com.graphrag.reviewer.dto.ChatCitation;
import com.graphrag.reviewer.dto.ChatSource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds {@code path/File.java:line[-line]} citations in an answer and checks each against the code that
 * was retrieved. A citation is verified when its file matches a source (exactly or by path suffix, since
 * models sometimes shorten paths) and its lines overlap that source's range. Unverified citations are
 * the cheapest hallucination signal available, so the UI shows them differently.
 */
public final class CitationExtractor {

    private static final Pattern CITATION = Pattern.compile("([A-Za-z0-9_$./-]+\\.java):(\\d+)(?:-(\\d+))?");

    private CitationExtractor() {
    }

    public static List<ChatCitation> extract(String answer, List<ChatSource> sources) {
        Map<String, ChatCitation> found = new LinkedHashMap<>();
        Matcher m = CITATION.matcher(answer == null ? "" : answer);
        while (m.find()) {
            String path = m.group(1);
            int start = Integer.parseInt(m.group(2));
            int end = m.group(3) == null ? start : Math.max(start, Integer.parseInt(m.group(3)));
            found.putIfAbsent(path + ":" + start + "-" + end,
                    new ChatCitation(path, start, end, isVerified(path, start, end, sources)));
        }
        return List.copyOf(found.values());
    }

    private static boolean isVerified(String path, int start, int end, List<ChatSource> sources) {
        String normalized = path.startsWith("/") ? path.substring(1) : path;
        return sources.stream().anyMatch(s -> (s.filePath().equals(normalized) || s.filePath().endsWith("/" + normalized))
                && start <= s.endLine() && end >= s.startLine());
    }
}
