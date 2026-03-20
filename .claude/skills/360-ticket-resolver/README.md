# 360 Ticket Resolver — Skill

A Claude Code skill that takes a Jira ticket and walks you through the full resolution lifecycle: smart root cause analysis, code fix, interactive code review, test plan, test execution, and a PR raised with full context — all in one session.

---

## What It Does

Running `/360-ticket-resolver TICKET-123` drives you through 7 phases:

| Phase | What happens |
|---|---|
| **1 — Setup** | Validates the Jira ticket, verifies the repo exists in Bitbucket, checks the source branch, syncs it with remote, creates your work branch |
| **2 — RCA** | Reads errors carefully, traces execution backward to the root cause (not just the symptom), forms a single evidence-backed hypothesis, presents a structured RCA for your confirmation |
| **3 — Code Fix** | Implements the minimal fix at the root cause; verifies it compiles |
| **4 — Code Review** | Reviews the diff against a generic checklist + your project-specific checklist; shows findings first, waits for you to say fix / discuss / skip before touching anything |
| **5 — Test Plan** | Drafts a test plan (regression + happy path + edge cases); shows it first, lets you add / remove / discuss each TC before confirming |
| **6 — Test Execution** | Detects whether the project has an active test framework; if yes runs tests relentlessly until green; if no guides you through manual verification |
| **7 — PR & Jira** | Commits, pushes, raises a Bitbucket PR with the confirmed RCA + test plan in the description, adds a comment to the Jira ticket with the PR link |

Every phase has a human confirmation gate — nothing is committed, pushed, or merged without your explicit sign-off.

---

## Before You Use This Skill

### Step 1 — Get your Atlassian API token

One token covers both Jira and Bitbucket Cloud (they share the same Atlassian account).

1. Go to: `https://id.atlassian.com/manage-profile/security/api-tokens`
2. Click **Create API token**
3. Give it a name (e.g. `claude-code`) and copy the token value

### Step 2 — Add the token to your shell profile

Open `~/.zshrc` (or `~/.bashrc` if you use bash) and add:

```bash
export ATLASSIAN_API_TOKEN="your-token-here"
```

Then reload your shell:

```bash
source ~/.zshrc
```

That is the **only** secret you need to manage. Everything else lives in `config.yml`.

### Step 3 — Configure the skill for your project

Edit `.claude/skills/360-ticket-resolver/config.yml` (already in the repo — just update the values):

```yaml
jira:
  base_url: "https://your-org.atlassian.net"   # Your Jira Cloud base URL
  username: "you@yourcompany.com"               # Your Atlassian account email

bitbucket:
  base_url: "https://bitbucket.org"             # Keep as-is for Bitbucket Cloud
  workspace: "your-workspace-slug"              # Your Bitbucket workspace (from the URL)
```

> **Repo slug** is auto-detected from your git remote — you do not need to configure it.
> The skill reads `git remote get-url origin` and parses the repo name automatically.

### Step 4 — Verify the setup

Run a quick smoke test from inside the project:

```bash
python .claude/skills/360-ticket-resolver/scripts/jira.py get-issue YOUR-TICKET-ID
python .claude/skills/360-ticket-resolver/scripts/bitbucket.py list-prs --state open
```

If both print results without errors, you are ready to go.

---

## Usage

```
/360-ticket-resolver <JIRA_TICKET> <work-branch> [source-branch] [quick]
```

**Examples:**

```
/360-ticket-resolver PROJ-123 feature/my-fix
/360-ticket-resolver PROJ-123 feature/my-fix main
/360-ticket-resolver PROJ-123 feature/my-fix develop
/360-ticket-resolver PROJ-123 feature/my-fix quick
/360-ticket-resolver PROJ-123 feature/my-fix main quick
```

- `JIRA_TICKET` — required. The full Jira ticket ID (e.g. `PROJ-123`, `ANT-456`).
- `work-branch` — required. The branch name to create and commit your fix on. You choose the name.
- `source-branch` — optional. The branch to base your work branch from. Defaults to your current branch.
- `quick` — optional flag. Enables quick mode (see below).

