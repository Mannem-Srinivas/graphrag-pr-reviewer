package com.graphrag.reviewer.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.graphrag.reviewer.IntegrationTest;
import com.graphrag.reviewer.graph.GraphNodeKind;
import com.graphrag.reviewer.graph.GraphNodeView;
import com.graphrag.reviewer.graph.GraphTraversalRepository;
import com.graphrag.reviewer.graph.ImpactRole;
import com.graphrag.reviewer.graph.ImpactSubgraph;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.neo4j.core.Neo4jClient;

/** End-to-end GraphRAG join: local embeddings in Neo4j → nodeIds → Cypher expansion. */
@IntegrationTest
class CodeVectorIndexIT {

    private static final String REPO = "acme~vectors";
    private static final String OTHER_REPO = "acme~other";

    @Autowired
    private CodeVectorIndex index;

    @Autowired
    private GraphTraversalRepository traversals;

    @Autowired
    private Neo4jClient neo4jClient;

    @Test
    void searchIsScopedToRepositoryAndJoinsBackToTheGraph() {
        String payment = REPO + ":acme.PaymentService.charge(java.math.BigDecimal)";
        String email = REPO + ":acme.Mailer.sendWelcomeEmail(java.lang.String)";
        String caller = REPO + ":acme.Checkout.complete()";
        neo4jClient.query("""
                MERGE (p:Method {id: $payment}) SET p.repoId = $repo, p.name = 'charge', p.filePath = 'Pay.java', p.startLine = 3, p.endLine = 9
                MERGE (e:Method {id: $email}) SET e.repoId = $repo, e.name = 'sendWelcomeEmail', e.filePath = 'Mailer.java', e.startLine = 5, e.endLine = 8
                MERGE (c:Method {id: $caller}) SET c.repoId = $repo, c.name = 'complete', c.filePath = 'Checkout.java', c.startLine = 2, c.endLine = 6
                MERGE (c)-[r:CALLS]->(p) SET r.resolved = true
                """).bindAll(java.util.Map.of("payment", payment, "email", email, "caller", caller, "repo", REPO)).run();

        index.upsert(List.of(
                new CodeChunk(payment, REPO, GraphNodeKind.METHOD, "Pay.java", 3, 9,
                        "public Receipt charge(BigDecimal amount) { creditCardGateway.authorize(card, amount); return receipt; }", "h1"),
                new CodeChunk(email, REPO, GraphNodeKind.METHOD, "Mailer.java", 5, 8,
                        "public void sendWelcomeEmail(String address) { smtp.send(address, \"Welcome!\"); }", "h2"),
                new CodeChunk(OTHER_REPO + ":acme.Billing.pay()", OTHER_REPO, GraphNodeKind.METHOD, "Billing.java", 1, 4,
                        "public void pay() { creditCardGateway.authorize(card, total); }", "h3")));

        assertThat(index.embeddedHashes(REPO)).containsOnly(
                java.util.Map.entry(payment, "h1"), java.util.Map.entry(email, "h2"));

        // The other repository's pay() is closer to the query than sendWelcomeEmail; it must not take a slot.
        List<VectorHit> hits = index.search(REPO, "charge the customer's credit card", 2);

        assertThat(hits).hasSize(2).allSatisfy(h -> assertThat(h.nodeId()).startsWith(REPO + ":"));
        VectorHit top = hits.get(0);
        assertThat(top.nodeId()).isEqualTo(payment);
        assertThat(top.filePath()).isEqualTo("Pay.java");
        assertThat(top.startLine()).isEqualTo(3);
        assertThat(top.score()).isGreaterThan(hits.get(1).score());

        ImpactSubgraph expanded = traversals.expand(REPO, List.of(top.nodeId()), 1, 50);
        assertThat(expanded.nodes())
                .filteredOn(n -> n.role() == ImpactRole.CALLER)
                .extracting(GraphNodeView::name)
                .containsExactly("complete");

        index.deleteRepository(REPO);
        assertThat(index.search(REPO, "credit card", 5)).isEmpty();
        assertThat(index.search(OTHER_REPO, "credit card", 5)).hasSize(1);
    }
}
