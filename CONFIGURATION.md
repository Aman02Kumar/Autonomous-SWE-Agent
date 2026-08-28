# Configuration — clearing the startup warnings

Every warning names a fallback the system is running on. All of them are
configuration; none require code changes, except the last, which is a documented
platform limitation.

## Where configuration lives

Spring Boot does **not** read `.env` files. Local settings go in a gitignored
YAML file:

```bash
copy backend-java\src\main\resources\application-local.yml.example backend-java\src\main\resources\application-local.yml
```

Activate it when starting:

```bash
cd backend-java; $env:SPRING_PROFILES_ACTIVE="local"; mvn spring-boot:run
```

Environment variables override the file, so `$env:GEMINI_API_KEY="..."` also
works, as does anything your deployment's secrets manager injects.

Check what is actually active at any time:

```bash
curl http://localhost:8000/api/settings
```

---

## 1. "No Gemini API key: agents return scripted placeholders"

Get a key at <https://aistudio.google.com/apikey>, then in
`application-local.yml`:

```yaml
swe:
  llm:
    api-key: "your-key-here"
    model: gemini-flash-latest
```

**Verify:** `/api/settings` reports `"llm_mode": "live"`, and the MOCK MODE block
disappears from the startup log.

### Use a "latest" alias, not a pinned version

The original default, `gemini-2.5-flash`, now returns:

```
404 NOT_FOUND: This model is no longer available to new users.
```

It still appears in `ListModels` but cannot be called. The default is therefore
**`gemini-flash-latest`**, which tracks the current flash model and cannot be
retired underneath you. Embeddings default to **`gemini-embedding-001`** (3072
dimensions).

### Free-tier quota is small

Measured: **20 `generateContent` requests per day, per model.** One full agent
run uses 4–6, so roughly **3–4 runs per day** before:

```
429 RESOURCE_EXHAUSTED: Quota exceeded ... limit: 20
```

`gemini-pro-latest` 429s immediately on a free key — pro is not included. Enable
billing for real volume.

### "degraded" is not "live"

Transient `503 high demand` responses are common on shared capacity. The client
**retries with exponential backoff** (`swe.llm.max-attempts`, default 4). Only if
it still cannot reach the model does it fall back, logging:

```
DEGRADED - falling back to a scripted fixture ... This output is NOT real reasoning.
```

The run is then recorded as `llm_mode: "degraded"`, never `"live"`. Hard errors —
bad key, exhausted quota, unknown model — are not retried, because waiting cannot
fix them.

> Tests never call the API. They construct the client without a key, so the suite
> is deterministic and consumes no quota.

---

## 2. "Tests run as local subprocesses with no isolation"

This is the most important one. Without isolation, a test suite the agent
*generated* executes on your host with your permissions and full network access.

1. **Start Docker Desktop** and confirm the daemon is up:

   ```bash
   docker version
   ```

   A `Server:` section must appear. Client-only means it is still starting.

2. In `application-local.yml`:

   ```yaml
   swe:
     sandbox:
       mode: docker
   ```

Containers run with `--network none`, `--memory 2g`, `--cpus 2`,
`--pids-limit 256`, and a hard timeout.

**Verify:** `/api/settings` shows `"effective_sandbox_mode": "docker"`, and the
test console header reads "Docker sandbox" rather than "local subprocess".

> The runner falls back to the local path automatically if the daemon is
> unreachable, and logs the downgrade — it never silently pretends to be isolated.

---

## 3. "No GitHub token: pull requests are simulated"

Create a token at <https://github.com/settings/tokens>:

- **Fine-grained** (preferred): select **one specific repository**, then grant
  *Contents: read and write* and *Pull requests: read and write*.
- **Classic**: the `repo` scope.

```yaml
swe:
  github:
    token: "github_pat_..."
    default-owner: "your-username"
```

> **Scope this narrowly.** A fine-grained token with "all repositories" gives an
> autonomous agent push access to every repo you own. It commits, force-pushes
> its working branch, and opens pull requests without asking. Point it at a
> single throwaway repository until you trust its output.

**Verify:** `/api/settings` reports `"github_mode": "live"`. Approving a run then
commits, pushes, and opens a real draft PR instead of a `?simulated=1` URL.

**Webhooks:** if you expose `/api/webhooks/github`, also set
`swe.github.webhook-secret`. Until you do, the endpoint accepts unverified
deliveries and warns on each one.

---

## 4. "In-process event bus: live updates break with more than one instance"

Only matters if you run more than one backend instance. On a single instance the
in-process bus is correct and faster. The failure mode is specific: with two
instances, a browser connected to A sees no updates for a run executing on B.

Start Redis (`redis-server`, or `docker run -p 6379:6379 redis:7-alpine`), then:

```yaml
swe:
  redis:
    enabled: true
```

**Verify:** `/api/settings` reports `"event_bus_backend": "redis"`.

> If Redis is enabled but unreachable, the app logs the failure and falls back to
> the in-process bus rather than refusing to boot.

---

## 5. "GitHub OAuth is not configured: dev-stub identity"

Without OAuth, `/api/auth/me` returns a clearly-labelled `dev-stub` user. Nobody
is really signed in — the UI works, but there is no authentication.

Register an OAuth app at <https://github.com/settings/developers> with callback
URL `http://localhost:8000/api/auth/github/callback`, then:

```yaml
swe:
  auth:
    github-client-id: "Iv1...."
    github-client-secret: "...."
    # MUST be >= 32 bytes. Generate: openssl rand -base64 48
    secret-key: "a-long-random-secret-at-least-32-bytes-long"
    allow-weak-secret: false
    # true once you are behind HTTPS
    cookie-secure: false
```

**Verify:** `/api/auth/status` reports `"mode": "oauth"`, and
`/api/auth/github/login` redirects to GitHub instead of returning 503.

The session JWT is delivered in an `httpOnly` cookie, so it never lands in
browser history, logs, or a `Referer` header. OAuth `state` is single-use and
expires after 10 minutes.

---

## 6. "Code retrieval uses hashed lexical vectors"

Clears automatically once a Gemini key is set — the same key powers embeddings.
`/api/settings` then reports `"retrieval_backend": "gemini"`.

The lexical fallback is a deterministic hashed bag-of-tokens vector that splits
`snake_case` and `camelCase` identifiers. It is meaningfully better than
substring matching and honest about not being semantic.

Disable semantic retrieval entirely with `swe.search.semantic-enabled: false`.

---

## 7. "Python sources are parsed with regexes, not a full AST"

**Not configurable — a platform limitation.**

The JVM has no equivalent of Python's `ast` module. `CodeIntelligence` uses
line-oriented regexes: reliable for ordinary `def`/`class`/method declarations in
Python, JS/TS and Java, but it misses declarations split across lines and cannot
resolve scope.

Closing it means tree-sitter JNI bindings behind the existing `CodeIntelligence`
interface — native grammar libraries per platform, nothing else changes.

**Impact is limited.** It affects which files the Explorer *ranks* as relevant,
and semantic embedding search compensates once a Gemini key is configured.

---

## Recommended order

1. **Docker Desktop** — biggest safety win.
2. **Gemini key** — turns a scripted demo into a working agent, and enables
   semantic retrieval at the same time.
3. **Redis** — only if you run more than one instance.
4. **GitHub token** — only when you want real PRs. Use a throwaway repo first.
5. **OAuth** — only when more than one person uses the dashboard.

Run `python health_check.py` at any point to see exactly where you stand.
