package com.graphrag.reviewer.ai;

import com.graphrag.reviewer.config.ReviewProperties;
import com.graphrag.reviewer.github.GitHubModels.PullRequestFile;
import com.graphrag.reviewer.graph.GraphEdgeView;
import com.graphrag.reviewer.graph.GraphNodeKind;
import com.graphrag.reviewer.graph.GraphNodeView;
import com.graphrag.reviewer.graph.ImpactRole;
import com.graphrag.reviewer.parser.UnifiedDiffParser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/**
 * Assembles the review prompt within a token budget.
 *
 * <p>The free Gemini tier has tight per-minute token limits, so the prompt is built from prioritised
 * pieces and lower-priority context is dropped first:
 * <ol>
 *   <li>the diff (always included; each file's patch is truncated to a per-file cap and, if all patches
 *       together would take more than 60% of the budget, to a proportional share);</li>
 *   <li>changed methods with their code;</li>
 *   <li>direct callers and callees with code, then further callers/callees as one-line entries;</li>
 *   <li>subtypes and importing files;</li>
 *   <li>semantic matches.</li>
 * </ol>
 * Tokens are estimated as characters / 4, which is close enough for budgeting English and Java text.
 * Templates live in {@code prompts/*.st}; only data is substituted into them.
 */
@Component
public class ReviewPromptBuilder {

    static final int CHARS_PER_TOKEN = 4;
    static final int MAX_SNIPPET_CHARS = 1200;
    /** Reserved for the system prompt, the JSON format instructions Spring AI appends, and headings. */
    static final int RESERVED_TOKENS = 1500;

    /** The rendered prompt and what had to be left out. */
    public record ReviewPrompt(String system, String user, int estimatedTokens, int omittedItems) {
    }

    private final ReviewProperties properties;
    private final UnifiedDiffParser diffParser;
    private final String systemPrompt;
    private final PromptTemplate userTemplate;

    public ReviewPromptBuilder(ReviewProperties properties, UnifiedDiffParser diffParser,
                               @Value("classpath:prompts/review-system.st") Resource systemResource,
                               @Value("classpath:prompts/review-user.st") Resource userResource) {
        this.properties = properties;
        this.diffParser = diffParser;
        this.systemPrompt = read(systemResource);
        this.userTemplate = new PromptTemplate(read(userResource));
    }

    public ReviewPrompt build(String repository, int number, String title, ReviewContext context) {
        int budgetChars = (properties.maxPromptTokens() - RESERVED_TOKENS) * CHARS_PER_TOKEN - systemPrompt.length();
        String diff = renderDiff(context.files(), (int) (budgetChars * 0.6));
        Budget budget = new Budget(budgetChars - diff.length());

        StringBuilder graph = new StringBuilder();
        if (!context.repositoryIndexed()) {
            graph.append("(repository not indexed yet: no graph context available)\n");
        } else if (context.changedMethods().isEmpty()) {
            graph.append("(no existing methods overlap the change: new code or non-method changes)\n");
        } else {
            renderGraph(context, graph, budget);
        }

        StringBuilder semantic = new StringBuilder();
        for (VectorHit hit : context.semanticHits()) {
            String item = "- " + hit.filePath() + ":" + hit.startLine() + "-" + hit.endLine()
                    + String.format(" (similarity %.2f)%n", hit.score()) + codeBlock(hit.text());
            budget.append(semantic, item);
        }
        if (semantic.isEmpty()) {
            semantic.append("(none)\n");
        }
        if (budget.omitted > 0) {
            semantic.append("\n[").append(budget.omitted).append(" lower-priority context items omitted to fit the token budget]\n");
        }

        String user = userTemplate.render(Map.of(
                "repository", repository,
                "number", number,
                "title", title == null ? "" : title,
                "diff", diff,
                "graph", graph.toString(),
                "semantic", semantic.toString()));
        int tokens = (systemPrompt.length() + user.length()) / CHARS_PER_TOKEN;
        return new ReviewPrompt(systemPrompt, user, tokens, budget.omitted);
    }

