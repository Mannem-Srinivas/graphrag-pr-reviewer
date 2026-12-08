# CLAUDE.md — GraphRAG PR Reviewer & Codebase Assistant

> Claude Code reads this file at the start of every session. Each session, say only:
> **"Read CLAUDE.md and do Phase N."** Do one phase per session, then stop.

## Your role
Act as a Principal Full-Stack Architect / Staff Java + AI Engineer. Build a production-grade,
portfolio-ready app: **AI-Powered Automated PR Reviewer & Codebase Assistant using GraphRAG**.
The goal is to show SDE-1 mastery of: async processing, webhook security, AST parsing,
graph + vector retrieval (GraphRAG), structured LLM output, and clean layered design.

## Hard constraint: 100% free
Every tool, library, model and service must be free to use with no credit card.
- No Vertex AI, no paid cloud, no paid SaaS. If something needs billing, stop and tell me.
- LLM: **Gemini Developer API (Google AI Studio API key, free tier)**. Never Vertex AI.
  Never set `spring.ai.google.genai.project-id` or `location` — that switches the client to Vertex mode.
- Embeddings: **local, in-process ONNX model** via Spring AI Transformers (`all-MiniLM-L6-v2`, 384 dims).
  No API calls, no rate limits, no cost.
- Free-tier Gemini has low per-minute/per-day limits: use `gemini-3.5-flash-lite` (model name from env var;
  `gemini-2.5-flash` was retired for new API keys — verified 2026-12-07),
  handle HTTP 429 with exponential backoff, and keep prompts compact.
- Only index public repos or my own repos (free-tier prompts may be used by Google).

## Repository layout (client and server are separate)
```
.
├── CLAUDE.md                 # this file
├── README.md
├── docker-compose.yml        # neo4j + postgres + server (+ client from Phase 7)
├── .env.example              # copy to .env (git-ignored)
├── server/                   # Spring Boot backend (Maven wrapper, Dockerfile)
│   └── src/main/java/com/graphrag/reviewer/
│       ├── controller/  service/  graph/  persistence/  parser/
│       ├── github/      ai/       config/ exception/    dto/
│       └── GraphRagReviewerApplication.java
│   └── src/main/resources/
│       ├── application.yml, application-local.yml
│       ├── prompts/*.st
│       └── db/migration/V*__*.sql
└── client/                   # React 19 + Vite + TS dashboard (Phase 7+)
```
- Backend commands run from `server/` (`./mvnw -q verify`); frontend commands from `client/` (`npm run build`).
- Base Java package: `com.graphrag.reviewer`.

## Pinned versions (do not change without asking)
| Area | Choice |
|---|---|
| Java | 21 (records, pattern matching, `var` where clean, virtual threads not required) |
| Build | Maven with Maven Wrapper (`./mvnw`) |
| Spring Boot | **3.5.x** (latest patch) — NOT Boot 4 |
| Spring AI | **1.1.x** BOM (latest patch) — NOT 2.x (2.x needs Boot 4 and has different property names) |
| Chat model | `spring-ai-starter-model-google-genai` |
| Embeddings | `spring-ai-starter-model-transformers` (local ONNX) |
| Graph | `spring-boot-starter-data-neo4j` + `spring-ai-starter-vector-store-neo4j` |
| Neo4j | `neo4j:5-community` Docker image with APOC core plugin |
| Relational | PostgreSQL 16 + Spring Data JPA + Flyway migrations |
| Chat memory | `spring-ai-starter-model-chat-memory-repository-jdbc` (Postgres) |
| Parsing | `com.github.javaparser:javaparser-symbol-solver-core` |
| HTTP client | Spring `RestClient` (no `RestTemplate`, no WebClient unless needed for SSE) |
| Retry | Spring Retry |
| Frontend | React 19, TypeScript, Vite, Tailwind CSS v4, Lucide icons, TanStack Query, `react-force-graph-2d` |
| Tests | JUnit 5, Mockito, AssertJ, Testcontainers (Neo4j + Postgres), Vitest for frontend |
| Local webhook tunnel | smee.io (free) via `smee-client` |

