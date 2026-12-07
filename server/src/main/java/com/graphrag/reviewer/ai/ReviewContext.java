package com.graphrag.reviewer.ai;

import com.graphrag.reviewer.github.GitHubModels.PullRequestFile;
import com.graphrag.reviewer.graph.GraphNodeView;
import com.graphrag.reviewer.graph.ImpactSubgraph;
import com.graphrag.reviewer.parser.FileDiff;
import java.util.List;
import java.util.Map;

/**
 * Everything retrieved for one pull request review.
 *
 * @param diffs          parsed diff per file path (new path), used for prompt building and comment validation
 * @param changedMethods graph methods overlapping the change (the seeds)
 * @param impact         bounded neighbourhood of the seeds
 * @param snippets       stored source text for seeds and their direct callers/callees, by node id
 * @param semanticHits   similar code found by vector search that is not already a seed
 */
public record ReviewContext(
        String repositoryId,
        List<PullRequestFile> files,
        Map<String, FileDiff> diffs,
        List<GraphNodeView> changedMethods,
        ImpactSubgraph impact,
        Map<String, String> snippets,
        List<VectorHit> semanticHits,
        boolean repositoryIndexed) {
}
