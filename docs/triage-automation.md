# Automated Weekday Issue Triage & Agent Handoff

Relais uses a scheduled **Antigravity `/automation`** workflow (Monday–Friday at **08:00 `Europe/Paris`**) backed by repository-versioned policy, labels, and a deterministic Python validator (`scripts/triage-issues.py`).

## Architecture Overview

Upstream of triage, **Stage 0 (`open-issue`)** (`.agents/skills/open-issue/SKILL.md` backed by `scripts/open-issue.py`) lets maintainers quickly file concise, English-only issues after deterministic personal-info/secret scanning and a quick confirmation preview. It intentionally omits `labels` so newly opened issues enter Stage 1 automatically as `new_unlabeled`.

To keep automated `agent/ready` dispatch safe on a public repository, analysis and GitHub writes are strictly separated:

1. **Deterministic collection** (`scripts/triage-issues.py collect`): fetches open non-PR issues that:
   - have **no labels** (`new_unlabeled`),
   - carry only **pre-labels** (e.g. `enhancement`, `bug`, `area/*`) with no triage marker comment and no `agent/*`, `status/*`, or terminal meta label (`untriaged_labeled`), or
   - carry **`status/needs-info`** with a new comment or edited title/body since the last triage marker (`needs_info_updated`).
   User-supplied text is explicitly marked untrusted and truncated. Effective author trust is resolved fail-closed across any `<!-- relais-split-from:v1 ... -->` provenance markers.
2. **Read-only agent analysis** (`.agents/skills/issue-triage/SKILL.md`): checks security first, splits multi-request umbrella issues (`2..6` distinct requests), checks duplicates, confirms impacted modules read-only against the codebase, checks completeness, and writes a concise JSON plan (**triage only** — no implementation plan).
3. **Deterministic validation** (`scripts/triage-issues.py validate --inbox ... --plan ...`): cross-checks the plan against the collected inbox, enforces the canonical label whitelist, mutual exclusivity, the **external-author approval gate**, **split anti-loop & provenance bounds**, the 2-round cap on `status/needs-info`, prompt-injection hard locks, and concise routing metadata (`summary <= 400` chars + `impacted_modules`).
4. **Idempotent apply** (`scripts/triage-issues.py apply --inbox ... --plan ...`): re-validates, runs live GitHub trust and optimistic concurrency checks, updates labels and posts a **concise English triage comment** (summary + compact table + HTML marker `<!-- relais-triage:v1 ... -->`), and (only for validated `outcome: "split"`) creates single-topic replacement issues before closing the original umbrella issue as `not_planned`.