Resolved at Phase 1 (2026-12-07): Spring Boot **3.5.16**, Spring AI BOM **1.1.8**, JavaParser **3.28.2**,
Maven **3.9.9** (wrapper). Testcontainers version is managed by the Boot BOM.

If unsure about an API for these exact versions, check the official docs for that version before writing code.

## Architecture

### Persistence split (polyglot, deliberate)
- **Neo4j** = code knowledge graph + vector index (what the code *is*).
- **PostgreSQL** = operational data: repo configs, indexing jobs, PR review audit logs,
  review comments, webhook delivery log, chat memory (what *happened*).

### Graph model
Nodes
- `(:Repository {id, url, owner, name, defaultBranch, lastIndexedAt, lastCommitSha})`
- `(:File {id, path, packageName, contentHash})`
- `(:Class {id, name, fullName, kind /*CLASS|INTERFACE|ENUM|RECORD*/, annotations, startLine, endLine})`
- `(:Method {id, name, signature, fqSignature, returnType, parameters, annotations, startLine, endLine, contentHash, summary})`

Relationships
- `(:Repository)-[:HAS_FILE]->(:File)`
- `(:File)-[:DECLARES]->(:Class)`
- `(:Class)-[:HAS_METHOD]->(:Method)`
- `(:Class)-[:EXTENDS|IMPLEMENTS]->(:Class)`
- `(:File)-[:IMPORTS]->(:File)`
- `(:Method)-[:CALLS {resolved: boolean}]->(:Method)`

IDs are deterministic (e.g. `repoId + ":" + fqSignature`) so re-indexing upserts with `MERGE` instead of duplicating.
Create uniqueness constraints and indexes on startup.

### Vector index ↔ graph link (the "GraphRAG" join)
- Spring AI Neo4j VectorStore stores one `Document` per Method (and per Class) with embedding dimension **384**.
- Each Document's metadata contains `repoId`, `nodeId` (same id as the graph node), `filePath`, `startLine`, `endLine`.
- Retrieval = vector top-K → take `nodeId`s → Cypher expansion from those nodes. Document this clearly; it's the key interview talking point.

## Workflows

### 1. Repository indexing — `POST /api/repos/index` → `202 Accepted` + jobId
- Body: `{ repoUrl, branch? }`. GitHub auth uses `GITHUB_TOKEN` from env. **Never accept or store a PAT from a request body.**
- Run asynchronously; job status (`PENDING|RUNNING|SUCCEEDED|FAILED`, counts, error) stored in Postgres; `GET /api/repos/{id}/jobs/latest` for polling.
- Download the repo in **one request** via GitHub's zipball endpoint (`/repos/{owner}/{repo}/zipball/{ref}`), extract to a temp dir, keep only `*.java` under `src/main/java` (configurable), cap at a configurable max file count / size.
- Parse with JavaParser + symbol solver (`ReflectionTypeSolver` + `JavaParserTypeSolver` on the temp dir).
  - Resolvable calls → `CALLS {resolved:true}`. Unresolvable → best-effort match by name + arg count within repo, `resolved:false`. Never crash on one bad file: log, count it as skipped, continue.
- Skip re-embedding methods whose `contentHash` is unchanged since last index.
- Batch writes to Neo4j (UNWIND) — not one transaction per node.
- Delete the temp dir when done.

