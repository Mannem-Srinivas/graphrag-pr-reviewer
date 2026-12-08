# GraphRAG PR Reviewer & Codebase Assistant

An AI pull-request reviewer and codebase chat for Java repositories. Source code is parsed into a
**Neo4j knowledge graph** (files, classes, methods, call/inheritance/import edges) and every method gets a
**local embedding** stored in the same database. Reviews and answers combine **vector search with graph
expansion (GraphRAG)**, so the model sees not only code that *looks like* the change but also the callers
that can break and the callees the change relies on. Generation uses **Gemini on the free tier**. Every
component is free and needs no credit card.

- **PR review on webhook.** A signed GitHub `pull_request` event triggers an async pipeline: diff → changed
  methods → impacted subgraph → structured Gemini review. Comment lines are validated, and the result is
  posted as one `COMMENT` review (never approve or block). Everything is audited in PostgreSQL.
- **Codebase chat.** Streaming answers (SSE) grounded in retrieved code. Every claim cites `file:line`,
  and citations that don't match retrieved code are flagged.
- **Dashboard.** Repository indexing status, review history with findings, streaming chat, and a force-directed
  view of each review's impacted subgraph.

| Folder | What |
|---|---|
| [`server/`](server) | Spring Boot 3.5 + Spring AI 1.1 backend (Java 21, Maven wrapper) |
| [`client/`](client) | React 19 + Vite + Tailwind v4 dashboard |
| [`docker-compose.yml`](docker-compose.yml) | Neo4j 5 community + APOC, PostgreSQL 16, server, client |

## Architecture

```mermaid
flowchart LR
    GH[(GitHub)] -- "pull_request webhook<br/>HMAC-SHA256 signed" --> WH
    UI[React dashboard<br/>:3000 via nginx] -- "REST + SSE /api" --> API

    subgraph Server [Spring Boot server :8080]
        WH[WebhookController<br/>verify raw bytes · idempotency] --> Q[[reviewExecutor<br/>bounded queue]]
        API[REST controllers] --> IDXQ[[indexingExecutor]]
        Q --> RP[ReviewPipeline]
        IDXQ --> IDX[Indexer<br/>zipball → JavaParser → graph + embeddings]
        RP --> HR[HybridRetriever]
        API --> CHAT[ChatService<br/>CodebaseRetriever]
        HR & CHAT --> VS[Vector top-K]
        HR & CHAT --> CY[Cypher expansion]
        RP --> LLM[Gemini<br/>structured output]
        CHAT --> LLMS[Gemini<br/>streaming]
        RP --> PUB[ReviewPublisher<br/>COMMENT review]
        EMB[Local ONNX embeddings<br/>all-MiniLM-L6-v2, 384 d]
        IDX --> EMB
        VS --> EMB
    end

    IDX -- "zipball, 1 request" --> GH
    PUB -- "POST /pulls/{n}/reviews" --> GH
    IDX & CY & VS --> NEO[(Neo4j<br/>code graph + vector index)]
    RP & CHAT & API --> PG[(PostgreSQL<br/>jobs · reviews · deliveries · chat memory)]
    LLM & LLMS --> GEM[(Gemini Developer API<br/>free tier)]
```

### The GraphRAG join

Each method (and class) is embedded locally and stored as a `CodeEmbedding` node in Neo4j. Its id **is** the
graph node id (`owner~repo:com.acme.OrderService.place(java.lang.String,int)`), and its metadata carries
`repoId`, `nodeId`, `filePath`, `startLine` and `endLine`. Retrieval is two steps:

1. **Vector top-K** (cosine, scored only over the repository's own embeddings) returns node ids.
2. **Bounded Cypher expansion** from those ids collects callers (`<-[:CALLS]-`, 1–2 hops), callees
   (`-[:CALLS]->`), declaring types, subtypes (`EXTENDS|IMPLEMENTS`) and importing files. Each query is
   capped and reports truncation.

For reviews the seeds come from the **diff** instead: old-side changed line ranges are mapped to `(:Method)`
nodes by `startLine/endLine` overlap, and vector search adds similar code elsewhere in the repository.

### Review pipeline

```mermaid
sequenceDiagram
    participant G as GitHub
    participant W as WebhookController
    participant D as Postgres
    participant E as reviewExecutor
    participant N as Neo4j
    participant M as Gemini
    G->>W: POST /api/webhooks/github (X-Hub-Signature-256, X-GitHub-Delivery)
    W->>W: HMAC over raw bytes, constant-time compare (401 if bad)
    W->>D: insert delivery id (duplicate → 202, no work)
    W->>D: review PENDING
    W->>E: submit (queue full → 503, delivery FAILED, redeliverable)
    W-->>G: 202 Accepted (well inside GitHub's 10 s timeout)
    E->>G: PR + changed files (patches)
    E->>N: changed lines → methods → 1–2 hop subgraph, vector top-K
    E->>M: compact prompt within token budget → JSON (validated, retried)
    E->>E: keep inline only comments on RIGHT-side hunk lines; others → body
    E->>G: one review, event=COMMENT (422 → retry with all findings in body)
    E->>D: review COMPLETED + comments + graph snapshot + timings + model
```

### Persistence split

| Store | Holds | Why |
|---|---|---|
| Neo4j | `Repository`, `File`, `Class`, `Method` nodes; `HAS_FILE`, `DECLARES`, `HAS_METHOD`, `CALLS {resolved}`, `EXTENDS`, `IMPLEMENTS`, `IMPORTS`; `CodeEmbedding` vectors | Multi-hop traversal and vector search in one query engine, joined by id |
| PostgreSQL (Flyway) | repositories, indexing jobs, webhook deliveries, reviews + comments (JSONB graph snapshot), chat conversations + Spring AI chat memory | Transactions, constraints (one active job per repo, unique delivery id), audit queries |

## Tech stack

Java 21 · Spring Boot 3.5.16 · Spring AI 1.1.8 (Google GenAI chat, Transformers/ONNX embeddings, Neo4j vector
store, JDBC chat memory) · Neo4j 5 community + APOC · PostgreSQL 16 + Flyway · JavaParser 3.28 symbol solver ·
Spring `RestClient` · Spring Retry · React 19 · TypeScript 5.9 · Vite 8 · Tailwind CSS 4 · TanStack Query 5 ·
Lucide · react-force-graph-2d · JUnit 5 / Mockito / AssertJ / Testcontainers · Vitest + Testing Library.

## Setup

Requirements: Docker Desktop (with several GB of free disk), plus JDK 21 and Node 22.14+ or 24 if you run
anything outside Docker.

### 1. Gemini API key (free, no billing)

1. Open [Google AI Studio → API keys](https://aistudio.google.com/apikey) and create a key.
2. Put it in `.env` as `GEMINI_API_KEY`. Leave `GEMINI_CHAT_MODEL=gemini-3.5-flash-lite` unless you have a reason
   to change it. To see the models your key can use:
   `curl -H "x-goog-api-key: $GEMINI_API_KEY" https://generativelanguage.googleapis.com/v1beta/models`.

This is the **Gemini Developer API**, not Vertex AI. Never set `spring.ai.google.genai.project-id` or
`location`, because either switches the client to Vertex, which requires billing. Free-tier prompts may be
used by Google to improve its products, so only index public repositories or your own.

### 2. GitHub token

Create a [fine-grained personal access token](https://github.com/settings/personal-access-tokens/new):

- **Repository access:** *Only select repositories*. Pick the repositories you want reviewed (yours or forks
  you own).
- **Permissions:** *Contents: Read-only* (zipball download), *Pull requests: Read and write* (read
  files, post the review). *Metadata: Read-only* is added automatically.

Put it in `.env` as `GITHUB_TOKEN`. The token is only read from the environment; the API never accepts a
token in a request body. Without a token, public repositories can still be indexed, but GitHub's anonymous
limit is 60 requests per hour and reviews cannot be posted.

### 3. Webhook secret

```bash
openssl rand -hex 32
```

Put the value in `.env` as `GITHUB_WEBHOOK_SECRET`. You'll paste the same value into GitHub in step 5.
Without a secret, every webhook delivery is rejected with 401.

### 4. Start everything

```bash
cp .env.example .env    # fill in the values from steps 1–3, and change both database passwords
docker compose up --build
```

- Dashboard: http://localhost:3000
- API health (includes Neo4j and Postgres): http://localhost:8080/actuator/health
- Neo4j Browser: http://localhost:7474 (user `neo4j`, password from `.env`)

The first start downloads the ~90 MB embedding model into the `onnx-models` volume.

### 5. Receive webhooks locally with smee.io (free)

GitHub can't reach `localhost`, so a smee.io channel relays deliveries:

1. Open https://smee.io/new and copy the channel URL.
2. Run the relay (keep it running):
   ```bash
   npx smee-client --url https://smee.io/<your-channel> --target http://localhost:8080/api/webhooks/github
   ```
3. In the GitHub repository: **Settings → Webhooks → Add webhook**
   - Payload URL: the smee channel URL
   - Content type: **`application/json`** (required; form-encoded deliveries are rejected with 415 because
     the signature must be computed over the exact raw body)
   - Secret: the value of `GITHUB_WEBHOOK_SECRET`
   - Events: *Let me select individual events* → **Pull requests** only
4. GitHub sends a `ping` right away, and the server answers 200. Check **Recent Deliveries** on the webhook
   page; you can redeliver from there too. Deliveries that previously **failed** are processed again;
   successful ones are recognised as duplicates.

## Demo walkthrough

1. **Index.** On *Repositories*, enter `owner/name` of a small Java repository you own or forked and
   click *Index*. The card polls until the job succeeds and shows files, classes, methods, call edges and
   the share of calls the symbol solver resolved exactly (the rest are name + arity matches, marked
   unresolved).
2. **Explore in Neo4j** (optional):
   ```cypher
   MATCH (caller:Method)-[c:CALLS]->(m:Method {name: 'save'})
   RETURN caller.fqSignature, c.resolved, m.fqSignature LIMIT 25
   ```
3. **Ask.** On *Codebase Chat*, ask something like “What happens when an order is placed?”. Tokens stream in.
   Expand *retrieved sources* to see which chunks came from vector search and which were added as
   callers/callees by the graph. Citations link to GitHub at the indexed commit; a ⚠ marks one that
   doesn't match retrieved code.
4. **Review.** Open a pull request that changes an existing method, for example one that removes a null check
   or changes a method signature that other classes call. Within about a minute, a *GraphRAG review* appears on
   the PR. Inline comments sit on changed lines, and findings outside the diff are listed in the review body.
5. **Inspect.** On *PR Reviews*, filter by risk, expand the review to see findings, suggested fixes,
   impacted components and timings, then open *Dependency graph*: changed methods are red, callers amber,
   callees blue, and dashed edges are unresolved calls.

### Without a webhook

The internal endpoints (enabled by default via `INTERNAL_ENDPOINTS_ENABLED`; disable them on shared
deployments) run the same pipeline on any PR number:

```bash
# Dry run: retrieval + Gemini, nothing stored or posted. Shows the context that was used.
curl -s localhost:8080/api/internal/reviews/preview -H 'Content-Type: application/json' \
  -d '{"repoUrl":"owner/name","prNumber":1}'

# Full async run, stored for the dashboard; posted only with "publish": true
curl -s localhost:8080/api/internal/reviews -H 'Content-Type: application/json' \
  -d '{"repoUrl":"owner/name","prNumber":1,"publish":false}'
```

## API

| Method & path | Purpose |
|---|---|
| `POST /api/repos/index` `{repoUrl, branch?}` | Start indexing → `202` + job, `409` if one is already running |
| `GET /api/repos`, `GET /api/repos/{id}` | Repositories with graph stats and latest job |
| `GET /api/repos/{id}/jobs/latest` | Poll indexing progress |
| `POST /api/webhooks/github` | GitHub webhook (`ping` 200, PR opened/synchronize/reopened 202, others 204, bad signature 401) |
| `GET /api/reviews?repositoryId&risk&from&to&page&size` | Review list |
| `GET /api/reviews/{id}`, `GET /api/reviews/{id}/graph` | Review detail with comments; impacted subgraph `{nodes, links}` |
| `POST /api/chat` `{repoId, conversationId?, message}` | SSE: `meta` → `token`… → `done` \| `error` |
| `GET /api/chat/conversations?repositoryId`, `GET …/{id}/messages`, `DELETE …/{id}` | Conversations |
| `POST /api/internal/reviews/preview`, `POST /api/internal/reviews` | Manual reviews (see above) |
| `GET /actuator/health` | Liveness/readiness, Neo4j + Postgres |

Errors are RFC 7807 `application/problem+json` and include the request's `correlationId`. That is the
`X-GitHub-Delivery` id for webhooks, and it also appears in every log line of the async work it started.

## Configuration

Secrets come only from environment variables: `GEMINI_API_KEY`, `GEMINI_CHAT_MODEL`, `GITHUB_TOKEN`,
`GITHUB_WEBHOOK_SECRET`, `NEO4J_PASSWORD`, `POSTGRES_PASSWORD`. Tuning lives in
[`application.yml`](server/src/main/resources/application.yml):

| Key | Default | Effect |
|---|---|---|
| `app.indexing.source-roots` | `src/main/java` | Which directories are indexed |
| `app.indexing.max-files` / `max-archive-size` | 5000 / 200 MB | Hard caps for one repository |
| `app.async.review.*` | core 2, max 4, queue 20 | Review worker pool; overflow → 503 |
| `app.async.web.*` | core 4, max 16, queue 100 | Writes streamed (SSE) chat tokens; overflow → producer writes (backpressure) |
| `app.review.max-prompt-tokens` | 12000 | Prompt budget; lowest-priority context is dropped first |
| `app.review.max-inline-comments` | 25 | Most severe kept inline, the rest go into the review body |
| `app.review.publish-enabled` | `true` (`REVIEW_PUBLISH_ENABLED`) | `false` = store reviews without posting |
| `app.retrieval.top-k` / `graph-hops` | 5 / 2 | Review retrieval breadth |
| `app.chat.top-k` / `memory-messages` | 6 / 12 | Chat retrieval breadth / history window |

## Testing

```bash
cd server && ./mvnw verify     # unit tests (surefire) + Testcontainers *IT tests (failsafe)
cd client && npm test          # Vitest
```

- `*Test` classes are unit tests: no Docker, no network (GitHub via `MockRestServiceServer`, Gemini via a mocked
  `ChatModel`). `LocalEmbeddingModelTest` runs the real ONNX model.
- `*IT` classes start Neo4j and PostgreSQL in Testcontainers and are **skipped when Docker isn't running**.
  `EndToEndReviewIT` covers the whole path: zipball indexing from a local GitHub stub, the GraphRAG join,
  a signed webhook, duplicate and ignored deliveries, comment placement, the posted `COMMENT` review, the audit
  record and the graph endpoint.
- If Docker Desktop is running but unresponsive, Testcontainers' availability check waits forever. Fix Docker
  (restart it, free disk space) or skip the container tests with `./mvnw verify -DskipITs`.
- Opt-in live checks against the real free tier (one request each):
  `GEMINI_LIVE_TEST=true ./mvnw test -Dtest='ReviewGeneratorLiveTest,ChatServiceLiveTest'` (with `.env` sourced).

## Design notes (trade-offs)

- **Async with a bounded queue and `AbortPolicy`.** GitHub times out after 10 s, while a review can take a
  minute. `CallerRunsPolicy` would run overflow reviews on the HTTP thread, causing timeouts and redeliveries
  exactly when the system is saturated. Instead the request fails fast with 503, the delivery is marked
  FAILED, and GitHub's *Redeliver* retries it later.
- **Idempotency by primary key.** The delivery id is the primary key. The entity implements `Persistable`, so
  a duplicate fails on insert instead of being silently merged.
- **Raw-byte HMAC.** The signature is checked before JSON parsing, over exactly the bytes GitHub signed,
  with `MessageDigest.isEqual`. It fails closed without a secret.
- **Comment validation.** GitHub rejects a whole review (422) if one inline comment is off-diff. Comments are
  validated against RIGHT-side hunk lines, and anything else moves to the body. A residual 422 triggers a
  body-only retry.
- **Short transactions.** Each pipeline step commits on its own. No transaction or connection is held across
  multi-second LLM calls, and a crash still leaves a FAILED record.
- **Two retry budgets** for Gemini: bad JSON or validation failures (re-sample), and 429/503 (exponential
  backoff). A daily-quota error or any other 4xx fails at once rather than burning quota.
- **Incremental re-embedding.** The content hash (including the line span) decides what to re-embed, graph
  writes are batched `UNWIND … MERGE` statements, and ids are deterministic so re-indexing upserts.
- **Local embeddings.** No API calls, rate limits or cost, and code never leaves the machine for indexing.
- **Exact per-repository vector search.** Neo4j 5's vector index can't pre-filter: it returns the global
  top-K, and a `repoId` filter is applied afterwards. Spring AI's `similaritySearch` works that way, so other
  repositories' code could take every slot. Search instead scores only the repository's embeddings with
  `vector.similarity.cosine` (indexed by `metadata.repoId`). That's linear in the repository's size, takes a
  few milliseconds at thousands of methods, and is always correct.

## Known limitations

- Java only, single source root layout (configurable). Generated code and other languages are not
  indexed.
- **Streaming chat workaround.** Spring AI 1.1.8's `GoogleGenAiChatModel` streaming calls
  `modelVersion().get()`, and current Gemini models leave that field empty in stream chunks. Chat therefore
  streams through the Gemini SDK `Client` bean ([`GeminiChatStreamer`](server/src/main/java/com/graphrag/reviewer/ai/GeminiChatStreamer.java)).
  Reviews use blocking calls and still go through Spring AI's `ChatClient`.
- The graph reflects the last indexed commit. Reviews of PRs against a stale index map lines on a best-effort basis, so
  re-index after large merges.
- Free-tier limits apply: per-minute and per-day request quotas. Reviews back off on 429 and fail clearly when
  the daily quota is used up.
