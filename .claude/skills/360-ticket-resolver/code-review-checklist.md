# Code Review Checklist — Policy Enforcer

This file is loaded by the `/fix-bug` skill during Phase 4 (Code Review).
It has two sections: **Generic** (applies to any project) and **Project-Specific** (applies to this codebase only).

---

## Section 1 — Generic Code Review (Applies to Any Project)

### Correctness
- Does the change do what the ticket/requirement describes?
- Are all execution paths (happy path, error path, edge cases) correct?
- Are boundary conditions handled (empty collections, null inputs, zero, max values)?
- Are there any off-by-one errors in loops or index access?
- Is concurrency handled correctly — no race conditions, deadlocks, or lost updates?

### Security
- Is all user-supplied input validated and sanitised before use?
- Are there any SQL injection, XSS, command injection, or path traversal risks?
- Is sensitive data (passwords, tokens, PII) never logged or exposed in responses?
- Are authentication and authorisation checks present where needed?
- Are new dependencies free of known CVEs?

### Error Handling
- Are all exceptions caught at the right level — not swallowed silently?
- Are error messages meaningful for debugging without leaking internals to callers?
- Are external calls (network, DB, file system) protected against failure?
- Is the system left in a consistent state after an error?

### Performance
- Are there N+1 queries or redundant repeated calls inside loops?
- Are expensive operations (network, disk, computation) cached where appropriate?
- Are large collections streamed or paginated rather than loaded entirely into memory?
- Are there any obvious memory leaks (unclosed resources, unbounded caches)?

### Maintainability & Readability
- Are names (variables, methods, classes) clear and intention-revealing?
- Are methods short and focused on a single responsibility?
- Is duplicated logic extracted into a shared helper rather than copy-pasted?
- Are magic numbers and hardcoded strings replaced with named constants?
- Do comments explain *why*, not *what* (the code already shows what)?

### Testing
- Does the change include tests that would catch a regression?
- Do tests cover the happy path, error paths, and edge cases?
- Are tests independent — no shared mutable state between test cases?
- Do tests assert behaviour, not implementation details?

### Logging & Observability
- Are log statements at the correct level (DEBUG/INFO/WARN/ERROR)?
- Do log messages include enough context (IDs, values) to diagnose issues?
- Are there no logs that print sensitive data?

### API & Interface Design
- Is the public interface minimal — only what callers need is exposed?
- Are breaking changes to existing APIs flagged and justified?
- Are new endpoints or methods backwards-compatible?

### Dependencies & Build
- Does the change compile cleanly with no warnings?
- Are new dependencies necessary, well-maintained, and licence-compatible?
- Are unused imports and dead code removed?

---

## Section 2 — Project-Specific Code Review (Policy Enforcer)

> Maintained by the team. Add internal intricacies, known pitfalls, and tech-stack rules here.

### Architecture Rules
- No Spring, Quarkus, or DI frameworks — this project uses manual singletons (`getInstance()`)
- All services must be singletons with a private constructor and `static INSTANCE` field
- Javalin 6.x is the HTTP layer — use `Context` for all request/response handling
- LangChain4j 1.0.0-beta2 for LLM and embedding interactions — check API compatibility

### Java Style
- Java 21 — use `var`, records, pattern matching, sealed classes where appropriate
- Blank line after every opening `{`
- Closing `}` on its own line always
- Small, focused methods with single responsibilities
- Never swallow exceptions silently — always log at minimum

### LLM / AI Layer
- System prompts must never include user-controlled content without sanitisation
- All LLM JSON responses must go through `stripMarkdownFences()` before parsing
- Always handle null root from `parseLlmJson` gracefully — never NPE on LLM failure
- Model name `gpt-4o-mini` for enforcer, `gpt-4o` for session agent — do not swap
- LLM call failures must return a graceful `EnforcerMessage` / `AgentResponse`, never throw

### Embedding / RAG Layer
- `EmbeddingService` is a singleton — never instantiate directly
- `search()` returns results ordered by cosine similarity descending — do not re-sort
- Source blacklist (`removedSources`) must be checked before adding any candidate chunk
- Deduplication (`isDuplicate` / Jaccard) must run on every chunk addition — search and custom
- `DEDUP_THRESHOLD = 0.80` — do not lower without discussion

### Session Management
- `SessionStore` links enforcer session → confirmed policies → session agent
- `EnforcerService.activeSessions` and `chatHistories` are `ConcurrentHashMap` — thread-safe reads, but individual history lists require `synchronized(list)` for writes
- Never call `SessionStore.storeConfirmedPolicies` outside the confirm flow

### API / Controller Layer
- All controllers are stateless — no instance fields
- Validate all required request fields and return 400 with `{"error": "..."}` for missing ones
- Return 503 if embedding store is not ready
- Return 404 for unknown session IDs

### Frontend (Angular)
- Standalone components only — no NgModules
- All API calls through `ApiService` — never use `HttpClient` directly in components
- State managed in component fields — no external state library
- `EnforcerAgentState` type must match backend states exactly

### Tests
- Integration tests preferred over unit tests
- No mocking of `EmbeddingService` or `SessionStore` — use real instances
- Test containers for any external dependencies
- Every bug fix must include a regression test that would have caught the original bug
