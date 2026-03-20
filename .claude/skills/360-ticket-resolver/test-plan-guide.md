# Test Plan Guide — Policy Enforcer

This file is loaded by the `/fix-bug` skill during Phase 5 (Iterative Test Plan).
It has two sections: **Generic** (applies to any project) and **Project-Specific** (applies to this codebase only).

---

## Section 1 — Generic Test Plan (Applies to Any Project)

### Test Strategy

Choose the right level for each test case:

| Level | Purpose | When to use |
|---|---|---|
| Unit | Verify a single function/method in isolation | Pure logic, parsers, formatters, calculations |
| Integration | Verify interactions between real components | Service + DB, API endpoint + service layer |
| E2E | Validate a full user workflow end-to-end | Critical user journeys, smoke tests |

Default to **integration tests** for bug fixes — they catch real interaction failures that unit tests miss. E2E tests are expensive; use them sparingly for the most critical paths only.

### Mandatory Test Cases for Every Bug Fix

**TC-Regression** — Reproduce the original bug
- Must fail *before* the fix and pass *after*
- This is the most important test case; write it first
- Reference the ticket ID in a comment

**TC-Happy Path** — Normal flow still works
- Call the affected component with valid, representative input
- Assert status and correct response shape

**TC-Error Conditions** — System handles failures gracefully
- Missing/null required inputs → correct error response
- Invalid data → validation error, not a 500
- External dependency failure → graceful degradation

**TC-Edge Cases** — Boundary and extreme values
- Empty collections, null inputs, zero, minimum, maximum
- One value below and one above each boundary
- Single-item collections where "many" is the norm

**TC-Idempotency** — Repeat calls produce consistent results
- For any operation that mutates state, calling it twice should produce the same result as calling it once
- No accidental duplicate creation on retry

### Test Independence

- Each test must set up its own data — no reliance on another test's side effects
- Tests must be runnable in any order and in isolation
- Tests must be deterministic — same input always produces same outcome
- No shared mutable state between test cases; reset state in `@BeforeEach`

### Naming Convention

Use the pattern: `methodOrScenario_stateUnderTest_expectedBehaviour`

```
removedSource_searchedAgain_doesNotReappear()
startSession_embeddingStoreNotReady_returns503()
addCustomConstraint_duplicateText_storedOnlyOnce()
```

Names are documentation — clarity over brevity. Long names are fine.

### What to Assert

- **Always** assert the HTTP status code or return value
- Assert the **shape and key fields** of the response, not internal implementation details
- Assert **observable side effects** (state changes, records created) not private method calls
- Do NOT assert log output or internal counters — test behaviour, not mechanics
- One logical behaviour per test; use parameterised tests for multiple input variants

### What NOT to Test

- Private methods or internal implementation — test through the public interface
- LLM / AI response *content* — non-deterministic; assert structure (fields present, types correct), not wording
- Log output — observable behaviour only
- Framework internals — trust the framework
- Scenarios that cannot occur given the system's own invariants

### Security Test Cases (include when the bug touches auth, input, or data)

- Unvalidated user input reaching a sensitive operation → must be rejected
- Unauthenticated access to a protected endpoint → must return 401/403
- Sensitive data (tokens, passwords, PII) must not appear in responses or logs

### Performance (include when the bug touches a hot path)

- Assert response time stays within an acceptable bound under normal load
- Verify no N+1 queries or repeated expensive calls introduced by the fix

### Entry / Exit Criteria

- **Entry**: build compiles, test environment available, test data seeded
- **Exit**: all test cases pass with exit code 0, no tests skipped or disabled

---

## Section 2 — Project-Specific Test Plan (Policy Enforcer)

> Maintained by the team. Add internal intricacies, known pitfalls, and project-specific test patterns here.

### Testing Philosophy

- **Integration tests are the default** — unit tests only for pure logic (parsers, Jaccard similarity, formatters)
- **No mocking of core services** — `EmbeddingService`, `SessionStore`, and `EnforcerService` must be real instances
- **Every bug fix requires a regression test** that would have caught the original bug — if it cannot be written, the fix is not complete

### Starting the Application Under Test

The app is a plain Java main-class app (no Spring). Start it in-process for integration tests:

```java
// Start Javalin app on a random port
App app = new App();
app.start(0); // 0 = OS-assigned port
int port = app.port();
// Tear down in @AfterEach or @AfterAll
app.stop();
```

### HTTP Client

Use Java 11+ `HttpClient` — no RestAssured or other DSL unless already present:

```java
HttpClient client = HttpClient.newHttpClient();
HttpRequest request = HttpRequest.newBuilder()
    .uri(URI.create("http://localhost:" + port + "/api/enforcer/start"))
    .header("Content-Type", "application/json")
    .POST(HttpRequest.BodyPublishers.ofString("{\"prompt\":\"...\"}"))
    .build();
HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
```

### Embedding Store Seeding

Seed the store programmatically before tests that need it:

```java
EmbeddingService.getInstance().indexDocument(
    "Employees must use company-issued laptops.",
    "hardware-policy.txt"
);
```

Reset between tests to avoid state bleed:

```java
@BeforeEach
void resetStore() {
    EmbeddingService.getInstance().resetStore();
}
```

### Test Categories and Placement

| Category | Directory | Naming pattern |
|---|---|---|
| Integration (API-level) | `src/test/java/com/policy/enforcer/api/` | `*IntegrationTest.java` |
| Service-level | `src/test/java/com/policy/enforcer/service/` | `*Test.java` |
| Regression (bug-specific) | `src/test/java/com/policy/enforcer/regression/` | `*RegressionTest.java` |

### Project-Specific Assertions

- **HTTP status** — always assert first
- **Session state** — assert intermediate state via `EnforcerService.getInstance().getChunks(sessionId)` for stateful flows
- **Source blacklist** — after a "remove" turn, verify the source never re-appears in subsequent search results
- **Deduplication** — add the same custom constraint twice; assert only one copy exists in the final chunk list
- **503 guard** — call `/api/enforcer/start` before embeddings exist → expect 503
- **404 guard** — use an unknown `sessionId` → expect 404

### Standard TC Structure for This Project

```
TC-1: [Regression] <describe original bug>
  Given: embedding store seeded with <source>
  When:  <action that triggered the bug>
  Then:  <correct behaviour that was previously broken>

TC-2: [Happy path] Normal flow works
  Given: embedding store ready, valid session
  When:  <normal API call>
  Then:  200, correct JSON shape

TC-3: [Source blacklist] Removed source stays removed
  Given: session with a confirmed chunk from source X
  When:  user removes source X, then searches again
  Then:  no chunks from source X appear in results

TC-4: [Deduplication] Duplicate custom constraint ignored
  Given: active session
  When:  same custom constraint text added twice
  Then:  chunk list contains exactly one copy

TC-5: [Validation] Missing required fields rejected
  Given: API call with missing sessionId or prompt
  Then:  400 with {"error": "..."}
```

### Running Tests

```bash
./gradlew test
```

Single test class:

```bash
./gradlew test --tests "com.policy.enforcer.regression.SourceBlacklistRegressionTest"
```
