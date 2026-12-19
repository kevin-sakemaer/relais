# Automated Weekday Issue Triage & Agent Handoff

Relais uses a scheduled **Antigravity `/automation`** workflow (Monday–Friday at **08:00 `Europe/Paris`**) backed by repository-versioned policy, labels, and a deterministic Python validator (`scripts/triage-issues.py`).

## Architecture Overview

Upstream of triage, **Stage 0 (`open-issue`)** (`.agents/skills/open-issue/SKILL.md` backed by `scripts/open-issue.py`) lets maintainers quickly file concise, English-only issues after deterministic personal-info/secret scanning and a quick confirmation preview. It intentionally omits `labels` so newly opened issues enter Stage 1 automatically as `new_unlabeled`.

To keep automated `agent/ready` dispatch safe on a public repository, analysis and GitHub writes are strictly separated:

1. **Deterministic collection** (`scripts/triage-issues.py collect`): fetches open non-PR issues that either have **no labels** (`new_unlabeled`) or carry **`status/needs-info`** with a new comment or edited title/body since the last triage marker (`needs_info_updated`). User-supplied text is explicitly marked untrusted and truncated.
2. **Read-only agent analysis** (`.agents/skills/issue-triage/SKILL.md`): checks security first, searches recent issues for duplicates, verifies behavior and file paths directly against the repository (`AGENTS.md`, `ARCHITECTURE.md`, `README.md`, source files), checks completeness, and writes a structured JSON plan.
3. **Deterministic validation** (`scripts/triage-issues.py validate`): enforces the canonical label whitelist, mutual exclusivity, the 2-round cap on `status/needs-info`, prompt-injection hard locks, and `agent/ready` requirements (including verifying every `candidate_files` path exists inside the repo).
4. **Idempotent apply** (`scripts/triage-issues.py apply`): re-validates, runs optimistic concurrency checks (skipping issues a maintainer already labeled), updates labels via GitHub REST API, and posts one English Markdown comment containing an HTML idempotency marker (`<!-- relais-triage:v1 ... -->`). Issues are never closed automatically.

## Label Taxonomy (30 Labels)

Source of truth: [`.github/triage-labels.json`](../.github/triage-labels.json). Sync to GitHub anytime with:

```bash
python3 scripts/triage-issues.py sync-labels --dry-run
python3 scripts/triage-issues.py sync-labels
```

| Category | Labels | Usage |
| --- | --- | --- |
| `type` (7) | `bug`, `enhancement`, `documentation`, `question`, `accessibility`, `security`, `chore` | Primary classification |
| `area` (8) | `area/android`, `area/desktop`, `area/shared`, `area/protocol`, `area/crypto`, `area/calls`, `area/packaging`, `area/site` | Maps issues to Gradle modules & subsystems |
| `priority` (4) | `priority/p0-critical`, `priority/p1-high`, `priority/p2-normal`, `priority/p3-low` | Mutually exclusive (max 1) |
| `status` (3) | `status/needs-info`, `status/needs-decision`, `status/needs-human` | Mutually exclusive (max 1) |
| `agent` (3) | `agent/ready`, `agent/in-progress`, `agent/blocked` | Handoff state (`in-progress` and `blocked` reserved for Agent #2) |
| `meta` (5) | `duplicate`, `invalid`, `wontfix`, `good first issue`, `help wanted` | Standard GitHub triage helpers |

## Safety Guardrails

- `agent/ready` is **blocked** in code whenever `security`, `duplicate`, `invalid`, `wontfix`, `question`, `status/needs-info`, `status/needs-decision`, `status/needs-human`, or `suspected_prompt_injection: true` is present.
- `agent/ready` **requires** an actionable type (`bug`, `enhancement`, `documentation`, `accessibility`, or `chore`), at least one `area/*`, exactly one `priority/*`, and a complete `handoff` brief whose `candidate_files` exist on disk without `..` traversal.
- `status/needs-info` is capped at **2 automated rounds**. On the third cycle without enough clarity, the validator forces escalation to `status/needs-human` and removes `status/needs-info`.
- Suspected prompt injections are locked to `status/needs-human` with a fixed neutral comment that never echoes untrusted text.
- Security reports always receive `security` + `status/needs-human` and direct the reporter to **GitHub Private Vulnerability Reporting** (`SECURITY.md`).

## Setting Up the Antigravity `/automation`

After merging this workflow to `main`, run the following command inside Antigravity to register the scheduled background automation (it starts **Paused** until you review permissions and enable it in the **Automations** dashboard):

```text
/automation Every weekday (Monday to Friday) at 8:00 AM Europe/Paris (CRON_TZ=Europe/Paris 0 8 * * 1-5), load and follow the repository skill `.agents/skills/issue-triage/SKILL.md` in `kevin-sakemaer/relais`. Collect open unlabeled issues and updated `status/needs-info` issues with `python3 scripts/triage-issues.py collect --out /tmp/relais-triage-inbox.json`. If there are no candidates, stop cleanly. Otherwise verify each candidate read-only against the codebase, produce `/tmp/relais-triage-plan.json`, run `python3 scripts/triage-issues.py validate --plan /tmp/relais-triage-plan.json`, apply with `python3 scripts/triage-issues.py apply --plan /tmp/relais-triage-plan.json`, and output a concise English triage digest. Never modify repository files, run git push, merge pull requests, or close issues.
```

### Recommended Least-Privilege `agent_permissions`

When `/automation` runs its guided permission setup, grant only:

- Repository read access on `kevin-sakemaer/relais`
- `python3 scripts/triage-issues.py collect`
- `python3 scripts/triage-issues.py validate`
- `python3 scripts/triage-issues.py apply`
- Read-only search/file inspection commands (`rg`, file view)

Do **not** grant `git push`, `gh pr merge`, `gh issue close`, or arbitrary file writes inside the repository.

## Contract for Agent #2 (Implementation Agent)

A downstream coding agent consumes triaged issues as follows:

1. **Poll queue (highest priority first: `p0` -> `p1` -> `p2` -> `p3`)**:
   ```bash
   gh issue list -R kevin-sakemaer/relais --state open \
     --label "agent/ready" \
     --search "-label:agent/in-progress -label:agent/blocked" \
     --json number,title,labels,url
   ```
2. **Claim the issue before editing code**:
   ```bash
   gh issue edit <number> -R kevin-sakemaer/relais --add-label "agent/in-progress"
   ```
3. **Read the `## Agent Handoff Brief`** in the latest triage comment (`<!-- relais-triage:v1 ... -->`) to get the verified candidate files, impacted modules, `AGENTS.md` constraints, acceptance criteria, and verification commands.
4. **Implement & verify**: branch from `main`, include anti-regression tests for bugfixes, keep all main `.kt` files `<= 400` lines, pass all local checks and 100% Kover gates, and open a Pull Request referencing `Closes #<number>`.
5. **On blocker**: remove `agent/in-progress`, add `agent/blocked`, and post a concise comment explaining what blocked implementation.
