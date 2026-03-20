---
name: 360-ticket-resolver
description: 360-degree ticket resolution skill. Takes a Jira ticket, performs smart iterative RCA with user confirmation, implements the fix, runs interactive code review, creates and confirms a test plan, runs tests relentlessly (or guides manual verification), then raises a PR with full RCA and test plan summary. Usage: /360-ticket-resolver TICKET-123 [source-branch]
---

# Skill: 360 Ticket Resolver

## Invocation

```
/360-ticket-resolver <JIRA_TICKET> <work-branch> [source-branch] [quick]
```

Examples:
- `/360-ticket-resolver PROJ-123 feature/my-fix`
- `/360-ticket-resolver PROJ-123 feature/my-fix main`
- `/360-ticket-resolver PROJ-123 feature/my-fix develop`
- `/360-ticket-resolver PROJ-123 feature/my-fix quick`
- `/360-ticket-resolver PROJ-123 feature/my-fix main quick`

Parse args from `$ARGS`:
- `JIRA_TICKET` = first word (required)
- `WORK_BRANCH` = second word (required) — the branch to create and commit the fix on
- `SOURCE_BRANCH` = third word (optional, default: current git branch) — the branch to base `WORK_BRANCH` from; skip with `quick` as the third word if no source branch
- `QUICK_MODE` = set to `true` if the word `quick` appears anywhere in the args

If `WORK_BRANCH` is missing, stop and ask:
> "Please provide a work branch name. Usage: /360-ticket-resolver TICKET-123 work-branch-name [source-branch] [quick]"

**Quick mode** (`quick` flag present):
- Phases 4, 5, 6 are **skipped entirely** — no code review, no test plan, no test execution
- Phase 2 (RCA + user confirmation) and Phase 7 (PR confirmation + commit) still run — these are never skippable
- PR description and Jira comment are marked clearly as a quick fix with review and tests skipped

Display a notice at the start when quick mode is active:
> "⚡ Quick mode enabled — Code Review (Phase 4), Test Plan (Phase 5), and Test Execution (Phase 6) will be skipped. RCA confirmation and PR confirmation still apply."

---

## Project-Specific Guidance Files

Before starting, check for these project-specific files (they are optional but improve output quality — teams with project knowledge should contribute to them):

- `.claude/skills/360-ticket-resolver/code-review-checklist.md` — project-specific code review points
- `.claude/skills/360-ticket-resolver/test-plan-guide.md` — project-specific test plan guidelines

If found, read both files and apply their guidance throughout all relevant phases.
If not found, proceed with general best practices.

---

## Phase 1 — Setup

### 1.1 Validate inputs

If `JIRA_TICKET` is blank, stop and ask:
> "Please provide a Jira ticket ID. Usage: /360-ticket-resolver TICKET-123 [source-branch]"

### 1.2 Verify Jira ticket exists

```bash
python .claude/skills/360-ticket-resolver/scripts/jira.py get-issue JIRA_TICKET
```

- If the script exits with HTTP 404 → stop:
  > "Jira ticket `JIRA_TICKET` was not found. Please check the ticket ID and try again."
- If the script exits with HTTP 401/403 → stop:
  > "Jira authentication failed. Check that `ATLASSIAN_API_TOKEN` is set correctly in `~/.zshrc` and run `source ~/.zshrc`."
- If the script exits with a config error → stop and show the exact error so the user can fix `config.yml` or the token.
- If successful → extract and display the ticket details. Proceed.

### 1.3 Verify the project exists in Bitbucket

```bash
python .claude/skills/360-ticket-resolver/scripts/bitbucket.py list-prs --state open
```

- If HTTP 404 → stop:
  > "This repository was not found in Bitbucket (`WORKSPACE/REPO_SLUG`). Check that `bitbucket.workspace` in `config.yml` is correct and that the repo slug detected from git remote (`REPO_SLUG`) matches the Bitbucket repository name."
