# Java Backend — Autonomous SWE Agent

A Spring Boot rewrite of the Python backend, built to run in a JVM environment.
It serves the **same REST + WebSocket API**, so the existing React frontend works
against either implementation without changes.

- **Java 21** (virtual threads), **Spring Boot 3.3**, **Maven**
- **Spring MVC** — not WebFlux: JPA is blocking, and virtual threads provide the
  concurrency without a reactive data stack
- **Spring Data JPA + Flyway**, H2 for local development, PostgreSQL for deployment
- **42 tests** (JUnit 5 + AssertJ + `@SpringBootTest`)

---

## Quickstart

```bash
cd backend-java
mvn spring-boot:run
```

API on `http://localhost:8080`. To drop straight into the existing frontend,
which proxies to port 8000:

```bash
mvn spring-boot:run -Dspring-boot.run.arguments=--server.port=8000
```

Run the tests:

```bash
mvn test
```

Build a runnable jar:

```bash
mvn package && java -jar target/autonomous-swe-agent-1.0.0.jar
```

---

## Configuration

Everything is in [`application.yml`](src/main/resources/application.yml) and reads
the **same environment variables as the Python backend**, so one `.env` drives
either:

| Variable | Default | Effect |
|---|---|---|
| `GEMINI_API_KEY` | *(empty)* | Empty ⇒ mock reasoning |
| `SANDBOX_MODE` | `local` | `docker` ⇒ isolated, capped, network-off test runs |
| `GITHUB_TOKEN` | *(empty)* | Empty ⇒ pull requests are simulated |
| `GITHUB_WEBHOOK_SECRET` | *(empty)* | When set, webhook signatures are mandatory |
| `DATABASE_URL` | H2 file | JDBC URL; use `jdbc:postgresql://…` for Postgres |
| `MAX_DEBUG_ATTEMPTS` | `3` | Self-healing retry budget |
| `MAX_REVIEW_ATTEMPTS` | `2` | Review→coder feedback budget |
| `CORS_ORIGINS` | `localhost:3000` | Explicit origins; `*` is unsafe with credentials |

Operating modes are reported at `GET /` and `GET /api/settings`, and logged
loudly at startup — running on mocks is fine, running on mocks unknowingly is not.

---

## How it maps to the Python backend

| Python | Java |
|---|---|
| FastAPI | Spring MVC + virtual threads |
| Pydantic models | Java records + Jackson (`SNAKE_CASE`) |
| `pydantic-settings` | `@ConfigurationProperties` |
| SQLAlchemy + hand-rolled migration | Spring Data JPA + **Flyway** |
| **LangGraph** | [`SweGraph`](src/main/java/com/sweagent/graph/SweGraph.java) — explicit state machine |
| `asyncio.create_subprocess_exec` | [`ProcessRunner`](src/main/java/com/sweagent/tools/ProcessRunner.java) |
| `google-genai` SDK | `RestClient` against the Gemini REST API |
| `redis.asyncio` / in-memory bus | [`EventBus`](src/main/java/com/sweagent/service/EventBus.java) (in-process) |
| pytest | JUnit 5 |

### LangGraph has no JVM port

Rather than depend on a community port, the graph is an explicit dispatch loop.
It is nine nodes and three conditional routers — small enough that a state
machine is clearer than a framework, and checkpointing stays under our control
(`RunService` persists after every node). Routing is pure logic and unit-tested
in isolation in [`SweGraphRoutingTest`](src/test/java/com/sweagent/graph/SweGraphRoutingTest.java).

```
planner → explorer → analyzer → coder → tester
                                  ↑        │
                                  │   [failing & budget left] → debugger ─┐
                                  │                                       │
                                  └── [review rejected & budget left] ←┐  │
                                                                       │  │
                                  reviewer ←──────────────────────────┴──┘
                                      │
                               human_approval   ← pauses here
                                      │
                                  create_pr
```

---

## Known limitation: Python parsing

This is the one place the Java backend is **weaker** than the Python one.

The Python implementation parses target-repository Python files with the standard
library's `ast` module, producing an exact syntax tree. The JVM has no
equivalent, so [`CodeIntelligence`](src/main/java/com/sweagent/tools/CodeIntelligence.java)
uses line-oriented regexes. It reliably finds `def`/`class` declarations in
Python, JS/TS and Java, but misses declarations split across lines and cannot
resolve scope.

`codeIntelligence.parserBackend()` returns `"regex"`, and `/api/settings` surfaces
it as a warning. To close the gap, implement a tree-sitter JNI parser behind the
same interface — nothing else has to change.

Also deferred from this pass (present in the Python backend): **GitHub OAuth**,
the **pgvector semantic retrieval store**, and the **Redis event-bus backend**.
`/api/settings` is read-only here; configure credentials through the environment
or a secrets manager rather than writing them back to a config file.

---

## Safety properties (parity with the Python backend)

- **Human gate before any write to GitHub.** `create_pr` is unreachable until
  someone calls `POST /api/runs/{id}/approve`.
- **No silent whole-file rewrites.** `PatchTools` refuses to replace a file when
  the target snippet does not match, unless the patch sets `allow_full_rewrite`.
- **Workspace sandboxing.** Every read and write is path-traversal checked
  against the run's root.
- **git can never hang.** Credential prompting is disabled (`GIT_TERMINAL_PROMPT=0`,
  `GCM_INTERACTIVE=never`, stdin closed) and every command has a timeout, so an
  unauthenticated push fails fast instead of blocking on a dialog.
- **Push credentials are never persisted** — the token is injected into the remote
  URL for the push only, and the remote is removed afterwards.
- **Webhook signatures are mandatory** when a secret is configured; a missing
  header is rejected, not skipped. Comparison is constant-time.
- **The reviewer sees real test results**, and the sandbox that actually ran is
  recorded on every result so a local fallback never reads as isolation.

---

## Layout

```
src/main/java/com/sweagent/
  SweAgentApplication.java
  config/       AgentProperties, WebConfig (CORS/WS/executor), StartupReporter
  domain/       Enums, Models (records), AgentState
  llm/          LlmClient (live/mock boundary), MockFixtures, JsonSchemaGenerator
  agents/       Planner, Explorer, Analyzer, Coder, Tester, Debugger, Reviewer
  graph/        SweGraph — state machine, routing, PR node
  tools/        FileTools, PatchTools, GitTools, CodeIntelligence,
                SandboxRunner, GitHubTools, ProcessRunner
  persistence/  Entities + Spring Data repositories
  service/      RunService (lifecycle, checkpoints), EventBus
  api/          Run/Repo/Settings/Webhook controllers, WS handler, DTOs, mapper
src/main/resources/
  application.yml
  db/migration/V1__initial_schema.sql
src/test/java/com/sweagent/
  ApiIntegrationTest, SweGraphRoutingTest, ToolsTest, GitToolsTest, MockFixturesTest
```
