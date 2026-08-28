# Autonomous Software Engineering Agent

A multi-agent system that takes a GitHub issue, investigates the codebase, plans
a fix, writes the patch, runs the tests in an isolated sandbox, self-heals when
they fail, reviews its own diff for security and scope, and waits for a human
before opening a draft pull request.

**Java 21 · Spring Boot 3 · Google Gemini · React 18 · TypeScript · Docker**

---

## Operating modes — read this first

Every external dependency has a fallback, and the system **always tells you
which one is active** via `GET /`, `GET /api/settings`, the startup logs, and a
banner in the UI.

| Subsystem | Live | Fallback | Enabled by |
|---|---|---|---|
| Reasoning | Gemini inference | Scripted placeholders (`llm_mode: mock`) | `swe.llm.api-key` |
| Test execution | Network-isolated Docker container | Host subprocess, **no isolation** | `swe.sandbox.mode=docker` |
| Pull requests | Real draft PR via GitHub API | Simulated payload, nothing created | `swe.github.token` |
| Auth | GitHub OAuth + session JWT | Labelled `dev-stub` identity | `swe.auth.github-client-id`/`-secret` |
| Event bus | Redis pub/sub (multi-instance safe) | In-process (single instance only) | `swe.redis.enabled=true` |
| Retrieval | Gemini embeddings + vector search | Hashed lexical vectors | `swe.llm.api-key` |
| Code parsing | — | Regex (see *Known limitation*) | — |

A transient model overload is **retried with exponential backoff**. Only after
retries are exhausted does it fall back to a fixture, and the run is then
recorded as `llm_mode: "degraded"` — never as `"live"`. In mock mode the bundled
JWT walkthrough still runs end to end, because `MockFixtures` contains responses
written to match `sample-target-repo`; outside that scenario mock responses are
deliberately non-committal and never approve a review.

---

## Architecture

```
┌──────────────────────────────────────────────────────────────┐
│  FRONTEND — React 18 + TypeScript + Tailwind                 │
│  Live timeline │ Plan & root cause │ Diff │ Tests │ PR gate  │
└───────────────────────────┬──────────────────────────────────┘
                            │ REST + WebSocket
┌───────────────────────────▼──────────────────────────────────┐
│  API — Spring Boot 3 (MVC + Java 21 virtual threads)         │
│  Runs │ Repos │ OAuth │ Webhooks │ WS broadcaster            │
└───────────────────────────┬──────────────────────────────────┘
                            │
┌───────────────────────────▼──────────────────────────────────┐
│  AGENT GRAPH — explicit state machine (SweGraph)             │
│                                                              │
│  Planner → Explorer → Analyzer → Coder → Tester              │
│                          ↑                  │                │
│                          │        [red] → Debugger ↺ (×3)    │
│                          └── [rejected] ←┐  │                │
│                          Reviewer ←──────┴──┘                │
│                              ↓                               │
│                       Human approval  →  Draft PR            │
└───────────────────────────┬──────────────────────────────────┘
                            │
        ┌───────────────────┼───────────────────┐
        ▼                   ▼                   ▼
┌────────────────┐ ┌────────────────┐ ┌────────────────────┐
│  TOOLS         │ │  PERSISTENCE   │ │  SANDBOX           │
│ GitHub REST    │ │ JPA + Flyway   │ │ Docker container   │
│ Real git ops   │ │ H2 / Postgres  │ │ network: none      │
│ Surgical patch │ │ Checkpoints    │ │ CPU + memory caps  │
│ Code intel     │ │ Embeddings     │ │ Hard timeout       │
│ Semantic search│ │ Redis events   │ │ Output parsing     │
└────────────────┘ └────────────────┘ └────────────────────┘
```

---

## Quickstart

You need **two terminals**: one backend, one frontend.

First time only — create your local config from the template and add your keys:

```bash
copy backend-java\src\main\resources\application-local.yml.example backend-java\src\main\resources\application-local.yml
```

**Terminal 1 — backend:**

```bash
cd backend-java; $env:SPRING_PROFILES_ACTIVE="local"; mvn spring-boot:run
```

**Terminal 2 — frontend:**

```bash
cd frontend; npm install; npm run dev
```

Open <http://localhost:3000>. The backend serves port 8000, which is what the
frontend's Vite proxy targets.

See [CONFIGURATION.md](CONFIGURATION.md) for turning each fallback into the real
thing.

---

## Verifying it works

```bash
cd backend-java; mvn test
```

**58 tests** covering the graph's routing table, patch safety, sandbox output
parsing, git operations, the mock/live boundary, retry classification, vector
search, and the full HTTP surface.

A one-shot diagnostic of the whole stack:

```bash
python health_check.py
```

For a live end-to-end check, start both terminals and:

1. Open <http://localhost:3000> and click **Start Autonomous Run**.
2. Pick the bundled `demo-org/demo-project` and the expired-JWT issue.
3. Watch the timeline: Planner → Explorer → Analyzer → Coder → Tester →
   (Debugger if red) → Reviewer → **awaiting approval**.
4. Inspect the diff, the test output, and the review scorecard.
5. Click **Approve** to commit, push, and open a draft PR.

The bundled [`sample-target-repo/`](sample-target-repo/) contains a real bug —
`verify_token()` validates the HMAC signature but never checks the `exp` claim,
so expired tokens authenticate.

---

## Safety properties

- **Human gate before any GitHub write.** The PR node is unreachable until
  someone calls the approve endpoint.
- **No silent whole-file rewrites.** A patch whose target snippet does not match
  is refused, not applied over the file.
- **Workspace sandboxing.** Every read and write is path-traversal checked
  against the run's root.
- **git can never hang.** Credential prompting is disabled and every command has
  a timeout, so an unauthenticated push fails fast instead of blocking on a
  dialog.
- **Push tokens are never persisted** to `.git/config` — injected for the push,
  then the remote is removed.
- **Webhook signatures are mandatory** when a secret is configured; comparison is
  constant-time.
- **The reviewer sees real test results**, and the sandbox that actually ran is
  recorded on every result so a local fallback never reads as isolation.

---

## Layout

```
autonomous-swe-agent/
├── backend-java/        Spring Boot API + agent graph  (see its own README)
├── frontend/            React + TypeScript dashboard
├── docker/              Compose stack + sandbox images
├── sample-target-repo/  Demo repo with a real JWT bug
├── CONFIGURATION.md     How to turn each fallback into the real thing
└── health_check.py      One-shot "what is working?" diagnostic
```

---

## Known limitation

Target-repository Python is parsed with **regexes, not a full AST**. The JVM has
no equivalent of Python's `ast` module. Ordinary `def`/`class` declarations are
found reliably across Python, JS/TS and Java, but declarations split across
lines are missed and scope is not resolved.

`parserBackend()` reports `"regex"` and `/api/settings` surfaces it as a
warning. Closing it means tree-sitter JNI bindings behind the existing
`CodeIntelligence` interface — nothing else changes. In practice the impact is
limited: it affects which files the Explorer *ranks* as relevant, and semantic
embedding search compensates when a Gemini key is configured.