- If HTTP 401/403 → stop:
  > "Bitbucket authentication failed. Check that `ATLASSIAN_API_TOKEN` in `~/.zshrc` has Repositories: Read + Write and Pull Requests: Read + Write permissions."
- If successful → Bitbucket connection confirmed. Proceed.

### 1.4 Determine and validate source branch

If `SOURCE_BRANCH` was provided use it. Otherwise detect current branch:
```bash
git branch --show-current
```

Verify the source branch exists on the remote:
```bash
git ls-remote --heads origin SOURCE_BRANCH
```

- If the output is empty → stop:
  > "Branch `SOURCE_BRANCH` does not exist on the remote. Available remote branches:"
  > ```bash
  > git branch -r
  > ```
  > "Please specify an existing branch: `/360-ticket-resolver JIRA_TICKET <branch-name>`"

### 1.5 Sync source branch with remote

Before creating the work branch, bring the source branch fully up to date.

**Check for uncommitted local changes first:**
```bash
git status --short
```

If there are uncommitted changes on the current branch, discuss with the user:
> "There are uncommitted changes on the current branch:
> `<git status output>`
>
> How would you like to handle them?
> - Reply **stash** to stash them temporarily (they can be restored later with `git stash pop`)
> - Reply **commit** to commit them before we proceed (you'll provide a message)
> - Reply **discard** to discard them permanently — WARNING: this cannot be undone
> - Reply **abort** to stop here and handle them yourself"

Act based on the user's reply:
- **stash** → `git stash push -m "pre-360-ticket-resolver stash for JIRA_TICKET"` then proceed
- **commit** → ask for a commit message, commit, then proceed
- **discard** → confirm once more ("Are you sure? This will permanently discard your changes."), then `git checkout .` and proceed
- **abort** → stop

Once the working tree is clean, sync the source branch:
```bash
git checkout SOURCE_BRANCH
git fetch origin
git merge origin/SOURCE_BRANCH
```

- If the merge produces conflicts → stop and show the conflicting files:
  > "Merge conflicts detected when syncing `SOURCE_BRANCH` with remote:
  > `<conflicting files>`
  > Please resolve these conflicts manually, then reply **resolved** to continue."
  Wait for the user to reply **resolved** before proceeding.

- If the merge is clean → proceed.

### 1.6 Create work branch

```bash
git checkout -b WORK_BRANCH
```

- If the branch already exists → ask the user:
  > "Branch `WORK_BRANCH` already exists. Reply **use-existing** to check it out and continue from where it left off, or **abort** to stop."
  - **use-existing** → `git checkout WORK_BRANCH` then proceed
  - **abort** → stop

---

## Phase 2 — Iterative RCA (Root Cause Analysis)

**Iron law: NO fix proposals until root cause is confirmed. Seeing a symptom ≠ knowing the root cause.**

### 2.1 Read the error carefully

Before touching any code:
- Read every error message, stack trace, and warning completely — they often contain the exact location
- Note file paths, line numbers, and error codes
- Do not skip past warnings assuming they are unrelated

### 2.2 Reproduce the bug

- Identify the exact steps that trigger the bug consistently
- If it cannot be reproduced reliably → gather more data, do not guess
- Check whether it is always broken or only under specific conditions (timing, data, environment)

### 2.3 Check recent changes

```bash
git log --oneline -20 -- <relevant-file>
git diff HEAD~5 -- <relevant-file>
```

- What changed recently that could have introduced this?
- New dependencies, config changes, environment differences?
- Is this a regression (worked before) or a missing feature (never worked)?

### 2.4 Trace the execution path backward

Do not fix where the error appears — trace back to where the bad value or bad state originates:

```
Symptom (where error surfaces)
  ↑ What called this with bad input?
  ↑ What called that?
  ↑ Keep tracing up until you find the original source
```

- Read the actual source files at each level — do not assume
- Follow data flow: where does the bad value get set? Where does the bad state first enter?
- Fix at the **source**, not at the symptom

### 2.5 Gather evidence at component boundaries

For bugs in multi-component systems (API → service → store, LLM → parser → state):

Add temporary diagnostic logging at each boundary to see exactly where the data goes wrong:

```
For EACH component boundary:
  - What data enters this component?
  - What data exits it?
  - Is the state correct at this layer?

Run once to observe — THEN analyse — THEN investigate the failing layer
```

Remove diagnostic logging before committing.

### 2.6 Find the pattern — compare working vs broken

- Locate similar working code in the same codebase
- List every difference between the working and broken paths, however small
- Understand what assumption the broken code makes that the working code does not

### 2.7 Form a single hypothesis

State it explicitly before proceeding:

> "I believe the root cause is **X** in **file:line** because **evidence Y**."

- One hypothesis at a time — test the most likely first
- If the hypothesis is wrong, form a new one — do NOT stack fixes on top of each other
- If 3+ hypotheses have been tested and all failed → the architecture itself may be the problem; stop and discuss with the user

### 2.8 Present RCA

Only present the RCA once the root cause is confirmed by evidence, not by intuition.

```
═══════════════════════════════════════════════════════════
ROOT CAUSE ANALYSIS — JIRA_TICKET
═══════════════════════════════════════════════════════════

TICKET SUMMARY:
  <one-line summary of the bug>

AFFECTED COMPONENTS:
  <list of files / classes / modules involved — with line numbers>

EXECUTION TRACE:
  <backward trace from symptom to original trigger, step by step>

ROOT CAUSE:
  <the actual defect — specific file, line, method, and why it is wrong>

EVIDENCE:
  <what you observed that confirms this is the root cause, not a symptom>

WHY IT MANIFESTS AS REPORTED:
  <connect root cause to the user-visible symptom>

IMPACT:
  <what else might be affected by this root cause>

PROPOSED FIX:
  <minimal change at the source — not a symptom patch>
═══════════════════════════════════════════════════════════
```

### 2.9 User confirmation loop

Ask the user:
> "Does this RCA look correct? Reply **yes** to proceed, or describe what's wrong / what to investigate further."

- If **yes** → proceed to Phase 3.
- If **no / feedback** → refine the RCA based on feedback and re-present. Repeat until confirmed.

**Save confirmed RCA text** — it will be included in the PR description.

---

## Phase 3 — Code Changes

### 3.1 Implement the fix

Apply the fix identified in the confirmed RCA:

- Make the minimal change necessary to fix the root cause.
- Do not refactor unrelated code.
- Do not add features beyond the fix.
- Follow existing code style and conventions in the file.
- Add inline comments only where the fix logic is non-obvious.

### 3.2 Verify it compiles / builds

Run the project build to confirm nothing is broken at compile time:
```bash
# Detect and run the appropriate build command for the project
# (e.g. ./gradlew build -x test, mvn compile, npm run build)
```

If the build fails, fix compilation errors before proceeding.

---

## Phase 4 — Iterative Code Review

> **Quick mode:** If `QUICK_MODE=true`, skip this entire phase and proceed directly to Phase 5.
> Print: "⚡ Skipping Phase 4 — Code Review (quick mode)"

### 4.1 Load review checklist

Read `.claude/skills/360-ticket-resolver/code-review-checklist.md` if it exists.
If not found, use the general checklist below.

**General code review checklist (always applied):**
- Does the fix address the root cause and only the root cause?
- Are there any null pointer or out-of-bounds risks introduced?
- Are edge cases handled (empty collections, null inputs, boundary values)?
- Is error handling consistent with the rest of the codebase?
- Are there any security implications (injection, auth bypass, data exposure)?
- Does the fix introduce any concurrency issues?
- Are log statements at the correct level with sufficient context?
- Is the change backwards-compatible?

### 4.2 Self-review and present findings

Review the diff against both the general checklist and the project-specific checklist (if loaded). Present the findings — do NOT apply any fixes yet:

```
═══════════════════════════════════════════════════════════
CODE REVIEW — Iteration N
═══════════════════════════════════════════════════════════

DIFF SUMMARY:
  <files changed, lines added/removed>

REVIEW FINDINGS:
  ✓ <passed check>
  ✗ <failed check — description and why it matters>
  ⚠ <warning — not blocking but worth noting>

VERDICT: PASS | FAIL
═══════════════════════════════════════════════════════════
```

### 4.3 User confirmation loop

After presenting findings, ask the user:

> "Here are my review findings above.
> - Reply **fix** to apply all the fixes now.
> - Reply **discuss** (or ask any question) to talk through any finding before deciding.
> - Reply **skip** to override a specific finding and explain why.
> - Reply **pass** if you agree the review is clean and want to proceed."

**Behaviour at each reply:**

- **fix** → apply fixes for every `✗` item, then re-run the full review from 4.2 and present updated findings. Ask again.
- **discuss / any question** → explain the finding in more detail, suggest alternatives if the user has a different view, update the finding if the user's point is valid. Present the revised review. Ask again.
- **skip `<finding>`** → mark that finding as accepted-by-owner with the user's rationale, treat it as `✓` going forward. Present the revised review. Ask again.
- **pass** → only accept this if all `✗` items are either fixed or explicitly skipped. Proceed to Phase 5.

**Never auto-apply fixes without the user saying "fix".** The user may want to discuss, understand, or override a finding first.

Do not proceed to Phase 5 until the review reaches PASS with no unresolved `✗` items.

---

## Phase 5 — Iterative Test Plan

> **Quick mode:** If `QUICK_MODE=true`, skip this entire phase and proceed directly to Phase 6.
> Print: "⚡ Skipping Phase 5 — Test Plan (quick mode)"

### 5.1 Load test plan guide

Read `.claude/skills/360-ticket-resolver/test-plan-guide.md` if it exists.
If not found, use general test planning best practices.

### 5.2 Create test plan

Based on the ticket type, root cause, and fix, produce a test plan:

```
═══════════════════════════════════════════════════════════
TEST PLAN — JIRA_TICKET
═══════════════════════════════════════════════════════════

BUG BEING FIXED:
  <one-liner>

TEST STRATEGY:
  <unit / integration / e2e — which levels and why>

TEST CASES:

  TC-1: [Regression] Reproduce the original bug
    Given: <precondition>
    When:  <action>
    Then:  <expected result that was previously broken>

  TC-2: [Happy path] Normal flow still works
    Given: <precondition>
    When:  <action>
    Then:  <expected result>

  TC-3: [Edge case] <describe edge case>
    Given: <precondition>
    When:  <action>
    Then:  <expected result>

  ... (add as many as needed)

OUT OF SCOPE:
  <what is explicitly not tested and why>
═══════════════════════════════════════════════════════════
```

### 5.3 User confirmation loop

Present the test plan — do NOT start writing test code yet. Ask the user:

> "Here is the test plan above.
> - Reply **confirm** to proceed to implementation.
> - Reply **add** to request an additional test case — describe what scenario to cover.
> - Reply **remove `<TC-N>`** to drop a test case that is out of scope or redundant.
> - Reply **discuss `<TC-N>`** to question or challenge a specific test case — I will explain my reasoning and update it if your point is valid.
> - Reply **discuss strategy** to challenge the overall test strategy (unit vs integration vs e2e choice)."

**Behaviour at each reply:**

- **confirm** → save the final test plan text and proceed to Phase 6.
- **add `<scenario>`** → draft the new TC in Given/When/Then format, append it to the plan, re-present the full updated plan. Ask again.
- **remove `<TC-N>`** → remove the TC, explain briefly why it was there in case the user wants to reconsider, re-present the updated plan. Ask again.
- **discuss `<TC-N>`** → explain why this TC was included, what bug or regression it guards against, and what would be missed without it. If the user's counter-argument is valid, update or remove the TC. Re-present the updated plan. Ask again.
- **discuss strategy** → explain the rationale for unit vs integration vs e2e choices, propose alternatives if the user prefers a different approach. Update strategy if agreed. Re-present the updated plan. Ask again.

**Keep iterating until the user explicitly confirms.** Never proceed to Phase 6 on ambiguous feedback.

**Save confirmed test plan text** — it will be included in the PR description.

---

## Phase 6 — Test Execution

> **Quick mode:** If `QUICK_MODE=true`, skip this entire phase and proceed directly to Phase 7.
> Print: "⚡ Skipping Phase 6 — Test Execution (quick mode)"

### 6.1 Assess the project's test maturity

Before writing or running anything, inspect the project to understand its test posture:

**Signals of an actively maintained test suite:**
- A dedicated test directory exists (`src/test/`, `__tests__/`, `spec/`, `tests/`) with multiple files
- A test runner is configured in the build file (`./gradlew test`, `npm test`, `pytest`, `mvn test`, etc.)
- Test files have been modified recently (`git log --oneline -10 -- src/test/`)
- CI configuration (`.github/workflows/`, `Jenkinsfile`, `.gitlab-ci.yml`) runs tests automatically
- Test count is meaningful (more than a handful of trivial tests)

**Signals of a project without active test culture:**
- No test directory, or an empty/near-empty one
- No test runner configured in the build file
- Test files not touched in months despite active development
- Only auto-generated boilerplate tests with no real assertions
- No CI pipeline running tests

### 6.2 Branch based on test maturity

---

#### Path A — Active test framework detected

Proceed with automated test implementation and relentless execution:

**6.2A.1 Implement the test cases**

Write the actual test code from the confirmed test plan:
- Place tests in the correct test directory and package
- Follow existing test naming and structure conventions in the project
- Use real dependencies (no mocks unless the project already uses them)
- Each TC from the confirmed test plan must have at least one corresponding test method

**6.2A.2 Run tests relentlessly**

Invoke the **relentless-fixer** skill:

```
Use the relentless-fixer skill.

Command: <detected test command, e.g. ./gradlew test>
Success: All tests pass, exit code 0.

Run until every single test passes. Fix root causes only.
No disabling, no workarounds, no partial solutions.
```

Do not proceed to Phase 7 until all tests pass with exit code 0.

---

#### Path B — No active test framework / test culture detected

Inform the user clearly:

> "I've looked at the project structure and it does not appear to have an actively maintained test suite — [state what you found: no test directory / no test runner configured / test files not recently updated / etc.].
>
> I can still write test code for the confirmed test cases, but there is no automated way to run them reliably in this project right now.
>
> **Please manually verify the test plan against your changes:**
> ```
> TC-1: [Regression] <description> — verified? y/n
> TC-2: [Happy path] <description> — verified? y/n
> TC-3: [Edge case] <description> — verified? y/n
> ...
> ```
> Reply **verified** once you have manually tested all cases and are satisfied, and I will proceed to Phase 7."

- If the user replies **verified** → proceed to Phase 7.
- If the user replies with issues found → treat as a bug, return to Phase 3 to fix, then re-ask.
- If the user wants to set up a test framework first → help set it up, then switch to Path A.

---

## Phase 7 — Check-in and PR

### 7.1 User confirmation before commit

If `QUICK_MODE=true`, ask:
> "⚡ Quick fix ready to commit. Code review, test plan, and test execution were skipped.
> Branch: `WORK_BRANCH` → `SOURCE_BRANCH`
> Reply **yes** to proceed or **no** to abort."

Otherwise ask:
> "All tests are passing. Ready to commit and raise a PR?
> Branch: `WORK_BRANCH` → `SOURCE_BRANCH`
> Reply **yes** to proceed or **no** to abort."

If **no** → stop. Leave the branch as-is for the user to inspect.

### 7.2 Stage and commit

```bash
git add -p   # stage only relevant changes (review each hunk)
git commit -m "fix(JIRA_TICKET): <one-line summary from RCA>

<2-3 sentence description of root cause and fix>

Jira: JIRA_TICKET"
```

### 7.3 Push branch

```bash
git push -u origin WORK_BRANCH
```

### 7.4 Create PR

Run the Bitbucket helper script to open a pull request.

**Standard mode PR body:**

```bash
python .claude/skills/360-ticket-resolver/scripts/bitbucket.py create-pr \
  --title "fix(JIRA_TICKET): <ticket summary>" \
  --source "WORK_BRANCH" \
  --target "SOURCE_BRANCH" \
  --body "## Jira Ticket
[JIRA_TICKET](JIRA_BASE_URL/browse/JIRA_TICKET)

## Root Cause Analysis
<confirmed RCA from Phase 2>

## Changes Made
<bullet list of files changed and what was done>

## Test Plan
<confirmed test plan from Phase 5>

## Test Results
- All N tests passing
- No tests disabled or skipped

## Checklist
- [ ] RCA confirmed by author
- [ ] Test plan confirmed by author
- [ ] Code review passed
- [ ] All tests green

Generated with Claude Code using /360-ticket-resolver skill"
```

**Quick mode PR body** (use this instead when `QUICK_MODE=true`):

```bash
python .claude/skills/360-ticket-resolver/scripts/bitbucket.py create-pr \
  --title "fix(JIRA_TICKET): <ticket summary>" \
  --source "WORK_BRANCH" \
  --target "SOURCE_BRANCH" \
  --body "## Jira Ticket
[JIRA_TICKET](JIRA_BASE_URL/browse/JIRA_TICKET)

> ⚡ **Quick fix** — Code review, test plan, and test execution were skipped.
> RCA was confirmed by the author before committing.

## Root Cause Analysis
<confirmed RCA from Phase 2>

## Changes Made
<bullet list of files changed and what was done>

## Test Plan
_Skipped — quick mode._

## Test Results
_Skipped — quick mode._

## Checklist
- [ ] RCA confirmed by author
- [ ] Code review — SKIPPED (quick mode)
- [ ] Test plan — SKIPPED (quick mode)
- [ ] Tests — SKIPPED (quick mode)

Generated with Claude Code using /360-ticket-resolver skill"
```

Capture the `PR_URL=...` line printed by the script.

### 7.5 Link PR to Jira

Add a comment to the Jira ticket:

**Standard mode:**
```bash
python .claude/skills/360-ticket-resolver/scripts/jira.py add-comment JIRA_TICKET \
  "PR raised: <PR_URL>
Branch: WORK_BRANCH → SOURCE_BRANCH

RCA summary: <one paragraph from confirmed RCA>"
```

**Quick mode:**
```bash
python .claude/skills/360-ticket-resolver/scripts/jira.py add-comment JIRA_TICKET \
  "PR raised (quick fix): <PR_URL>
Branch: WORK_BRANCH → SOURCE_BRANCH

⚡ Quick mode — code review, test plan, and test execution were skipped.

RCA summary: <one paragraph from confirmed RCA>"
```

---

## Completion

Output a final summary:

```
═══════════════════════════════════════════════════════════
360 TICKET RESOLVER COMPLETE — JIRA_TICKET
═══════════════════════════════════════════════════════════

✓ Phase 1 — Branch WORK_BRANCH created from SOURCE_BRANCH
✓ Phase 2 — RCA confirmed by user
✓ Phase 3 — Code fix implemented
✓ Phase 4 — Code review passed (N iterations)
✓ Phase 5 — Test plan confirmed by user
✓ Phase 6 — All tests passing / manually verified
✓ Phase 7 — PR raised and Jira updated

PR:     <PR URL>
Ticket: <Jira URL>
═══════════════════════════════════════════════════════════
```

---

## Key Principles

- **User accountability at every gate** — RCA and test plan are user-confirmed, not assumed.
- **No skipping phases** — each phase produces an artifact the next phase depends on.
- **Project knowledge compounds** — the better `.claude/skills/360-ticket-resolver/` files are, the better every resolution gets. Anyone with project knowledge can improve them.
- **PR tells the full story** — RCA + test plan in every PR means reviewers understand the why, not just the what.