## Label Taxonomy (32 Labels)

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
| `status` (5) | `status/needs-info`, `status/needs-decision`, `status/needs-human`, `status/needs-approval`, `status/split` | Mutually exclusive (max 1) |
| `agent` (3) | `agent/ready`, `agent/in-progress`, `agent/blocked` | Handoff state (`in-progress` and `blocked` reserved for Agent #2) |
| `meta` (5) | `duplicate`, `invalid`, `wontfix`, `good first issue`, `help wanted` | Standard GitHub triage helpers |

## Safety Guardrails

- **External-author approval gate**: Only issues whose effective author association is `OWNER` may receive `agent/ready` automatically. External authors still go through full triage (duplicate checks, security check, `status/needs-info` questions), and complete issues receive **`status/needs-approval`** instead of `agent/ready`. To approve implementation, the maintainer removes `status/needs-approval` and adds `agent/ready`.
- **Safe multi-request splitting (`outcome: "split"`)**:
  - Allowed only for non-security, non-injected umbrella issues containing **2 to 6** distinct requests (`is_split_child` issues can never be split again).
  - Each new single-topic issue is created **unlabeled** with a footer linking back to the original issue (`Split from #<orig> (reported by @<author>).`) and a hidden `<!-- relais-split-from:v1 original_issue=... original_author=... original_author_association=... -->` marker so external-author approval gating is preserved even though the split issue is opened using the maintainer's token.
  - Only **after** every replacement issue is created does `apply` add `status/split`, post a closing comment tagging `@<author>` and linking to every new issue, and close the original umbrella issue as `not_planned`.
  - The triage skill runs **at most one** follow-up `collect -> validate -> apply` pass to immediately triage the newly created split issues.
- **Concise triage-only output**: `agent_ready` and `needs_approval` require an actionable type (`bug`, `enhancement`, `documentation`, `accessibility`, or `chore`), at least one `area/*`, exactly one `priority/*`, a concise `summary` (`<= 400` chars), and valid `impacted_modules`. Triage comments intentionally omit implementation plans, file lists, and acceptance-criteria checklists.
- **`status/needs-info` round cap**: Capped at **2 automated rounds**. On the third cycle without enough clarity, the validator forces escalation to `status/needs-human` and removes `status/needs-info`.
- **Prompt injection hard lock**: Suspected prompt injections are locked to `status/needs-human` with a fixed neutral comment (never triggering `split` or `agent/ready` and never echoing untrusted text).
- **Security routing**: Security reports always receive `security` + `status/needs-human` and direct the reporter to **GitHub Private Vulnerability Reporting** (`SECURITY.md`).
- **External / off-project command closure (`outcome: "external_command"`)**: External-author issues containing unauthorized/off-project commands (such as `curl | sh`, `bash -c`, destructive shell commands, reverse shells, credential probing, or unauthorized `gh`/`git` write commands) are closed automatically as `not_planned` with `invalid` and a neutral English warning (never echoing the raw command) stating that repeating this behavior will result in blocking the account from the repository. Repeat offenders additionally receive `status/needs-human` so the maintainer can block the account.

## Setting Up the Antigravity `/automation`

Run the following command inside Antigravity to register the scheduled background automation (it starts **Paused** until you review permissions and enable it in the **Automations** dashboard):

```text
/automation Every weekday (Monday to Friday) at 8:00 AM Europe/Paris (CRON_TZ=Europe/Paris 0 8 * * 1-5), load and follow the repository skill `.agents/skills/issue-triage/SKILL.md` in `kevin-sakemaer/relais`. Collect untriaged issues (unlabeled or pre-labeled without triage status/agent labels) and updated `status/needs-info` issues with `python3 scripts/triage-issues.py collect --out /tmp/relais-triage-inbox.json`. If there are no candidates, stop cleanly. Otherwise verify each candidate read-only, produce a concise triage-only `/tmp/relais-triage-plan.json`, run `python3 scripts/triage-issues.py validate --inbox /tmp/relais-triage-inbox.json --plan /tmp/relais-triage-plan.json`, apply with `python3 scripts/triage-issues.py apply --inbox /tmp/relais-triage-inbox.json --plan /tmp/relais-triage-plan.json`, perform at most one follow-up pass if any issue was split into single-topic issues, and output a concise English triage digest. Never modify repository files, run git push, merge pull requests, or call `gh issue close` directly.
```

### Recommended Least-Privilege `agent_permissions`

When `/automation` runs its guided permission setup, grant only:

- Repository read access on `kevin-sakemaer/relais`
- `python3 scripts/triage-issues.py collect`
- `python3 scripts/triage-issues.py validate`
- `python3 scripts/triage-issues.py apply`
- Read-only search/file inspection commands (`rg`, file view)

Do **not** grant `git push`, `gh pr merge`, `gh issue close`, or arbitrary file writes inside the repository.

## Downstream Multi-Agent Delivery Pipeline

Triaged issues stay in **Backlog** (`Draft` issues are skipped until moved to `Backlog`). Pre-implementation preparation finishes in Backlog (`bug-repro` for bugs, `grill-me` for non-bug actionable issues, then `acceptance-criteria` -> `ac/ready`; external issues keep `status/needs-approval` until approved). Once an `ac/ready` issue's native GitHub Issue status is set to **Todo**, it starts `dev-implement` and flows through the modular single-responsibility pipeline documented in **[`docs/agent-pipeline.md`](agent-pipeline.md)** (CI gate -> `tech-review` + `ac-review` -> `pr-criticality` -> maintainer approval if critical -> `pr-merge`).