### 2. PR review webhook — `POST /api/webhooks/github`
- Read the **raw request body bytes**; verify `X-Hub-Signature-256` with HMAC-SHA256 and `GITHUB_WEBHOOK_SECRET`, using constant-time comparison (`MessageDigest.isEqual`). Invalid/missing → `401`.
- Handle `pull_request` actions `opened`, `synchronize`, `reopened`; ignore others with `204`. Respond to `ping` with `200`.
- Idempotency: store `X-GitHub-Delivery`; duplicate delivery → `202` without reprocessing.
- Return `202 Accepted` immediately; hand off to an `@Async` worker on a bounded `ThreadPoolTaskExecutor` (core/max/queue from config, `CallerRunsPolicy` or logged rejection — explain the choice in Javadoc).
- Worker pipeline:
  1. Fetch PR files + patches from GitHub. Parse unified diff hunks → changed line ranges per file.
  2. Map changed lines to `(:Method)` nodes via `startLine/endLine` overlap.
  3. **Graph context:** Cypher, 1–2 hops: upstream callers (`<-[:CALLS]-`), downstream callees (`-[:CALLS]->`), implementers/subclasses, importing files. Limit result size.
  4. **Semantic context:** vector top-K (configurable, default 5) using the changed code as query, filtered by `repoId`.
  5. Build a compact prompt (diff + subgraph summary + semantic snippets) within a configurable token budget; truncate lowest-priority context first.
  6. Call Gemini via `ChatClient ... .entity(PullRequestReviewResult.class)`. On parse/validation failure retry up to 2 times; then save a FAILED review with the error.
  7. **Validate every comment** against the diff: only lines that exist in the PR's changed hunks (RIGHT side) can be inline comments. Invalid locations are moved into the review body instead (GitHub returns 422 otherwise).
  8. Post one review via the Pull Request Reviews API with `event: COMMENT` (never APPROVE/REQUEST_CHANGES).
  9. Save the review + comments + impacted components + timing + model name in Postgres.
- Handle GitHub rate limits: read `X-RateLimit-Remaining`/`Retry-After`, back off, and surface a clear error.

Structured output (records):
```
PullRequestReviewResult(String overallSummary, RiskLevel riskScore,
                        List<String> impactedComponents, List<ReviewComment> comments)
ReviewComment(String filePath, int lineNumber, Severity severity, Category category,
              String issueDescription, String suggestedFix)
RiskLevel { LOW, MEDIUM, HIGH, CRITICAL }
Severity  { CRITICAL, WARNING, INFO }
Category  { SECURITY, PERFORMANCE_N_PLUS_ONE, BREAKING_CHANGE, BUG, EDGE_CASE, MAINTAINABILITY }
```

### 3. Codebase chat — `POST /api/chat` (SSE streaming)
- Body: `{ repoId, conversationId?, message }`. Streams tokens as Server-Sent Events.
- Retrieval: vector top-K → Cypher expansion (callers/callees) → context block with file paths + line numbers.
- Conversation memory: Spring AI `MessageWindowChatMemory` backed by the JDBC (Postgres) repository; explicit `conversationId`.
- Answers must cite `filePath:line` for claims; say "not found in the indexed code" instead of guessing.
- Note: streaming and `.entity()` don't mix — chat is free text, review is structured.

### 4. Dashboard (React)
1. **Repositories** — index form, job status polling, counts (files, classes, methods, call edges, resolved %).
2. **PR Reviews** — filterable list (repo, risk, date), risk/severity badges, expandable comments with suggested fixes, impacted components.
3. **Codebase Chat** — streaming chat with conversation list; clickable `filePath:line` citations.
4. **Dependency Visualizer** — `react-force-graph-2d` showing the impacted subgraph for a selected PR (changed methods highlighted, callers/callees colored). Backed by `GET /api/reviews/{id}/graph`.

## Code standards
- Packages: `controller`, `service`, `graph` (Neo4j entities/repos/Cypher), `persistence` (JPA), `parser`, `github`, `ai` (prompts, schemas, advisors), `config`, `exception`, `dto`.
- Records for all DTOs; constructor injection only; `@RestControllerAdvice` returning RFC 7807 `ProblemDetail`.
- Prompts live in `src/main/resources/prompts/*.st`, not in Java strings.
- Secrets only via env vars: `GEMINI_API_KEY`, `GEMINI_CHAT_MODEL`, `GITHUB_TOKEN`, `GITHUB_WEBHOOK_SECRET`, `NEO4J_PASSWORD`, `POSTGRES_PASSWORD`. Provide `.env.example`; `.env` is git-ignored.
- Javadoc on non-trivial classes explaining **why** (trade-offs), not what.
- No placeholders, no `// TODO`, no fake data in production code. Code must compile and run.
- Structured logging with a correlation id per webhook delivery / indexing job.
- Expose `/actuator/health` (include Neo4j + Postgres).