    String renderDiff(List<PullRequestFile> files, int maxChars) {
        int perFile = Math.min(properties.maxPatchCharsPerFile(), Math.max(500, maxChars / Math.max(1, files.size())));
        StringBuilder out = new StringBuilder();
        for (PullRequestFile file : files) {
            String header = "### " + file.filename() + " (" + file.status() + ", +" + file.additions() + " -" + file.deletions() + ")\n";
            if (out.length() + header.length() > maxChars) {
                out.append("[diffs of remaining files omitted to fit the token budget]\n");
                break;
            }
            String annotated = diffParser.annotate(file.patch());
            if (annotated.length() > perFile) {
                annotated = annotated.substring(0, perFile) + "\n[diff truncated]\n";
            }
            out.append(header).append("```diff\n").append(annotated).append("```\n\n");
        }
        return out.toString();
    }

    private void renderGraph(ReviewContext context, StringBuilder out, Budget budget) {
        Set<String> seeds = context.changedMethods().stream().map(GraphNodeView::id).collect(Collectors.toSet());
        out.append("Changed methods (as in the indexed base branch):\n");
        for (GraphNodeView method : context.changedMethods()) {
            budget.append(out, describe(method, "") + codeBlock(context.snippets().get(method.id())));
        }
        appendRole(context, out, budget, ImpactRole.CALLER, "Callers (may break if behaviour or signature changes):", seeds);
        appendRole(context, out, budget, ImpactRole.CALLEE, "Callees (what the changed code relies on):", seeds);
        appendRole(context, out, budget, ImpactRole.SUBTYPE, "Subtypes / implementers of the changed types:", seeds);
        appendRole(context, out, budget, ImpactRole.IMPORTER, "Files importing a changed file:", seeds);
        if (context.impact().truncated()) {
            out.append("[graph expansion hit its size limit; more dependents exist]\n");
        }
    }

    private void appendRole(ReviewContext context, StringBuilder out, Budget budget, ImpactRole role, String heading,
                            Set<String> seeds) {
        List<GraphNodeView> nodes = context.impact().nodes().stream().filter(n -> n.role() == role).toList();
        if (nodes.isEmpty()) {
            return;
        }
        out.append(heading).append('\n');
        // Nodes with a code snippet (direct neighbours) first, the rest as one-liners.
        List<GraphNodeView> ordered = new ArrayList<>(nodes.stream().filter(n -> context.snippets().containsKey(n.id())).toList());
        nodes.stream().filter(n -> !context.snippets().containsKey(n.id())).forEach(ordered::add);
        for (GraphNodeView node : ordered) {
            String relation = relationTo(node, context.impact().edges(), seeds);
            String snippet = context.snippets().get(node.id());
            budget.append(out, describe(node, relation) + (snippet == null ? "" : codeBlock(snippet)));
        }
    }

    private static String relationTo(GraphNodeView node, List<GraphEdgeView> edges, Set<String> seeds) {
        return edges.stream()
                .filter(e -> "CALLS".equals(e.type()))
                .filter(e -> e.source().equals(node.id()) && seeds.contains(e.target())
                        || e.target().equals(node.id()) && seeds.contains(e.source()))
                .findFirst()
                .map(e -> Boolean.FALSE.equals(e.resolved()) ? " [direct, unresolved]" : " [direct]")
                .orElse(node.kind() == GraphNodeKind.METHOD ? " [indirect]" : "");
    }

    private static String describe(GraphNodeView node, String relation) {
        String location = node.filePath() + (node.startLine() == null ? "" : ":" + node.startLine() + "-" + node.endLine());
        return "- " + node.detail() + " — " + location + relation + "\n";
    }

    private static String codeBlock(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String body = text.length() > MAX_SNIPPET_CHARS ? text.substring(0, MAX_SNIPPET_CHARS) + "\n// ..." : text;
        return "```java\n" + body.strip() + "\n```\n";
    }

    private static String read(Resource resource) {
        try {
            return resource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read prompt template " + resource, e);
        }
    }

    /** Remaining character budget; items that do not fit are counted, not silently dropped. */
    private static final class Budget {
        private int remaining;
        private int omitted;

        Budget(int remaining) {
            this.remaining = remaining;
        }

        void append(StringBuilder target, String item) {
            if (item.length() <= remaining) {
                target.append(item);
                remaining -= item.length();
            } else {
                omitted++;
            }
        }
    }
}
