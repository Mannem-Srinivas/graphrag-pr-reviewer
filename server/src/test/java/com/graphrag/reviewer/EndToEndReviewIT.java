package com.graphrag.reviewer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.graphrag.reviewer.ai.CodeVectorIndex;
import com.graphrag.reviewer.ai.VectorHit;
import com.graphrag.reviewer.github.WebhookSignatureVerifier;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The whole product path against real Neo4j + PostgreSQL: index a repository from a GitHub zipball,
 * receive a signed {@code pull_request} webhook, map the diff to graph methods, expand the graph, call the
 * (mocked) model, validate comment lines against the diff, post one COMMENT review and audit it.
 * GitHub is a local stub; Gemini is a mocked {@link ChatModel} so the test is free and deterministic.
 */
@IntegrationTest
class EndToEndReviewIT {

    private static final String SECRET = "it-webhook-secret";
    private static final String BASE_SHA = "a".repeat(40);
    private static final String HEAD_SHA = "b".repeat(40);
    private static final Path FIXTURE = Paths.get("src/test/resources/fixtures/shop");
    private static final String SERVICE_PATH = "src/main/java/com/acme/shop/service/OrderService.java";
    private static final GitHubStub GITHUB = startStub();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.github.api-url", GITHUB::baseUrl);
        registry.add("app.github.webhook-secret", () -> SECRET);
        registry.add("app.review.publish-enabled", () -> "true");
    }

    @AfterAll
    static void stopStub() {
        GITHUB.close();
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CodeVectorIndex vectorIndex;

    @MockitoBean
    private ChatModel chatModel;

    private static GitHubStub startStub() {
        try {
            return new GitHubStub();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void indexesThenReviewsAPullRequestFromAWebhook() throws Exception {
        // ---- 1. Index the fixture repository through the zipball endpoint.
        GITHUB.json("GET", "/repos/acme/shop", "{\"full_name\":\"acme/shop\",\"default_branch\":\"main\",\"private\":false}")
                .reply("GET", "/repos/acme/shop/commits/main", 200, "application/vnd.github.sha", BASE_SHA.getBytes(StandardCharsets.UTF_8))
                .reply("GET", "/repos/acme/shop/zipball/" + BASE_SHA, 200, "application/zip", zipFixture());

        mockMvc.perform(post("/api/repos/index").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repoUrl\":\"https://github.com/acme/shop\"}"))
                .andExpect(status().isAccepted());
        JsonNode job = poll("/api/repos/acme~shop/jobs/latest", j -> !j.get("status").asText().matches("PENDING|RUNNING"));
        assertThat(job.get("status").asText()).as(job.toString()).isEqualTo("SUCCEEDED");
        assertThat(job.at("/counts/filesSkipped").asInt()).isEqualTo(1);   // Broken.java

        JsonNode repo = json(mockMvc.perform(get("/api/repos/acme~shop")).andExpect(status().isOk()).andReturn());
        assertThat(repo.at("/graph/methods").asLong()).isPositive();
        assertThat(repo.at("/graph/callEdges").asLong()).isPositive();

        // The GraphRAG join: semantic search lands on graph node ids.
        List<VectorHit> hits = vectorIndex.search("acme~shop", "place a new order, validate it and save it", 3);
        assertThat(hits).extracting(VectorHit::nodeId).anyMatch(id -> id.contains("OrderService.place("));

        // ---- 2. A PR changes the line that saves the order inside OrderService.place.
        List<String> lines = Files.readAllLines(FIXTURE.resolve(SERVICE_PATH));
        int saveLine = lines.indexOf("        repository.save(order);") + 1;
        String patch = "@@ -%d,3 +%d,3 @@\n %s\n-%s\n+        repository.saveAndFlush(order);\n %s".formatted(
                saveLine - 1, saveLine - 1, lines.get(saveLine - 2), lines.get(saveLine - 1), lines.get(saveLine));
        GITHUB.json("GET", "/repos/acme/shop/pulls/7", """
                        {"number":7,"title":"Flush orders eagerly","state":"open",
                         "head":{"ref":"flush","sha":"%s"},"base":{"ref":"main","sha":"%s"}}""".formatted(HEAD_SHA, BASE_SHA))
                .json("GET", "/repos/acme/shop/pulls/7/files", objectMapper.writeValueAsString(List.of(java.util.Map.of(
                        "filename", SERVICE_PATH, "status", "modified", "additions", 1, "deletions", 1, "patch", patch))))
                .json("POST", "/repos/acme/shop/pulls/7/reviews",
                        "{\"id\":99,\"html_url\":\"https://github.com/acme/shop/pull/7#pullrequestreview-99\"}");
        given(chatModel.call(any(Prompt.class))).willReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("""
                {"overallSummary":"Switches to saveAndFlush, adding a database round trip per order.","riskScore":"MEDIUM",
                 "impactedComponents":["OrderService","FastOrderService"],
                 "comments":[
                   {"filePath":"%s","lineNumber":%d,"severity":"WARNING","category":"PERFORMANCE_N_PLUS_ONE",
                    "issueDescription":"Flushing inside place() forces a write per order in batch callers.",
                    "suggestedFix":"Keep save() and flush once per batch."},
                   {"filePath":"%s","lineNumber":1,"severity":"INFO","category":"MAINTAINABILITY",
                    "issueDescription":"Package declaration unchanged; outside the diff.","suggestedFix":""}]}"""
                .formatted(SERVICE_PATH, saveLine, SERVICE_PATH))))));

        byte[] payload = """
                {"action":"opened","number":7,
                 "pull_request":{"number":7,"title":"Flush orders eagerly","head":{"sha":"%s"},"base":{"ref":"main"}},
                 "repository":{"full_name":"acme/shop"}}""".formatted(HEAD_SHA).getBytes(StandardCharsets.UTF_8);

        mockMvc.perform(webhook("pull_request", "delivery-e2e-1", payload, WebhookSignatureVerifier.sign("wrong", payload)))
                .andExpect(status().isUnauthorized());
        MvcResult accepted = mockMvc.perform(webhook("pull_request", "delivery-e2e-1", payload, WebhookSignatureVerifier.sign(SECRET, payload)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("accepted"))
                .andReturn();
        String reviewId = json(accepted).get("reviewId").asText();
        mockMvc.perform(webhook("pull_request", "delivery-e2e-1", payload, WebhookSignatureVerifier.sign(SECRET, payload)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("duplicate"));

        // ---- 3. The async worker finishes: audit record, comment placement, GitHub review.
        JsonNode detail = poll("/api/reviews/" + reviewId, r -> r.at("/review/status").asText().matches("COMPLETED|FAILED"));
        assertThat(detail.at("/review/status").asText()).as(detail.toString()).isEqualTo("COMPLETED");
        assertThat(detail.at("/review/riskLevel").asText()).isEqualTo("MEDIUM");
        assertThat(detail.at("/review/githubReviewUrl").asText()).endsWith("pullrequestreview-99");
        assertThat(detail.at("/review/changedMethodsCount").asInt()).isEqualTo(1);
        assertThat(detail.get("comments")).hasSize(2);
        assertThat(detail.get("comments").findValuesAsText("postedInline")).containsExactlyInAnyOrder("true", "false");

        List<GitHubStub.Recorded> posted = GITHUB.requests("POST", "/repos/acme/shop/pulls/7/reviews");
        assertThat(posted).hasSize(1);
        JsonNode review = objectMapper.readTree(posted.get(0).body());
        assertThat(review.get("event").asText()).isEqualTo("COMMENT");
        assertThat(review.get("commit_id").asText()).isEqualTo(HEAD_SHA);
        assertThat(review.get("comments")).hasSize(1);
        assertThat(review.at("/comments/0/line").asInt()).isEqualTo(saveLine);
        assertThat(review.at("/comments/0/side").asText()).isEqualTo("RIGHT");
        assertThat(review.get("body").asText()).contains("outside the changed lines", SERVICE_PATH + ":1");

        JsonNode graph = json(mockMvc.perform(get("/api/reviews/" + reviewId + "/graph")).andExpect(status().isOk()).andReturn());
        assertThat(graph.get("nodes").findValuesAsText("role")).contains("SEED", "DECLARING_TYPE");
        assertThat(graph.get("nodes").findValuesAsText("name")).contains("place");

        // ---- 4. Other events are ignored, and the review list filters by risk.
        byte[] closed = new String(payload, StandardCharsets.UTF_8).replace("opened", "closed").getBytes(StandardCharsets.UTF_8);
        mockMvc.perform(webhook("pull_request", "delivery-e2e-2", closed, WebhookSignatureVerifier.sign(SECRET, closed)))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/reviews").param("risk", "MEDIUM").param("repositoryId", "acme~shop"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    private static org.springframework.test.web.servlet.RequestBuilder webhook(String event, String delivery, byte[] body,
                                                                               String signature) {
        return post("/api/webhooks/github").contentType(MediaType.APPLICATION_JSON)
                .header("X-GitHub-Event", event)
                .header("X-GitHub-Delivery", delivery)
                .header("X-Hub-Signature-256", signature)
                .content(body);
    }

    private JsonNode poll(String path, Predicate<JsonNode> done) throws Exception {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(120));
        JsonNode last = null;
        while (Instant.now().isBefore(deadline)) {
            MvcResult result = mockMvc.perform(get(path)).andReturn();
            if (result.getResponse().getStatus() == 200) {
                last = json(result);
                if (done.test(last)) {
                    return last;
                }
            }
            Thread.sleep(250);
        }
        throw new AssertionError("Timed out polling " + path + "; last response: " + last);
    }

    private JsonNode json(MvcResult result) throws IOException {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    /** The fixture tree zipped the way GitHub does: everything under one {@code owner-repo-sha/} folder. */
    private static byte[] zipFixture() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes); Stream<Path> files = Files.walk(FIXTURE)) {
            for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                zip.putNextEntry(new ZipEntry("acme-shop-" + BASE_SHA.substring(0, 7) + "/"
                        + FIXTURE.relativize(file).toString().replace('\\', '/')));
                zip.write(Files.readAllBytes(file));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