## Phase plan
Each phase must end with: code compiles (`./mvnw -q verify` and/or `npm run build`), relevant tests pass,
`docker compose up` still works, a short summary of what was built and how to try it, update the
**Progress** section below, `git commit`, then **stop and wait** for me.

1. **Skeleton & infra** — folder structure, `pom.xml`, Maven wrapper, `application.yml` (+ `application-local.yml`), `docker-compose.yml` (Neo4j community + APOC, Postgres, backend, frontend placeholder build later), `.env.example`, `.gitignore`, health check runs.
2. **Graph domain** — Neo4j `@Node` entities, repositories, constraints/indexes, Cypher traversal queries, VectorStore config (384 dims), Flyway baseline for Postgres tables.
3. **GitHub client + indexer** — `RestClient` GitHub client (zipball, PR files, reviews), JavaParser extraction, indexing job pipeline, `POST /api/repos/index`, job polling. Parser unit tests on fixture Java files.
4. **Hybrid retriever + review engine** — diff hunk parser, line→method mapping, graph + vector retriever, prompt templates, `PullRequestReviewResult`, retry/validation. Testable via an internal endpoint that reviews a given PR number without a webhook.
5. **Webhook + async worker** — HMAC verification, idempotency, executor config, comment validation, review publisher, audit persistence. Tests for HMAC (valid/invalid/missing) and diff-line validation.
6. **Codebase chat** — SSE endpoint, JDBC chat memory, citation formatting.
7. **Frontend part 1** — Vite app, layout, API client, Repositories + PR Reviews views, Dockerfile, wire into compose.
8. **Frontend part 2** — Chat view (SSE) + Dependency Visualizer.
9. **Hardening & docs** — Testcontainers integration tests, README with Mermaid architecture diagram, setup guide (AI Studio key, GitHub token scopes, smee.io webhook setup), demo walkthrough on a small public repo.

## Progress
- [x] Phase 1 — skeleton & infra (2026-12-07). Server compiles, packages and passes unit tests
  (`CorrelationIdFilterTest`). Still to verify: `ApplicationHealthTest` (Testcontainers) and
  `docker compose up` — Docker Desktop failed with image-store I/O errors because the Mac's disk was nearly full.
  Re-run both at the start of Phase 2 once disk space is free.
- [x] Phase 2 — graph domain (2026-12-07). `@Node` records + repositories, `GraphSchemaInitializer`
  (constraints/indexes), `GraphTraversalRepository` (line→method mapping, bounded 1–2 hop expansion,
  stats, content hashes), `CodeVectorIndex` on Spring AI Neo4jVectorStore (label `CodeEmbedding`,
  384 dims, cosine) + `EmbeddingDimensionVerifier`, explicit JPA + Neo4j transaction managers
  (`PersistenceConfig`), Flyway `V1__baseline.sql` + JPA entities/repositories.
  Unit tests pass (incl. the real local ONNX model). **Pending:** the 10 Testcontainers `*IT` tests
  (graph traversal, GraphRAG join, persistence, health) and `docker compose up` — Docker Desktop's
  storage was corrupted (disk 99% full). Free space, restart/repair Docker, then run `./mvnw verify`
  and fix anything the ITs reveal before starting Phase 3.
  Test convention: `*Test` = unit (surefire), `*IT` = Testcontainers (failsafe, runs in `verify`).