---

## Quick Mode

Add the word `quick` anywhere in the arguments to skip the review and test phases and go straight from fix to PR.

```
/360-ticket-resolver PROJ-123 feature/my-fix quick
/360-ticket-resolver PROJ-123 feature/my-fix main quick
```

**What is skipped in quick mode:**

| Phase | Standard | Quick |
|---|---|---|
| 1 — Setup | ✓ | ✓ |
| 2 — RCA + user confirmation | ✓ | ✓ |
| 3 — Code fix | ✓ | ✓ |
| 4 — Code review | ✓ | ⚡ Skipped |
| 5 — Test plan | ✓ | ⚡ Skipped |
| 6 — Test execution | ✓ | ⚡ Skipped |
| 7 — PR confirmation + commit | ✓ | ✓ |

**RCA confirmation and PR confirmation are never skipped** — you always review the root cause analysis before any code is written, and always confirm before anything is committed or pushed.

**The PR and Jira comment are clearly marked** as a quick fix with code review, test plan, and test results sections explicitly noted as skipped. This keeps the PR history transparent for reviewers.

---

## Customising the Skill for Your Project

The skill ships with two files that you should keep up to date as your project evolves. The better these files are, the smarter the automated review and test planning become.

### `code-review-checklist.md`

Used during **Phase 4 (Code Review)**. Split into two sections:

- **Section 1 — Generic** — universal checks (correctness, security, error handling, performance, etc.) sourced from industry best practices. You rarely need to edit this.

- **Section 2 — Project-Specific** — this is where your team's knowledge lives. Add things like:
  - Framework/library constraints ("never instantiate X directly — use the singleton")
  - Architectural rules ("all controllers must be stateless")
  - Known pitfalls ("LLM JSON responses must go through `stripMarkdownFences()` before parsing")
  - Tech-stack–specific checks ("use `var`, records, pattern matching — Java 21 only")

  Anyone who knows the project well should contribute here. The more precise this section is, the more useful the automated review becomes.

### `test-plan-guide.md`

Used during **Phase 5 (Test Plan)**. Also split into two sections:

- **Section 1 — Generic** — test strategy principles, mandatory TC types for every bug fix, naming conventions, what to assert, what not to test. Edit only if your team has a different philosophy.

- **Section 2 — Project-Specific** — how tests are written and run in this project:
  - How to start the app in tests
  - What HTTP client to use
  - How to seed and reset test data
  - Where test files live and what they are named
  - Project-specific assertion patterns

  Keep this current as the project grows. A new team member should be able to write their first test by reading this section alone.

---

## Files at a Glance

```
.claude/skills/360-ticket-resolver/
├── SKILL.md                    # Skill definition — the phases and logic
├── README.md                   # This file
├── config.yml                  # Non-secret config (commit this)
├── code-review-checklist.md    # Generic + project-specific review checklist
├── test-plan-guide.md          # Generic + project-specific test plan guide
└── scripts/
    ├── jira.py                 # Jira API helper (get-issue, add-comment, transition)
    └── bitbucket.py            # Bitbucket API helper (create-pr, get-pr, list-prs)
```

---

## Troubleshooting

| Error | Fix |
|---|---|
| `ATLASSIAN_API_TOKEN not set` | Add the export to `~/.zshrc` and run `source ~/.zshrc` |
| `HTTP 401` on Jira | Token is wrong or expired — regenerate at `id.atlassian.com/manage-profile/security/api-tokens` |
| `HTTP 401` on Bitbucket | Same token — check it has **Repositories: Write** and **Pull requests: Write** permissions |
| `HTTP 404` on Jira ticket | Wrong ticket ID — check the project key and number |
| `HTTP 404` on Bitbucket | Wrong workspace in `config.yml`, or repo slug detected from git remote doesn't match Bitbucket |
| `Could not detect repo slug` | Run the script from inside the project directory, or check that `git remote get-url origin` returns a valid Bitbucket URL |
| `Branch not found on remote` | Typo in branch name, or the branch hasn't been pushed yet |