- [x] Phase 3 — GitHub client + indexer (2026-12-07). `GitHubClient` (RestClient; repo, commit SHA, zipball
  streamed with size cap, PR files paginated, COMMENT-only reviews; rate-limit wait/fail-fast),
  `SourceArchiveExtractor` (zip-slip/zip-bomb safe, source-root filter), `JavaSourceParser` (2-pass JavaParser +
  symbol solver; resolved vs name+arity fallback calls; inheritance; imports; Javadoc summaries),
  `GraphWriter` (batched UNWIND), `CodeEmbeddingSynchronizer` (re-embeds only changed hash incl. line span),
  `IndexingJobRunner` on bounded executor, `POST /api/repos/index`, `GET /api/repos[/{id}[/jobs/latest]]`.
  Repo id format changed to `owner~name` (URL-safe). Unit + MockMvc tests pass; graph/IT pending Docker.
- [x] Phase 4 — hybrid retriever + review engine (2026-12-07). `UnifiedDiffParser` (old-side ranges for graph
  mapping, new-side commentable lines, line-annotated diff for the prompt), `HybridRetriever` (rename-aware
  line→method seeds, bounded expansion, neighbour snippets, repo-filtered vector top-K excluding seeds),
  `ReviewPromptBuilder` (token budget, lowest-priority context dropped first, `prompts/review-*.st`),
  `ReviewGenerator` (native JSON mode + `.responseEntity()`, Bean Validation, separate retry budgets for bad
  answers vs 429/503 backoff, fail-fast on daily quota and non-retryable 4xx), `POST /api/internal/reviews/preview`
  (no posting). Spring AI's own retry disabled (`spring.ai.retry.max-attempts: 1`). Unit tests pass; opt-in live
  test `GEMINI_LIVE_TEST=true ./mvnw test -Dtest=ReviewGeneratorLiveTest` passed against the real free-tier API.
- [x] Phase 5 — webhook + async worker (2026-12-07). `POST /api/webhooks/github` (raw-byte HMAC-SHA256 via
  `WebhookSignatureVerifier`, `MessageDigest.isEqual`, fail-closed without secret; JSON only; ping 200; PR
  opened/synchronize/reopened 202; others 204), `WebhookDeliveryService` idempotency ledger (Persistable PK
  insert; FAILED deliveries may be redelivered), `ReviewSubmitter` → `ReviewWorker` (@Async reviewExecutor,
  AbortPolicy → 503), `ReviewPipeline`, `ReviewCommentPlanner` (RIGHT-side hunk lines only, path normalising,
  severity-first inline cap), `ReviewPublisher` (one COMMENT review; 422 → all-in-body retry),
  `ReviewAuditService` (short transactions per step), Flyway `V2__review_metadata.sql`, `GET /api/reviews`,
  `/api/reviews/{id}`, `/api/reviews/{id}/graph`, `POST /api/internal/reviews` (manual async run).
- [x] Phase 6 — codebase chat (2026-12-07). `POST /api/chat` streams SSE (`meta` with numbered sources → `token`…
  → `done` with citations | `error`); `CodebaseRetriever` (vector top-K + 1-hop CALLS expansion, callers/callees
  listed per match, neighbour code within token budget); `CitationExtractor` verifies `path:line` against
  retrieved ranges; explicit memory: `MessageWindowChatMemory` over Spring AI `JdbcChatMemoryRepository`
  (only question + final answer stored, nothing on failure); 429/503 retried only before the first token;
  conversation list/messages/delete endpoints; Flyway `V3__chat.sql` (Spring AI memory table + `chat_conversation`).
  **Known upstream bug:** Spring AI 1.1.8 `GoogleGenAiChatModel` streaming calls `modelVersion().get()` and
  Gemini 3.5 chunks omit it, so chat streams through `GeminiChatStreamer` (GenAI SDK `Client` bean). Reviews
  (blocking) still use `ChatClient`. Live opt-in test `ChatServiceLiveTest` passed.
- [x] Phase 7 — frontend part 1 (2026-12-07). Vite 8 + React 19.3 + TS 5.9 + Tailwind 4.3 + TanStack Query 5 +
  Lucide; hash router (no routing dependency); typed `api()` client mapping ProblemDetail → `ApiError`; query
  hooks with polling only while jobs/reviews are in flight; Repositories view (index form, job status, graph
  stats, resolved %) and PR Reviews view (repo/risk/date filters, pagination, expandable findings with
  suggested fixes, impacted components, GitHub link). `client/Dockerfile` (node:24 build → nginx with
  unbuffered `/api` proxy), compose service on :3000. 9 Vitest tests pass. `.npmrc` uses
  `legacy-peer-deps=true` (npm 10.9 arborist crashes on this peer set). TypeScript kept on 5.9 (7.x is the
  new native compiler; not needed here).
- [x] Phase 8 — frontend part 2 (2026-12-07). Codebase Chat: `streamChat` reads SSE from a `fetch` POST
  (incremental `SseParser`), conversation sidebar (list/delete), stored history replay, live sources panel,
  safe Markdown subset renderer (no HTML injection) turning `path:line` into GitHub links pinned to the indexed
  commit, unverified citations flagged ⚠, stop button (AbortController). Dependency Visualizer:
  `react-force-graph-2d` lazily loaded (own 238 kB chunk), nodes coloured by impact role, dashed unresolved
  calls, arrowheads, role legend toggles, node details panel, truncation notice. 21 Vitest tests pass.
- [x] Phase 9 — hardening & docs (2026-12-07). `EndToEndReviewIT` (Testcontainers Neo4j + Postgres, local
  `GitHubStub` HttpServer, mocked `ChatModel`): zipball indexing → GraphRAG join → signed webhook (401 /
  duplicate / ignored) → comment placement → posted COMMENT review → audit → graph endpoint. README rewritten:
  Mermaid architecture + review sequence diagrams, GraphRAG join, setup guide (AI Studio key, fine-grained token
  scopes, webhook secret, smee.io), demo walkthrough, API, configuration, testing, trade-offs, limitations.
  `./mvnw verify -DskipITs`: 106 unit tests pass (2 opt-in live tests skipped); client: build + 21 Vitest pass.

- [x] Verification (2026-12-08). Docker fixed; `./mvnw verify`: 106 unit + all 11 `*IT` pass. ITs found a real
  bug: Spring AI's Neo4j `similaritySearch` filters by `repoId` *after* the ANN top-K, so other repos' code
  crowded out results. `CodeVectorIndex.search` now does an exact per-repo `vector.similarity.cosine` scan
  (index `code_embedding_repo` on `metadata.repoId`). `docker compose up --build`: all 4 services healthy;
  smoke-tested via :3000 — indexed spring-petclinic (25 files, 92 methods, 86% resolved calls), streamed a
  cited chat answer, ran an unposted review of PR 2759 (`publish:false`), graph page renders.
- [x] Chat citations (2026-12-08). Context headers no longer carry `[n]` numbers (the model copied them as
  unlinkable "[2]" citations); `chat-system.st` requires backticked full `path:line`/`path:start-end`, specific
  lines, never numbered refs. Live petclinic check: 5/5 citations `path:line`, all verified. Chat failures now
  log the most specific cause (the Gemini SDK wraps it).
- [x] MVC async executor (2026-12-08). Boot's `applicationTaskExecutor` backs off because we define executors,
  so SSE writes fell back to `SimpleAsyncTaskExecutor` (new thread per token batch). `AsyncConfig` adds
  `mvcAsyncExecutor` (`app.async.web`, CallerRunsPolicy = backpressure, never cuts a stream) wired via a
  `WebMvcConfigurer` bean; `AsyncConfigTest` checks the wiring. Verified 2026-12-08: `./mvnw verify` 107 unit + 11 `*IT` pass; in compose a
  streamed chat no longer logs the `SimpleAsyncTaskExecutor` warning.
- [x] Live GitHub demo (2026-12-08). Public repo `Mannem-Srinivas/graphrag-pr-reviewer`; webhook (pull_request only,
  JSON, signed) → smee.io channel (`SMEE_URL` in `.env`) → `npx smee-client` → :8080. Indexed itself (134 files,
  421 methods, 494 call edges, 289 resolved). Demo PR #1 (`demo/filter-repos-by-owner`, never merge) got a
  COMMENT review 6 s after opening, with an inline PERFORMANCE finding on the in-memory owner filter.
